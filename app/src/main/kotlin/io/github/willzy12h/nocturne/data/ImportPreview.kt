package io.github.willzy12h.nocturne.data

import io.github.willzy12h.nocturne.core.store.BackupBundle
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.SlotBackup
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.Locale
import java.time.DayOfWeek
import java.time.ZonedDateTime

/** Replacement removes absent profiles/history; omitted incoming history falls outside retention. */
enum class ImportDisposition { ADDED, REPLACED, PRESERVED, UNCHANGED, REMOVED, OMITTED }
enum class ImportArea { PROFILES, SETTINGS, HISTORY, ORIGINALS }
enum class ImportWarning {
    UNCERTAIN_ORIGINALS, UNASSIGNED_ORIGINALS, DEVICE_ASSOCIATIONS, UNSUPPORTED_ORIGINALS,
    ORIGINALS_PROTECTED, HISTORY_OMITTED, AUTOMATIC_ACTIONS_DISABLED, NAP_REVIEW,
}

data class ImportEntry(
    val id: String,
    /** User-provided profile/programme name, or the internal settings key mapped to resources by the UI. */
    val name: String?,
    val disposition: ImportDisposition,
    val at: String? = null,
    val deviceId: String? = null,
    val slot: Int? = null,
)

data class ImportSection(val area: ImportArea, val entries: List<ImportEntry>) {
    fun count(disposition: ImportDisposition): Int = entries.count { it.disposition == disposition }
}

/**
 * The reviewed bytes are immutable and separate from caller-owned collections. Only Repository can create an
 * applicable preview. Apply re-decodes these bytes and compares local state under its writer/admission barrier.
 */
class ImportPreview internal constructor(
    internal val encodedInput: String,
    internal val expectedState: String,
    internal val snapshotLabel: String,
    val createdAt: String,
    val sections: List<ImportSection>,
    val warnings: Set<ImportWarning>,
    val deviceAssociations: List<String>,
    val incompatibleFields: Int,
    val profilesOnly: Boolean = false,
    internal val sourceSnapshotId: String? = null,
    val impact: ImportImpact? = null,
    val addedAsCopy: Boolean = false,
    val settingsOnly: Boolean = false,
) {
    val canApply: Boolean get() = incompatibleFields == 0
}

data class ScheduleImpact(val day: DayOfWeek, val before: String?, val after: String?)
data class ImportImpact(val days: List<ScheduleImpact>, val beforeWindow: Pair<Int, Int>?, val afterWindow: Pair<Int, Int>?,
    val beforeProfile: String?, val afterProfile: String?, val beforeAuto: String?, val autoDisabled: Boolean,
    val discardedEdits: Boolean, val explicitWake: ZonedDateTime?, val keptWindow: Boolean)

/** Resolve the impact using the exact approved projection, including fallback evenings. */
internal fun importImpact(current: BackupBundle, result: BackupBundle, at: ZonedDateTime): ImportImpact {
    fun BackupBundle.evening(day: DayOfWeek) = settings.effectiveWeeklySchedule(profiles).let { schedule ->
        profiles.firstOrNull { it.id == schedule.profileIdFor(day) }
            ?: profiles.firstOrNull { it.id == schedule.fallbackProfileId }
    }
    fun BackupBundle.window(): Pair<Int, Int>? {
        val protection = settings.validWakeProtection()
        if (protection != null) {
            val window = settings.wakeWindow(at)
            val rule = protection.rule(settings.wakingDate(at).dayOfWeek)
            return (window?.firstMinute ?: rule.firstMinute) to (window?.lastMinute ?: rule.lastMinute)
        }
        val source = settings.resolveProfile(profiles, at)?.wakeSource?.takeIf { it.usesWakeGuard } ?: return null
        return (source.defaultWakeMinute + 1320) % 1440 to (source.defaultWakeMinute + 120) % 1440
    }
    val days = DayOfWeek.entries.mapNotNull { day ->
        val from = current.evening(day)
        val to = result.evening(day)
        if (from == to) null else ScheduleImpact(day, from?.name, to?.name)
    }
    val before = current.settings.resolveProfile(current.profiles, at)
    val after = result.settings.resolveProfile(result.profiles, at)
    val automatic = current.settings.platform.autoStart?.takeIf { it.enabled }
    val scheduled = current.profiles.firstOrNull { it.id == automatic?.profileId }
    val disabled = automatic != null && result.settings.platform.autoStart?.enabled != true
    val changed = scheduled != null && result.profiles.firstOrNull { it.id == scheduled.id } != scheduled
    return ImportImpact(days, current.window(), result.window(), before?.name, after?.name,
        scheduled?.name?.takeIf { changed || disabled }, disabled,
        current.settings.tonightStageFans != null && result.settings.tonightStageFans == null,
        result.settings.resolveWakeOverride(at)?.wakeAt?.let(ZonedDateTime::parse),
        current.settings.wakeWindow(at) != null && current.settings.wakeWindow(at) == result.settings.wakeWindow(at))
}

/** Describe the exact result of the same restore projection used when applying, including current-only entries. */
internal fun importSections(current: BackupBundle, incoming: BackupBundle, result: BackupBundle): List<ImportSection> {
    fun disposition(before: Any?, requested: Any?, after: Any?): ImportDisposition = when {
        after == null -> if (before == null) ImportDisposition.OMITTED else ImportDisposition.REMOVED
        before == null -> ImportDisposition.ADDED
        before != after -> ImportDisposition.REPLACED
        requested != before -> ImportDisposition.PRESERVED
        else -> ImportDisposition.UNCHANGED
    }
    val beforeProfiles = current.profiles.associateBy { it.id }
    val requestedProfiles = incoming.profiles.associateBy { it.id }
    val afterProfiles = result.profiles.associateBy { it.id }
    val profiles = (requestedProfiles.keys + beforeProfiles.keys).map { id ->
        ImportEntry(id, (requestedProfiles[id] ?: beforeProfiles.getValue(id)).name,
            disposition(beforeProfiles[id], requestedProfiles[id], afterProfiles[id]))
    }

    fun preferences(settings: Settings): Map<String, JsonElement> {
        val encoded = BackupCodec.json.encodeToJsonElement(Settings.serializer(), settings).jsonObject
        return buildMap {
            encoded.forEach { (key, value) ->
                // Older backups retain this field, but it no longer changes any display preference.
                if (key == "simpleView") return@forEach
                if (key == "platform" && value is JsonObject) value.forEach { (name, child) ->
                    put("platform.$name", child)
                } else put(key, value)
            }
        }
    }
    val beforeSettings = preferences(current.settings)
    val requestedSettings = preferences(incoming.settings)
    val afterSettings = preferences(result.settings)
    val settings = (requestedSettings.keys + beforeSettings.keys + afterSettings.keys).map { key ->
        ImportEntry(key, key, disposition(beforeSettings[key], requestedSettings[key], afterSettings[key]))
    }

    val beforeHistory = current.history.associateBy { it.id }
    val requestedHistory = incoming.history.associateBy { it.id }
    val afterHistory = result.history.associateBy { it.id }
    val history = (requestedHistory.keys + beforeHistory.keys).map { id ->
        val night = afterHistory[id] ?: requestedHistory[id] ?: beforeHistory.getValue(id)
        ImportEntry(id, night.profileName, disposition(beforeHistory[id], requestedHistory[id], afterHistory[id]),
            at = night.startedAt, deviceId = night.deviceId)
    }

    fun key(original: SlotBackup) = "${original.deviceId.lowercase(Locale.ROOT)}:${original.slot}"
    val beforeOriginals = current.slotBackups.associateBy(::key)
    val requestedOriginals = incoming.slotBackups.associateBy(::key)
    val afterOriginals = result.slotBackups.associateBy(::key)
    val originals = (requestedOriginals.keys + beforeOriginals.keys).map { id ->
        val before = beforeOriginals[id]
        val requested = requestedOriginals[id]
        val after = afterOriginals[id]
        val original = after ?: before ?: requireNotNull(requested)
        // Imported provenance alone does not make an otherwise identical protected original a replacement.
        val comparable = if (requested != null && before != null) requested.copy(imported = before.imported, deviceId = before.deviceId) else requested
        val action = disposition(before, comparable, after)
        ImportEntry(id, original.program?.name, action, at = original.savedAt, deviceId = original.deviceId, slot = original.slot)
    }
    return listOf(ImportSection(ImportArea.PROFILES, profiles), ImportSection(ImportArea.SETTINGS, settings),
        ImportSection(ImportArea.HISTORY, history), ImportSection(ImportArea.ORIGINALS, originals))
}
