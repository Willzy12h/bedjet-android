package io.github.willzy12h.nocturne.data

import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.RuntimeState
import android.content.Context
import io.github.willzy12h.nocturne.core.store.RestoreJournalFiles
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.core.util.AtomicFile
import androidx.core.content.edit
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.plan.Middle
import io.github.willzy12h.nocturne.core.protocol.StoredProgram
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.BackupBundle
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.BackupScope
import io.github.willzy12h.nocturne.core.store.BackupException
import io.github.willzy12h.nocturne.core.store.BackupFailure
import io.github.willzy12h.nocturne.core.store.BackupValidator
import io.github.willzy12h.nocturne.core.store.History
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.Bedding
import io.github.willzy12h.nocturne.core.store.MorningComfort
import io.github.willzy12h.nocturne.core.store.LoggedNotice
import io.github.willzy12h.nocturne.core.store.NoticeKind
import io.github.willzy12h.nocturne.core.store.Migrations
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.core.store.NotificationLog
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.core.store.SlotBackup
import io.github.willzy12h.nocturne.core.store.SnapshotInfo
import io.github.willzy12h.nocturne.core.store.SnapshotStore
import io.github.willzy12h.nocturne.core.store.WeeklySchedule
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.*
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything the app keeps, as JSON files in its private storage. Changes to profiles and settings are snapshotted
 * automatically (debounced), and on the first launch of each day.
 *
 * Every change is written durably, off the main thread and one at a time on [writer], before its new value is
 * published: a flow never shows something that a power cut could take back. When the write fails the old value stays
 * and the error is thrown to the caller. [writeFile] is how a file is written; tests replace it to make writes fail.
 */
@OptIn(FlowPreview::class)
class Repository(
    private val context: Context,
    scope: CoroutineScope,
    private val writer: CoroutineDispatcher = defaultWriter(),
    private val writeFile: (File, ByteArray) -> Unit = ::writeDurably,
    private val openInput: (Uri) -> InputStream? = { context.contentResolver.openInputStream(it) },
    private val openOutput: (Uri) -> OutputStream? = { context.contentResolver.openOutputStream(it, "wt") },
    /** How the restore journal is removed; tests replace it to make the removal fail. */
    private val deleteFile: (File) -> Unit = { AtomicFile(it).delete() },
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) {
    private val dir = context.filesDir
    /**
     * True when this start found neither saved profiles nor settings: a fresh install, or one whose data was wiped,
     * as installing a release over a test build (signed with another key) needs. The app then offers to restore a
     * backup file before anything is set up again.
     */
    val startedEmpty: Boolean = !File(dir, PROFILES).exists() && !File(dir, SETTINGS).exists()
    val snapshots = SnapshotStore(File(dir, "snapshots").toPath()) { now() }
    private val lock = Mutex()
    val operationAdmission = OperationAdmission()

    // Declared before the loads below, which add to them.
    /** Files found unreadable while loading, moved aside by the writer once the Repository is made. */
    private val toSetAside = mutableListOf<File>()
    /**
     * The contents, by file name, of a multi-file change ([writeAllOrNone]) that is committed (its journal is on disk)
     * but not yet completely written; null when there is none. What is shown already follows it, so it is finished on
     * disk before any of its files is written again ([finishJournalBefore]); otherwise the next start would roll it
     * forward over that write.
     */
    private var pendingJournal: Map<String, ByteArray>? = null
    // Complete any interrupted multi-file restore before individual files are loaded as one repository state.
    private val journalState = recoverPendingRestore()
    /** A journal still pending after start-up recovery: reported in [unreadable] until it is finished. */
    private var journalStuck = journalState == JournalState.STUCK
        set(value) { field = value; _restoreUnfinished.value = value }
    private val _restoreUnfinished = MutableStateFlow(journalState == JournalState.STUCK)
    /** True while a committed restore still isn't finished on disk ([RESTORE_JOURNAL] listed in [unreadable] for that
     * reason, not because a damaged journal was set aside). Dismissing the notice doesn't clear it. */
    val restoreUnfinished: StateFlow<Boolean> = _restoreUnfinished.asStateFlow()
    private val _unreadable = MutableStateFlow((readUnreadableMarker() + listOfNotNull(RESTORE_JOURNAL.takeIf { journalState != JournalState.NONE })).distinct())
    // Dismissing the unreadable-file notice must not make an unknown slot original safe to overwrite.
    private val _originalsBlocked = MutableStateFlow(File(dir, SLOT_BACKUPS_BLOCK).exists())
    /**
     * True while the saved slot originals are known to have been unreadable (IR-03): a slot with no saved original
     * must not be written, whatever the notice in [unreadable] says. It stays true across restarts and a plain
     * [dismissUnreadable], and is lifted only when the person accepts the loss with
     * `dismissUnreadable(acceptLostOriginals = true)`.
     */
    val originalsBlocked: StateFlow<Boolean> = _originalsBlocked.asStateFlow()
    private var originalsIntegrityBlocked: Boolean
        get() = _originalsBlocked.value
        set(value) { _originalsBlocked.value = value }
    /** When the loss of unreadable originals was accepted, or null; originals saved since are marked uncertain. */
    // A damaged record is set aside and reported, and read as accepted now: originals saved from now on stay
    // uncertain, while one saved earlier keeps the current-wins rule instead of giving way to any backup's.
    private var originalsLossAcceptedAt: String? =
        load(SLOT_BACKUPS_LOSS) { text -> decode(String.serializer(), text).also { require(runCatching { ZonedDateTime.parse(it) }.isSuccess) } }
            ?: now().toString().takeIf { SLOT_BACKUPS_LOSS in _unreadable.value }
    /**
     * Files that couldn't be read, so their defaults are showing instead. Each was moved aside as
     * `<name>.corrupt-<millis>`. Kept across restarts until a restore or [dismissUnreadable]; automatic snapshots are
     * paused meanwhile, so they don't push the good ones out.
     */
    val unreadable: StateFlow<List<String>> = _unreadable.asStateFlow()

    private val _profiles = MutableStateFlow(load(PROFILES) { decode(ListSerializer(Profile.serializer()), it) } ?: Presets.all)
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()
    private val settingsLoadedAt = now()
    private val _settings = MutableStateFlow(load(SETTINGS) { decode(Settings.serializer(), it) } ?.withoutUnidentifiedAlarms() ?: Settings().withoutUnidentifiedAlarms())
    val settings: StateFlow<Settings> = _settings.asStateFlow()
    // Publication signal, not persisted state: equal-value restores must still reconcile side effects.
    private val _settingsPublication = MutableStateFlow(0L)
    internal val settingsPublication: StateFlow<Long> = _settingsPublication.asStateFlow()
    // Unlike demoMode, this cannot conflate an enter/exit round trip back to the same value.
    private val _sessionRevision = MutableStateFlow(0L)
    internal val sessionRevision: StateFlow<Long> = _sessionRevision.asStateFlow()
    // Activity recreation keeps this instance; a new process/repository must invalidate every pending Share.
    private val shareInstanceNonce = UUID.randomUUID().toString()
    private val _slotBackups = MutableStateFlow(load(SLOT_BACKUPS, Migrations::decodeSlotBackups).orEmpty())
    /** What each device's slots held before the app first wrote them. See [recordOriginalSlot]. */
    val slotBackups: StateFlow<List<SlotBackup>> = _slotBackups.asStateFlow()
    private val _activeNight = MutableStateFlow(load(ACTIVE_NIGHT) { decode(ActiveNight.serializer().nullable, it) })
    val activeNight: StateFlow<ActiveNight?> = _activeNight.asStateFlow()
    private val _notices = MutableStateFlow(load(NOTICES) { decode(ListSerializer(LoggedNotice.serializer()), it) }.orEmpty())
    /** Every notification the app has shown, newest first. Not part of backups. */
    val notices: StateFlow<List<LoggedNotice>> = _notices.asStateFlow()
    private val _snapshotList = MutableStateFlow(snapshots.list())
    val snapshotList: StateFlow<List<SnapshotInfo>> = _snapshotList.asStateFlow()
    private val backupState = context.getSharedPreferences("backup-status", Context.MODE_PRIVATE)
    private val _backupProblem = MutableStateFlow(backupState.getString("problem", null))
    internal val backupProblem = _backupProblem.asStateFlow()

    private fun backupResult(operation: String, error: Throwable? = null) {
        if (isDemoSession || error is kotlinx.coroutines.CancellationException) return
        if (error == null && _backupProblem.value?.startsWith("$operation/") != true) return
        val value = if (error == null) null else "$operation/" + when (error) {
            is BackupException -> if (error.failure == BackupFailure.TOO_LARGE) "size" else "validation"
            else -> "storage"
        }
        _backupProblem.value = value
        backupState.edit { putString("problem", value) }
    }

    private inline fun <T> trackedSnapshot(action: () -> T): T = try {
        action().also { backupResult("snapshot") }
    } catch (e: Exception) {
        backupResult("snapshot", e)
        throw e
    }
    private val _historyErasurePending = MutableStateFlow(hasPendingErasure())
    val historyErasurePending = _historyErasurePending.asStateFlow()

    private val _runtime = MutableStateFlow(load(RUNTIME) { decode(RuntimeState.serializer(), it) } ?: RuntimeState())
    val runtime: StateFlow<RuntimeState> = _runtime.asStateFlow()
    private fun protectedHistoryIds() = setOfNotNull(_activeNight.value?.recordId, _runtime.value.ending?.identity?.nightId)

    private var expiredOnDisk = false
    private val _history = MutableStateFlow(load(HISTORY, Migrations::decodeHistory).orEmpty().let { records ->
        records.filter(retainCurrentHistory(now())).also { expiredOnDisk = it.size != records.size }
    })
    val history: StateFlow<List<NightRecord>> = _history.asStateFlow()
    suspend fun updateRuntime(change: (RuntimeState) -> RuntimeState) = update(_runtime, RUNTIME, RuntimeState.serializer(), change)

    private val _automation = MutableStateFlow(load(AUTOMATION) {
        decode(io.github.willzy12h.nocturne.platform.AutomationState.serializer(), it)
    } ?: io.github.willzy12h.nocturne.platform.AutomationState())
    val automation: StateFlow<io.github.willzy12h.nocturne.platform.AutomationState> = _automation.asStateFlow()
    suspend fun updateAutomation(change: (io.github.willzy12h.nocturne.platform.AutomationState) -> io.github.willzy12h.nocturne.platform.AutomationState) =
        update(_automation, AUTOMATION, io.github.willzy12h.nocturne.platform.AutomationState.serializer(), change)
    /** A queued report may outlive its target or demo session; reject it before any durable write. */
    suspend fun recordDeviceObservation(observation: io.github.willzy12h.nocturne.platform.DeviceObservation) = serially {
        if (_settings.value.deviceId() != observation.device) return@serially
        val state = _automation.value.copy(observed = observation)
        writeValue(AUTOMATION, io.github.willzy12h.nocturne.platform.AutomationState.serializer(), state)
        _automation.value = state
    }
    suspend fun claimAutomation(key: String, eligible: () -> Boolean = { true }): Boolean = serially {
        val current = _automation.value
        if (key in current.claims || !eligible()) false else {
            val next = current.copy(claims = (current.claims + key).takeLast(256))
            writeValue(AUTOMATION, io.github.willzy12h.nocturne.platform.AutomationState.serializer(), next)
            _automation.value = next
            true
        }
    }

    /** The same flows serve a disposable demo; their durable real values are restored verbatim on exit. */
    private data class SessionState(
        val settings: Settings,
        val profiles: List<Profile>,
        val history: List<NightRecord>,
        val originals: List<SlotBackup>,
        val activeNight: ActiveNight?,
        val runtime: RuntimeState,
        val automation: io.github.willzy12h.nocturne.platform.AutomationState,
        val notices: List<LoggedNotice>,
        val snapshots: List<SnapshotInfo>,
        val unreadable: List<String>,
        val originalsBlocked: Boolean,
        val originalsLossAcceptedAt: String?,
        val restoreUnfinished: Boolean,
    )
    @Volatile private var realSession: SessionState? = null
    /** Explicit demo is transient; a legacy persisted demo flag is migrated at actual application startup. */
    val isDemoSession: Boolean get() = realSession != null
    private val demoOriginals = ConcurrentHashMap<Int, SlotBackup>()
    @Volatile var startupMigrationBlocked: Boolean = false
        private set

    private fun captureSession() = SessionState(_settings.value, _profiles.value, _history.value, _slotBackups.value,
        _activeNight.value, _runtime.value, _automation.value, _notices.value, _snapshotList.value, _unreadable.value,
        originalsIntegrityBlocked, originalsLossAcceptedAt, _restoreUnfinished.value)

    private fun publishSession(state: SessionState) {
        _profiles.value = state.profiles
        _history.value = state.history
        _slotBackups.value = state.originals
        _activeNight.value = state.activeNight
        _runtime.value = state.runtime
        _automation.value = state.automation
        _notices.value = state.notices
        _snapshotList.value = state.snapshots
        _unreadable.value = state.unreadable
        originalsIntegrityBlocked = state.originalsBlocked
        originalsLossAcceptedAt = state.originalsLossAcceptedAt
        _restoreUnfinished.value = state.restoreUnfinished
        // Switch the transport only after every flow belongs to the incoming session.
        _settings.value = state.settings.withoutUnidentifiedAlarms()
        _sessionRevision.value += 1
        _settingsPublication.value += 1
    }

    internal suspend fun enterDemoSession() = serially {
        if (isDemoSession) return@serially
        check(!startupMigrationBlocked) { context.getString(R.string.gpt12_demo_migration_failed) }
        check(_activeNight.value == null) { context.getString(R.string.runtime_active_target) }
        val real = captureSession()
        val appearance = real.settings
        realSession = real
        demoOriginals.clear()
        publishSession(real.copy(
            settings = Settings(demoMode = true, fahrenheit = appearance.fahrenheit, simpleView = appearance.simpleView,
                themeMode = appearance.themeMode, nightPalette = appearance.nightPalette, dayPalette = appearance.dayPalette,
                scheduledDarkMinute = appearance.scheduledDarkMinute,
                scheduledLightMinute = appearance.scheduledLightMinute, alarmPackages = appearance.alarmPackages,
                acceptUnknownAlarmSource = false, alarmApps = appearance.alarmApps, alarmAppsChosen = appearance.alarmAppsChosen,
                quickControlsCollapsed = appearance.quickControlsCollapsed, collapsedTonightSections = appearance.collapsedTonightSections,
                tonightSectionOrder = appearance.tonightSectionOrder),
            profiles = Presets.all, history = emptyList(), originals = emptyList(), activeNight = null,
            runtime = RuntimeState(generation = real.runtime.generation + 1),
            automation = io.github.willzy12h.nocturne.platform.AutomationState(), notices = emptyList(),
            snapshots = emptyList(), unreadable = emptyList(), originalsBlocked = false,
            originalsLossAcceptedAt = null, restoreUnfinished = false,
        ))
    }

    internal suspend fun exitDemoSession() = serially {
        val real = realSession ?: return@serially
        publishSession(real)
        realSession = null
        demoOriginals.clear()
    }

    /** Must finish before Graph starts observers, schedulers, widgets or a first-screen connection. */
    internal suspend fun migrateLegacyDemoSelection(): Boolean = serially {
        if (isDemoSession) return@serially true
        if (startupMigrationBlocked) return@serially false
        val previous = _settings.value
        val demoNight = _activeNight.value?.takeIf { it.deviceId == DeviceId.DEMO }
        if (!previous.demoMode && previous.targetDevice != DeviceId.DEMO && demoNight == null) return@serially true
        val settings = previous.copy(demoMode = false, targetDevice = null, setupFanCheckedDevice = null, demoTargetMigrated = true)
        val active = _activeNight.value.takeUnless { it?.deviceId == DeviceId.DEMO }
        val oldRuntime = _runtime.value
        val demoNights = setOfNotNull(demoNight?.recordId,
            oldRuntime.retime?.takeIf { it.deviceId == DeviceId.DEMO }?.expected?.nightId,
            oldRuntime.alarmInbox?.takeIf { it.deviceId == DeviceId.DEMO }?.nightId,
            oldRuntime.resumeOffer?.night?.takeIf { it.deviceId == DeviceId.DEMO }?.recordId,
            oldRuntime.slotWrite?.takeIf { it.deviceId == DeviceId.DEMO }?.nightId)
        val clearEnd = oldRuntime.endRequested?.nightId in demoNights
        val runtime = oldRuntime.copy(
            localDeliveries = oldRuntime.localDeliveries.filterNot { it.expected.nightId in demoNights },
            alarmInbox = oldRuntime.alarmInbox?.takeUnless { it.deviceId == DeviceId.DEMO },
            ending = oldRuntime.ending?.takeUnless { it.identity.nightId in demoNights },
            endRequested = oldRuntime.endRequested.takeUnless { clearEnd },
            endRequestedLabel = oldRuntime.endRequestedLabel.takeUnless { clearEnd },
            endRequestedAt = oldRuntime.endRequestedAt.takeUnless { clearEnd },
            endRequestedEpoch = oldRuntime.endRequestedEpoch.takeUnless { clearEnd },
            endRequestedSequence = oldRuntime.endRequestedSequence.takeUnless { clearEnd },
            wakeSourceChange = oldRuntime.wakeSourceChange?.takeUnless { it.expected.nightId in demoNights },
            resumeOffer = oldRuntime.resumeOffer?.takeUnless { it.night.deviceId == DeviceId.DEMO },
            retime = oldRuntime.retime?.takeUnless { it.deviceId == DeviceId.DEMO },
            slotWrite = oldRuntime.slotWrite?.takeUnless { it.deviceId == DeviceId.DEMO },
            reason = oldRuntime.reason.takeUnless { demoNight != null },
            wakeShown = oldRuntime.wakeShown?.takeUnless { it.nightId in demoNights },
            manualWakeShown = oldRuntime.manualWakeShown && oldRuntime.wakeShown?.nightId !in demoNights,
        )
        try {
            writeAllOrNone(listOf(
                Write(SETTINGS, encode(Settings.serializer(), previous), encode(Settings.serializer(), settings)) {
                    _settings.value = settings; _settingsPublication.value += 1
                },
                Write(ACTIVE_NIGHT, encode(ActiveNight.serializer().nullable, _activeNight.value), encode(ActiveNight.serializer().nullable, active)) {
                    _activeNight.value = active
                },
                Write(RUNTIME, encode(RuntimeState.serializer(), oldRuntime), encode(RuntimeState.serializer(), runtime)) {
                    _runtime.value = runtime
                },
            ))
            true
        } catch (e: Exception) {
            // A readable file whose migration could not be saved is not described as corrupt.
            // The old journal and every existing preservation marker remain available for the next startup.
            _activeNight.value = active
            _runtime.value = runtime
            _settings.value = settings
            _settingsPublication.value += 1
            startupMigrationBlocked = true
            if (pendingJournal != null) {
                journalStuck = true
                _unreadable.value = (_unreadable.value + RESTORE_JOURNAL).distinct()
            }
            val notice = LoggedNotice(now().toString(), NoticeKind.PROBLEM,
                context.getString(R.string.gpt12_demo_migration_title), context.getString(R.string.gpt12_demo_migration_failed))
            _notices.value = NotificationLog.add(_notices.value, notice)
            runCatching { writeValue(NOTICES, ListSerializer(LoggedNotice.serializer()), _notices.value) }
            false
        }
    }

    private fun requireRealSession() {
        if (isDemoSession) throw IOException(context.getString(R.string.gpt12_demo_backup_unavailable))
    }

    init {
        // The removed updater no longer needs its local credential or last-check timestamp.
        context.getSharedPreferences("secrets", Context.MODE_PRIVATE).edit { remove("updateToken") }
        context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit { remove("lastCheck") }
        // Moving the unreadable files aside and saving the report are writes, so they wait for the writer. Every
        // later write queues behind this one, so nothing can be written over an unreadable file before it is moved.
        if (toSetAside.isNotEmpty()) scope.launch(writer) { serially { setAsidePending() } }
        if (hasPendingErasure()) scope.launch(writer) {
            try {
                serially { if (!isDemoSession) finishHistoryErasure() }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w(TAG, "History erasure still needs attention", e)
                addNotice(LoggedNotice(now().toString(), NoticeKind.PROBLEM,
                    context.getString(R.string.history_erasure_title), context.getString(R.string.history_erasure_pending)))
            }
        }
        if (journalStuck) scope.launch {
            runCatching {
                addNotice(LoggedNotice(now().toString(), NoticeKind.PROBLEM, context.getString(R.string.restore_unfinished_title),
                    context.getString(R.string.runtime_restore_unfinished_notice)))
            }.onFailure { Log.e(TAG, "Couldn't log the unfinished restore", it) }
        }
        if (_settings.value.selectedProfileId != null || (!startedEmpty && _settings.value.weeklySchedule == null)) scope.launch {
            try {
                serially {
                    if (isDemoSession) return@serially
                    val current = _settings.value
                    val migrated = current.migrateTonightChoice(settingsLoadedAt).let {
                        if (PROFILES in _unreadable.value || SETTINGS in _unreadable.value) it
                        else it.migrateWeeklySchedule(_profiles.value)
                    }
                    if (migrated == current) return@serially
                    writeValue(SETTINGS, Settings.serializer(), migrated)
                    publishSettings(migrated)
                }
            } catch (e: IOException) {
                // The readable legacy data still resolves the same way. A later edit can persist the migration.
                Log.w(TAG, "Couldn't save the profile schedule migration", e)
            }
        }
        scope.launch {
            combine(_profiles, _settings) { _, _ -> }.drop(1).debounce(30_000).collect { autoSnapshot() }
        }
        scope.launch {
            while (true) {
                autoSnapshot(pruneExpired = true)
                delay(java.time.Duration.ofDays(1).toMillis())
            }
        }
    }

    // Profiles and settings

    fun profile(id: String?): Profile? = _profiles.value.firstOrNull { it.id == id }

    /** The tonight-only choice, today's weekly assignment or the explicitly saved fallback, in that order. */
    fun tonightsProfile(now: ZonedDateTime = now()): Profile? =
        _settings.value.migrateTonightChoice(settingsLoadedAt).resolveProfile(_profiles.value, now)

    suspend fun saveProfile(profile: Profile) = serially {
        val list = _profiles.value
        val updated = if (list.any { it.id == profile.id }) list.map { if (it.id == profile.id) profile else it } else {
            if (list.size >= BackupValidator.PROFILE_CREATION_LIMIT)
                throw IOException(context.getString(R.string.profile_library_full, BackupValidator.PROFILE_CREATION_LIMIT))
            list + profile
        }
        writeProfileLibrary(updated)
    }

    /** One weekday and its new profile are a single write. Other assignments and auto-start keep their IDs. */
    internal suspend fun saveEveningCopy(original: Profile, edited: Profile, day: DayOfWeek, reviewed: WeeklySchedule,
        label: String, session: Long): String = serially {
        val library = _profiles.value
        val current = _settings.value
        if (session != _sessionRevision.value || current.effectiveWeeklySchedule(library) != reviewed ||
            profile(original.id) != original || edited.id != original.id) throw IOException(context.getString(R.string.shortcut_changed))
        if (library.size >= BackupValidator.PROFILE_CREATION_LIMIT)
            throw IOException(context.getString(R.string.profile_library_full, BackupValidator.PROFILE_CREATION_LIMIT))
        val duplicate = edited.copy(id = java.util.UUID.randomUUID().toString(), name = label, days = emptySet())
        writeProfileLibrary(library + duplicate, current.copy(weeklySchedule = reviewed.withProfile(day, duplicate.id)), journal = true)
        duplicate.id
    }

    suspend fun answerCooldownOffer(expected: Map<String, List<Phase>>, expectedSessionRevision: Long = sessionRevision.value): Boolean {
        val admission = operationAdmission.tryCommand() ?: throw importBusy()
        try {
            return serially {
                if (expectedSessionRevision != _sessionRevision.value || _settings.value.cooldownOfferAnswered) return@serially false
                if (SETTINGS in _unreadable.value || (expected.isNotEmpty() && PROFILES in _unreadable.value)) return@serially false
                if (expected.any { (id, afterWake) -> _profiles.value.firstOrNull { it.id == id }?.afterWake != afterWake }) return@serially false
                val settings = _settings.value.copy(cooldownOfferAnswered = true)
                if (expected.isEmpty()) {
                    writeValue(SETTINGS, Settings.serializer(), settings)
                    _settings.value = settings
                    _settingsPublication.value += 1
                } else {
                    val profiles = _profiles.value.map { profile ->
                        if (profile.id in expected) profile.copy(afterWake = listOf(Phase(Mode.COOL, 44, 30, 10))) else profile
                    }
                    writeAllOrNone(listOf(
                        Write(PROFILES, encode(ListSerializer(Profile.serializer()), _profiles.value), encode(ListSerializer(Profile.serializer()), profiles)) { _profiles.value = profiles },
                        Write(SETTINGS, encode(Settings.serializer(), _settings.value), encode(Settings.serializer(), settings)) {
                            _settings.value = settings
                            _settingsPublication.value += 1
                        },
                    ))
                }
                true
            }
        } finally { admission.close() }
    }

    /** UX-02: saves the Profiles list in [ids] order; a profile [ids] does not name keeps its place after them. */
    suspend fun reorderProfiles(ids: List<String>) = serially {
        val list = _profiles.value
        val byId = list.associateBy { it.id }
        writeProfileLibrary(ids.distinct().mapNotNull(byId::get) + list.filterNot { it.id in ids })
    }

    suspend fun deleteProfile(id: String, reviewed: Profile? = null) = serially {
        val list = _profiles.value
        val removed = list.firstOrNull { it.id == id } ?: return@serially
        if (reviewed != null && reviewed != removed) throw IOException(context.getString(R.string.shortcut_changed))
        val nap = if (isDemoSession) null else io.github.willzy12h.nocturne.night.ScheduledNap.pending(context)
            ?.takeIf { it.usesOpening(removed) }
        val remaining = list.filterNot { it.id == id }
        val settings = _settings.value
        val schedule = settings.effectiveWeeklySchedule(list).retainingProfiles(remaining)
        writeProfileLibrary(remaining, settings.copy(weeklySchedule = schedule).detachProfiles(setOf(id)), journal = true)
        if (nap != null) io.github.willzy12h.nocturne.night.ScheduledNap.cancel(context, nap.id)
    }

    /** Removing and re-adding the same built-in ID must never silently re-enable a start. */
    private fun Settings.detachProfiles(ids: Set<String>): Settings {
        val automatic = platform.autoStart
        val linked = automatic?.profileId in ids
        val choice = tonightChoice?.profileId in ids || selectedProfileId in ids
        val legacy = automatic == null && platform.chargerAutoStart && resolveBedtimeProfile(_profiles.value, now())?.id in ids
        return copy(
            tonightChoice = tonightChoice.takeUnless { choice },
            selectedProfileId = selectedProfileId.takeUnless { choice },
            tonightStageFans = tonightStageFans.takeUnless { choice || resolveProfile(_profiles.value, now())?.id in ids },
            platform = platform.copy(
                autoStart = if (linked) automatic?.copy(enabled = false, profileId = null) else automatic,
                chargerAutoStart = platform.chargerAutoStart && !legacy && !linked,
                chargerDevice = platform.chargerDevice.takeUnless { legacy || linked },
            ),
        )
    }

    suspend fun setWeeklyProfile(day: DayOfWeek, profileId: String?) = updateWeeklySchedule(profileId) {
        it.withProfile(day, profileId)
    }

    suspend fun setWeeklyFallback(profileId: String?) = updateWeeklySchedule(profileId) { it.copy(fallbackProfileId = profileId) }

    private suspend fun updateWeeklySchedule(profileId: String?, change: (WeeklySchedule) -> WeeklySchedule) = updateSettings {
        val profiles = _profiles.value
        if (profileId != null && profiles.none { it.id == profileId })
            throw IOException(context.getString(R.string.runtime_profile_deleted))
        it.copy(weeklySchedule = change(it.effectiveWeeklySchedule(profiles)))
    }

    suspend fun updateSettings(change: (Settings) -> Settings) = update(_settings, SETTINGS, Settings.serializer()) {
        change(it).migrateTonightChoice(now()).withoutUnidentifiedAlarms().let { changed ->
            val settings = if (PROFILES in _unreadable.value) changed else changed.migrateWeeklySchedule(_profiles.value)
            if (isDemoSession) settings.copy(demoMode = true, targetDevice = null, rememberedBedJets = emptyList(),
                setupFanCheckedDevice = null) else settings
        }
    }

    /** Freeze the schedule against the previous library before replacing, adding to or reordering that library. */
    private fun writeProfileLibrary(profiles: List<Profile>, settings: Settings = _settings.value.migrateWeeklySchedule(_profiles.value),
        journal: Boolean = false) {
        val serializer = ListSerializer(Profile.serializer())
        val priorSettings = _settings.value
        if (settings == priorSettings && !journal) {
            writeValue(PROFILES, serializer, profiles)
            _profiles.value = profiles
            return
        }
        writeAllOrNone(buildList {
            if (settings != priorSettings) {
                add(Write(SETTINGS, encode(Settings.serializer(), priorSettings), encode(Settings.serializer(), settings)) {
                    publishSettings(settings)
                })
            }
            add(Write(PROFILES, encode(serializer, _profiles.value), encode(serializer, profiles)) { _profiles.value = profiles })
        })
    }

    private fun publishSettings(settings: Settings) {
        _settings.value = settings
        _settingsPublication.value += 1
    }

    // Night state

    suspend fun setActiveNight(night: ActiveNight?) = update(_activeNight, ACTIVE_NIGHT, ActiveNight.serializer().nullable) { night }

    suspend fun addRecord(record: NightRecord) = update(_history, HISTORY, ListSerializer(NightRecord.serializer())) { list ->
        (list.filterNot { it.id == record.id } + record).filter(retainCurrentHistory(now()))
    }

    /** Keeps [days] of nights from now on; a shorter period deletes the older nights straight away. */
    suspend fun setHistoryKeepDays(days: Int) = serially {
        val keep = History.keepDays(days)
        if (isDemoSession) {
            _settings.value = _settings.value.copy(historyKeepDays = keep)
            _settingsPublication.value += 1
            return@serially
        }
        beginHistoryErasure(keep)
    }

    /** Deletes every saved night except one still running or being ended. Health Connect keeps its own copy. */
    suspend fun deleteHistory() = serially { if (!isDemoSession) beginHistoryErasure(null) }
    suspend fun retryHistoryErasure() = serially { if (!isDemoSession) finishHistoryErasure() }

    @Serializable private data class HistoryErasure(
        val protectedIds: Set<String>, val removeLiveIds: Set<String>, val cutoff: String?, val keepDays: Int?,
    )

    private fun hasPendingErasure() =
        File(dir, HISTORY_ERASURE).exists() || File(dir, "$HISTORY_ERASURE.bak").exists()

    private fun beginHistoryErasure(days: Int?) {
        if (hasPendingErasure()) finishHistoryErasure()
        finishJournalBefore(SETTINGS, HISTORY)
        val protected = protectedHistoryIds()
        val cutoff = days?.let { now().minusDays(minOf(it, History.keepDays(_settings.value.historyKeepDays)).toLong()) }
        val remove = _history.value.filterNot { it.id in protected || withinRetention(it, cutoff) }.map { it.id }.toSet()
        writeValue(HISTORY_ERASURE, HistoryErasure.serializer(), HistoryErasure(protected, remove, cutoff?.toString(), days))
        _historyErasurePending.value = true
        finishHistoryErasure()
    }

    private fun withinRetention(record: NightRecord, cutoff: ZonedDateTime?): Boolean =
        cutoff != null && runCatching { ZonedDateTime.parse(record.startedAt).isAfter(cutoff) }.getOrDefault(false)

    private fun retainCurrentHistory(at: ZonedDateTime): (NightRecord) -> Boolean {
        val cutoff = at.minusDays(History.keepDays(_settings.value.historyKeepDays).toLong())
        val protected = protectedHistoryIds()
        return { it.id in protected || withinRetention(it, cutoff) }
    }

    /** The marker contains IDs and a fixed cut-off, never a copy of the records being removed. */
    private fun finishHistoryErasure() {
        if (!hasPendingErasure()) return
        val file = File(dir, HISTORY_ERASURE)
        try {
            val request = decode(HistoryErasure.serializer(), AtomicFile(file).readFully().decodeToString())
            val cutoff = request.cutoff?.let(ZonedDateTime::parse)
            val protected = request.protectedIds + protectedHistoryIds()
            // Commands may have created a new night since a failed attempt. Never delete it on replay.
            val remaining = _history.value.filter { it.id !in request.removeLiveIds || it.id in protected }
            writeValue(HISTORY, ListSerializer(NightRecord.serializer()), remaining)
            _history.value = remaining
            request.keepDays?.takeIf { it != _settings.value.historyKeepDays }?.let { days ->
                val updated = _settings.value.copy(historyKeepDays = days)
                writeValue(SETTINGS, Settings.serializer(), updated)
                _settings.value = updated
                _settingsPublication.value += 1
            }
            snapshots.redactHistory { it.id in protected || withinRetention(it, cutoff) }
            deleteFile(file)
            if (hasPendingErasure()) throw IOException(context.getString(R.string.history_erasure_pending))
            syncDirectory(dir)
        } finally {
            // An unreadable snapshot must remain selectable for deletion rather than trapping the user.
            _historyErasurePending.value = hasPendingErasure()
            _snapshotList.value = snapshots.list(includeUnreadable = _historyErasurePending.value)
        }
    }

    suspend fun addEvent(recordId: String, event: HistoryEvent, standbyObservedAt: String? = null) =
        update(_history, HISTORY, ListSerializer(NightRecord.serializer())) { History.addEvent(it, recordId, event, standbyObservedAt) }

    /** Save at most one matching running receipt per five minutes without collecting further telemetry. */
    suspend fun recordRunningReport(night: ActiveNight, receivedAt: ZonedDateTime) {
        if (isDemoSession || night.isTestRun || DeviceId.isDemo(night.deviceId)) return
        fun due(record: NightRecord): Boolean {
            if (record.id != night.recordId || !DeviceId.same(record.deviceId, night.deviceId)) return false
            val last = record.lastRunningObservedAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
            return last == null || java.time.Duration.between(last, receivedAt).toMinutes() >= 5
        }
        if (_history.value.none(::due)) return
        serially {
            if (isDemoSession || _activeNight.value?.identity != night.identity) return@serially
            val current = _history.value
            val index = current.indexOfFirst(::due)
            if (index < 0) return@serially
            val amended = current.toMutableList().apply { this[index] = this[index].copy(lastRunningObservedAt = receivedAt.toString()) }
            writeValue(HISTORY, ListSerializer(NightRecord.serializer()), amended)
            _history.value = amended
        }
    }

    /** The ending journal can replay after a crash without duplicating an event or advancing its export version. */
    suspend fun completeHistoryRecord(recordId: String, event: HistoryEvent, confirmedCompletionAt: String?,
        standbyObservedAt: String? = null) = serially {
            if (_settings.value.demoMode) return@serially
            val before = _history.value
            val records = before.map { record ->
                if (record.id != recordId) record else {
                    val events = if (event in record.events) record.events else record.events + event
                    val completed = confirmedCompletionAt?.takeIf {
                        record.bedJetRunConfirmed && !record.isTestRun && !DeviceId.isDemo(record.deviceId) &&
                            event.kind == EventKind.ENDED && events.none { e -> e.kind in
                                setOf(EventKind.ERROR, EventKind.STOPPED, EventKind.REMOTE_CHANGE, EventKind.RECOVERED) }
                    }
                    val observed = standbyObservedAt?.takeUnless { record.isTestRun || DeviceId.isDemo(record.deviceId) } ?: record.standbyObservedAt
                    if (completed == null || completed == record.confirmedCompletionAt) record.copy(events = events, standbyObservedAt = observed)
                    else record.copy(events = events, standbyObservedAt = observed, confirmedCompletionAt = completed,
                        healthExportVersion = maxOf(record.healthExportVersion.saturatedIncrement(),
                            java.time.ZonedDateTime.parse(completed).toInstant().toEpochMilli(), 1))
                }
            }
            if (records != before) {
                writeValue(HISTORY, ListSerializer(NightRecord.serializer()), records)
                _history.value = records
            }
        }

    private fun Long.saturatedIncrement(): Long = if (this == Long.MAX_VALUE) this else this + 1

    /** Feedback is linked to a completed record. Rating alone never edits a reusable profile. */
    suspend fun recordMorningCheckIn(nightId: String, comfort: MorningComfort, bedding: Bedding? = null,
        expectedFeedback: HistoryEvent? = null): MorningCheckIn? = serially {
        val night = _history.value.firstOrNull { it.id == nightId } ?: return@serially null
        if (night.isTestRun) return@serially null
        if (_activeNight.value?.recordId == nightId ||
            night.events.lastOrNull { it.kind == EventKind.MORNING_FEEDBACK } != expectedFeedback) return@serially null
        val end = night.events.lastOrNull { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED } ?: return@serially null
        val detail = context.getString(when (comfort) {
            MorningComfort.TOO_HOT -> R.string.checkin_too_hot
            MorningComfort.JUST_RIGHT -> R.string.checkin_just_right
            MorningComfort.TOO_COLD -> R.string.checkin_too_cold
        })
        val feedback = HistoryEvent(now().toString(), EventKind.MORNING_FEEDBACK, detail, comfort, bedding)
        val revised = night.copy(events = night.events.filterNot { it.kind == EventKind.MORNING_FEEDBACK } + feedback)
        val updated = _history.value.map { if (it.id == nightId) revised else it }
        writeValue(HISTORY, ListSerializer(NightRecord.serializer()), updated)
        _history.value = updated
        makeMorningCheckIn(revised, end.at, comfort)
    }

    /** Rebuilds the preview after screen recreation; an applied suggestion is no longer offered. */
    fun morningCheckIn(nightId: String): MorningCheckIn? {
        val night = _history.value.firstOrNull { it.id == nightId } ?: return null
        if (night.isTestRun) return null
        if (_activeNight.value?.recordId == nightId) return null
        val end = night.events.lastOrNull { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED } ?: return null
        val comfort = night.events.lastOrNull { it.kind == EventKind.MORNING_FEEDBACK }?.comfort ?: return null
        return makeMorningCheckIn(night, end.at, comfort)
    }

    private fun makeMorningCheckIn(night: NightRecord, endedAt: String, comfort: MorningComfort): MorningCheckIn {
        val suggestion = if (night.events.any { it.kind == EventKind.MORNING_SUGGESTION_APPLIED }) null else
            _profiles.value.firstOrNull { it.id == night.profileId }?.let { profile ->
                proposedMiddle(profile, comfort)?.let { MiddleSuggestion(night.id, profile.id, comfort, profile.middle, profile.limits, it) }
            }
        return MorningCheckIn(night, endedAt, comfort, suggestion)
    }

    /** Accept only the exact Middle edit the person previewed, with a matching live profile and feedback. */
    suspend fun acceptMorningSuggestion(suggestion: MiddleSuggestion): Boolean = serially {
        val night = _history.value.firstOrNull { it.id == suggestion.nightId } ?: return@serially false
        if (night.isTestRun) return@serially false
        if (_activeNight.value?.recordId == night.id || night.profileId != suggestion.profileId ||
            night.events.none { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED } ||
            night.events.none { it.kind == EventKind.MORNING_FEEDBACK && it.comfort == suggestion.comfort } ||
            night.events.any { it.kind == EventKind.MORNING_SUGGESTION_APPLIED }) return@serially false
        val profile = _profiles.value.firstOrNull { it.id == suggestion.profileId } ?: return@serially false
        // Legacy nights without a saved profile can still compile their effective plan from this reusable profile.
        // Keep a preview available until that night has ended rather than changing its fallback under it.
        if (_activeNight.value?.profileId == profile.id) return@serially false
        if (profile.middle != suggestion.expectedMiddle || profile.limits != suggestion.expectedLimits ||
            proposedMiddle(profile, suggestion.comfort) != suggestion.proposedMiddle) return@serially false
        val profiles = _profiles.value.map { if (it.id == profile.id) it.copy(middle = suggestion.proposedMiddle) else it }
        val hot = suggestion.comfort == MorningComfort.TOO_HOT
        val detail = context.getString(if (suggestion.changesFan) { if (hot) R.string.history_accepted_more_fan else R.string.history_accepted_less_fan }
            else if (hot) R.string.history_accepted_lower_temp else R.string.history_accepted_higher_temp)
        val history = History.addEvent(_history.value, night.id,
            HistoryEvent(now().toString(), EventKind.MORNING_SUGGESTION_APPLIED, detail))
        writeAllOrNone(listOf(
            Write(PROFILES, encode(ListSerializer(Profile.serializer()), _profiles.value), encode(ListSerializer(Profile.serializer()), profiles)) {
                _profiles.value = profiles
            },
            Write(HISTORY, encode(ListSerializer(NightRecord.serializer()), _history.value), encode(ListSerializer(NightRecord.serializer()), history)) {
                _history.value = history
            },
        ))
        true
    }

    /**
     * Saves what [deviceId]'s [slot] held before the app writes to it: [program], or an empty-slot marker when null.
     * The first original is kept: once a slot is recorded, later calls return that record unchanged, since by then
     * the slot may hold the app's own program. Throws when it can't be saved, and then the slot must not be written.
     */
    suspend fun recordOriginalSlot(deviceId: String, slot: Int, program: StoredProgram?): SlotBackup = serially {
        if (isDemoSession) {
            check(deviceId == DeviceId.DEMO) { context.getString(R.string.gpt12_demo_backup_unavailable) }
            return@serially demoOriginals.getOrPut(slot) { SlotBackup(DeviceId.DEMO, slot, program, now().toString()) }
        }
        if (originalsIntegrityBlocked && _slotBackups.value.none { it.deviceId == deviceId && it.slot == slot }) {
            throw SlotBackupsUnreadable()
        }
        adoptMigrated(deviceId)
        // After the loss was accepted the slot may hold the app's own programme, so the record says it may.
        originalSlot(deviceId, slot) ?: SlotBackup(deviceId, slot, program, now().toString(), uncertain = originalsLossAcceptedAt != null).also { backup ->
            val list = _slotBackups.value + backup
            writeValue(SLOT_BACKUPS, ListSerializer(SlotBackup.serializer()), list)
            _slotBackups.value = list
        }
    }

    /** Whether [deviceId]'s [slot] has no saved original while the saved originals are unreadable, so it must not be
     * written: the check [recordOriginalSlot] makes, asked before any work starts (IR-03). */
    fun originalsUnreadableFor(deviceId: String, slot: Int): Boolean = originalsIntegrityBlocked && originalSlot(deviceId, slot) == null

    /** What [deviceId]'s [slot] held before the app first wrote to it, or null when that wasn't recorded. */
    fun originalSlot(deviceId: String, slot: Int): SlotBackup? =
        if (isDemoSession) demoOriginals[slot].takeIf { deviceId == DeviceId.DEMO }
        else _slotBackups.value.firstOrNull { it.deviceId == deviceId && it.slot == slot }
            ?: _slotBackups.value.firstOrNull { it.slot == slot && !it.imported && adopts(deviceId, it.deviceId) }

    /**
     * The slot backups that count for [deviceId], to tell NightRunner which slots are already backed up. A real
     * BedJet first adopts, durably, any original saved before devices were recorded for a slot it has none for: that
     * original came from the BedJet the app was used with, while the slot may by now hold the app's own program. With
     * no BedJet chosen (null) those migrated originals are returned as they are, so nothing is saved over them. The
     * demo unit never adopts them.
     */
    suspend fun originalsFor(deviceId: String?): List<SlotBackup> {
        if (isDemoSession) return if (deviceId == DeviceId.DEMO) demoOriginals.values.sortedBy { it.slot } else emptyList()
        if (deviceId == null) return _slotBackups.value.filter { it.deviceId == Migrations.UNKNOWN_DEVICE }
        serially { adoptMigrated(deviceId) }
        return _slotBackups.value.filter { it.deviceId == deviceId }
    }

    suspend fun addNotice(notice: LoggedNotice) =
        update(_notices, NOTICES, ListSerializer(LoggedNotice.serializer())) { NotificationLog.add(it, notice) }

    suspend fun clearNotices() = update(_notices, NOTICES, ListSerializer(LoggedNotice.serializer())) { emptyList() }

    /**
     * Stops reporting the files listed in [unreadable]. Their set-aside copies stay where they are.
     *
     * A plain dismissal leaves [originalsBlocked] as it is. With [acceptLostOriginals], asked only after the person
     * has explicitly confirmed that the saved originals of the slots with none are lost, it also lifts that barrier
     * (IR-03): the acceptance is recorded durably first (`slot-backups-loss-accepted.json`, its time), then the
     * barrier file is removed. From then on a slot with no saved original can be written; what it holds then is
     * saved as its original, marked [SlotBackup.uncertain], as it may be one of the app's own programmes. Throws,
     * changing nothing it hasn't recorded, when that can't be saved. Does nothing extra while the originals are
     * readable.
     */
    suspend fun dismissUnreadable(acceptLostOriginals: Boolean = false) = serially {
        requireRealSession()
        if (acceptLostOriginals && originalsIntegrityBlocked) acceptOriginalsLoss()
        clearUnreadable()
    }

    /** Records the accepted loss, then lifts the barrier. Call on the writer. */
    private fun acceptOriginalsLoss() {
        requireRealSession()
        // With no barrier file the unreadable file couldn't be set aside yet; the next start tries again first.
        if (!File(dir, SLOT_BACKUPS_BLOCK).exists()) {
            throw IOException(context.getString(R.string.runtime_originals_not_set_aside))
        }
        val at = now().toString()
        writeValue(SLOT_BACKUPS_LOSS, String.serializer(), at)
        originalsLossAcceptedAt = at
        runCatching { deleteFile(File(dir, SLOT_BACKUPS_BLOCK)) }.onFailure { Log.w(TAG, "Couldn't remove $SLOT_BACKUPS_BLOCK", it) }
        if (File(dir, SLOT_BACKUPS_BLOCK).exists()) throw IOException(context.getString(R.string.runtime_originals_block_stuck))
        originalsIntegrityBlocked = false
    }

    // Backups

    /** Everything a real-session backup holds; private preferences are excluded. */
    fun bundle(): BackupBundle {
        requireRealSession()
        if (hasPendingErasure()) throw IOException(context.getString(R.string.history_erasure_pending))
        val at = now()
        val profiles = _profiles.value
        return BackupBundle(
            createdAt = at.toString(),
            profiles = profiles,
            settings = _settings.value.migrateWeeklySchedule(profiles),
            slotBackups = _slotBackups.value,
            history = _history.value.filter(retainCurrentHistory(at)),
        )
    }

    suspend fun historyForExport(): List<NightRecord> = serially { bundle().history }

    suspend fun snapshotNow(label: String) = serially {
        requireRealSession()
        trackedSnapshot { snapshots.save(bundle(), label.ifBlank { context.getString(R.string.snapshot_label_manual) }, manual = true) }
        _snapshotList.value = snapshots.list()
    }

    /**
     * Saves a snapshot labelled "Before reset", so a reset to the defaults can be put back from Backups. The demo saves
     * nothing, so it has nothing to keep.
     */
    suspend fun snapshotBeforeReset() = serially { snapshotBeforeResetLocked() }

    private fun snapshotBeforeResetLocked() {
        if (isDemoSession) return
        trackedSnapshot { snapshots.save(bundle(), context.getString(R.string.snapshot_label_before_reset), manual = true) }
        _snapshotList.value = snapshots.list()
    }

    /**
     * Puts every built-in profile back as it ships and adds back any that were deleted. The weekly schedule and
     * the person's own profiles stay as they are. A snapshot is saved first.
     */
    suspend fun restoreBuiltInProfiles() = serially {
        snapshotBeforeResetLocked()
        val current = _profiles.value
        val restored = Presets.restore(current)
        val returning = restored.map { it.id }.toSet() - current.map { it.id }.toSet()
        if (returning.isNotEmpty() && !isDemoSession) {
            val booked = io.github.willzy12h.nocturne.night.ScheduledNap.pending(context)
            if (booked != null && restored.any { it.id in returning && booked.usesOpening(it) })
                io.github.willzy12h.nocturne.night.ScheduledNap.cancel(context, booked.id)
        }
        val settings = _settings.value
        writeProfileLibrary(restored, settings.copy(
            weeklySchedule = settings.effectiveWeeklySchedule(current).retainingProfiles(current)
        ).detachProfiles(returning))
    }

    suspend fun deleteSnapshot(id: String) = serially {
        requireRealSession()
        snapshots.delete(id)
        if (hasPendingErasure()) finishHistoryErasure() else _snapshotList.value = snapshots.list()
    }

    /**
     * Replaces profiles, settings and history with [bundle]'s, after saving what was there as a manual snapshot named
     * [label]. An invalid bundle is refused with [BackupException], listing every problem, before anything changes.
     *
     * The chosen BedJet, local device associations and the night under way are kept: a restore changes what the app
     * knows, never which BedJet it talks to or what that BedJet is doing. Slot backups are merged, current ones
     * winning: an older bundle's backup of a slot may be one of the app's own programs, not the user's original.
     * Everything is written before anything is published; if a write fails the files already written are put back.
     * If that fails too the restore stays committed and is finished later: see [writeAllOrNone] and [RestoreUnfinished].
     */
    suspend fun restore(bundle: BackupBundle, label: String = context.getString(R.string.snapshot_label_before_import)) {
        requireRealSession()
        val errors = BackupValidator.validate(bundle)
        if (errors.isNotEmpty()) throw BackupException(errors)
        if (bundle.scope == BackupScope.PROFILE) return applyImport(previewImport(bundle, label))
        val admission = operationAdmission.tryImport() ?: throw importBusy()
        try { serially {
            requireImportIdle()
            // Validation before queueing is only an early error. Re-read the actual bundle under the writer,
            // then freeze it so a mutable caller cannot change what is written after this final validation.
            val finalErrors = BackupValidator.validate(bundle)
            if (finalErrors.isNotEmpty()) throw BackupException(finalErrors)
            val checked = BackupCodec.decode(BackupCodec.portable(bundle))
            val checkedErrors = BackupValidator.validate(checked)
            if (checkedErrors.isNotEmpty()) throw BackupException(checkedErrors)
            restoreLocked(checked, label)
        } } finally { admission.close() }
    }

    private fun importBusy() = BackupException(context.getString(R.string.import_busy), failure = BackupFailure.BUSY)

    /** A durable pending intention survives process queues; an already scheduled future alarm is not pending work. */
    private fun requireImportIdle() {
        if (hasPendingErasure()) throw IOException(context.getString(R.string.history_erasure_pending))
        val runtime = _runtime.value
        val night = _activeNight.value
        val pendingJob = context.getSystemService(android.app.job.JobScheduler::class.java)
            ?.getPendingJob(io.github.willzy12h.nocturne.platform.ChargerJobs.ID)
        if (pendingJournal != null || _restoreUnfinished.value ||
            runtime.slotWrite?.confidence == io.github.willzy12h.nocturne.core.night.Confidence.PENDING ||
            night?.confidence == io.github.willzy12h.nocturne.core.night.Confidence.PENDING || night?.pending != null ||
            runtime.retime != null || runtime.alarmInbox != null || runtime.localDeliveries.isNotEmpty() ||
            pendingJob?.isPeriodic == false) throw importBusy()
    }

    /** Selection, tonight's live record and protected originals remain local. */
    private fun restoreProjection(bundle: BackupBundle, restoreAt: ZonedDateTime): BackupBundle {
        val current = _settings.value.migrateTonightChoice(restoreAt)
        // Tonight's choice and override stay as they are. A version 1 selection in the bundle is migrated, as the
        // app's own is, so it becomes tonight's choice only when there is none (IR-30).
        val window = current.wakeWindow(restoreAt)?.takeIf { current.validWakeProtection() != null }
        val partial = bundle.scope == BackupScope.SETTINGS_AND_PROFILES
        val choice = current.resolveTonightChoice(restoreAt)
        val importedSettings = bundle.settings.copy(tonightChoice = choice, tonightOverride = current.resolveWakeOverride(restoreAt),
            tonightWakeWindow = window, tonightStageFans = null,
            wakeProtection = bundle.settings.validWakeProtection() ?: current.validWakeProtection()?.takeIf { window != null },
            historyKeepDays = if (partial) current.historyKeepDays else bundle.settings.historyKeepDays)
            .migrateTonightChoice(restoreAt)
        val schedule = importedSettings.effectiveWeeklySchedule(bundle.profiles).retainingProfiles(bundle.profiles)
        val before = current.resolveProfile(_profiles.value, restoreAt)
        val after = importedSettings.resolveProfile(bundle.profiles, restoreAt)
        val edits = current.tonightStageFans?.takeIf { it.evening == null || it.evening == current.manualNightDate(restoreAt).toString() }
            ?.takeIf { before != null && before == after }
        val settings = importedSettings.copy(weeklySchedule = schedule, tonightStageFans = edits,
            allowLockedOff = current.allowLockedOff, demoMode = current.demoMode, targetDevice = current.targetDevice,
            rememberedBedJets = current.rememberedBedJets, demoTargetMigrated = current.demoTargetMigrated,
            setupFanCheckedDevice = current.setupFanCheckedDevice,
            platform = bundle.settings.platform.copy(chargerAutoStart = false, chargerDevice = null, healthSleepExport = false,
                autoStart = bundle.settings.platform.autoStart?.copy(enabled = false))).withoutUnidentifiedAlarms()
            // Like the automatic actions above, "always use unnamed alarms" is chosen again on this phone, not restored.
            .let { if (it.unnamedAlarms == io.github.willzy12h.nocturne.core.store.UnnamedAlarms.ALWAYS)
                it.copy(unnamedAlarms = io.github.willzy12h.nocturne.core.store.UnnamedAlarms.ASK) else it }
        if (partial) return bundle().copy(profiles = bundle.profiles, settings = settings)
        // Tonight's record, and that of a night being ended (its end is still to be added), are kept as they are.
        val tonight = setOfNotNull(_activeNight.value?.recordId, _runtime.value.ending?.identity?.nightId)
        val carried = _history.value.filter { it.id in tonight }
        val localHistory = _history.value.associateBy { it.id }
        val importedHistory = bundle.history.map { incoming ->
            val unverified = withoutImportedProof(incoming)
            // An identical local record keeps only the proof already held locally; a file cannot mint proof,
            // reset an exported marker or change a record while carrying its old hardware confirmation.
            localHistory[incoming.id]?.takeIf { withoutImportedProof(it) == unverified } ?: unverified
        }
        val history = History.prune(importedHistory, restoreAt, bundle.settings.historyKeepDays).filterNot { restored -> carried.any { it.id == restored.id } } + carried
        val slotBackups = _slotBackups.value.let { current ->
            val incoming = bundle.slotBackups.map { it.copy(imported = true, deviceId = canonicalImportDevice(it.deviceId)) }
            // One saved after the loss of unreadable originals was accepted may be the app's own programme, so
            // the bundle's exact record of that BedJet's slot replaces it.
            val list = current.filterNot { saved -> savedAfterLoss(saved) && incoming.any { DeviceId.same(it.deviceId, saved.deviceId) && it.slot == saved.slot } }
            list + incoming.filter { restored -> list.none { it.covers(restored) } }
        }
        return bundle.copy(settings = settings, history = history, slotBackups = slotBackups)
    }

    private fun canonicalImportDevice(id: String): String = DeviceId.address(id)?.let(DeviceId::ble) ?: id

    private fun withoutImportedProof(night: NightRecord): NightRecord = night.copy(
        deviceId = canonicalImportDevice(night.deviceId), bedJetRunConfirmed = false, confirmedCompletionAt = null,
        healthExportVersion = 0, healthExportedVersion = 0)

    /** Locally protected originals and nights may take a valid incoming archive beyond the reader's limits. */
    private fun requireRestorableProjection(projected: BackupBundle) {
        BackupCodec.verifiedBytes(BackupCodec.portable(projected))
    }

    /** Called only with exclusive import admission and the repository writer held. */
    private fun restoreLocked(bundle: BackupBundle, label: String, projected: BackupBundle = restoreProjection(bundle, now())) {
        requireRealSession()
        requireRestorableProjection(projected)
        val profiles = projected.profiles
        val settings = projected.settings
        val history = projected.history
        val slotBackups = projected.slotBackups
        trackedSnapshot { snapshots.save(bundle(), label, manual = true) }
        _snapshotList.value = snapshots.list()
        if (bundle.scope == BackupScope.SETTINGS_AND_PROFILES) {
            writeProfileLibrary(profiles, settings, journal = true)
            _sessionRevision.value += 1
            return
        }
        writeAllOrNone(listOf(
            Write(PROFILES, encode(ListSerializer(Profile.serializer()), _profiles.value), encode(ListSerializer(Profile.serializer()), profiles)) {
                _profiles.value = profiles
            },
            Write(SETTINGS, encode(Settings.serializer(), _settings.value), encode(Settings.serializer(), settings)) {
                _settings.value = settings
                _settingsPublication.value += 1
                _sessionRevision.value += 1
            },
            Write(HISTORY, encode(ListSerializer(NightRecord.serializer()), _history.value), encode(ListSerializer(NightRecord.serializer()), history)) {
                _history.value = history
            },
            Write(SLOT_BACKUPS, encode(ListSerializer(SlotBackup.serializer()), _slotBackups.value), encode(ListSerializer(SlotBackup.serializer()), slotBackups)) {
                _slotBackups.value = slotBackups
                clearUnreadable()
            },
        ))
    }

    /** Build a read-only review. No snapshot or repository file is written until the person applies it. */
    suspend fun previewImport(bundle: BackupBundle,
        label: String = context.getString(R.string.snapshot_label_before_import), profilesOnly: Boolean = false,
        sourceSnapshotId: String? = null): ImportPreview {
        val onlyProfiles = profilesOnly || bundle.scope == BackupScope.PROFILE
        val admission = operationAdmission.tryImport() ?: throw importBusy()
        try { return serially {
            requireImportIdle()
            val current = bundle()
            val errors = BackupValidator.validate(bundle)
            if (errors.isNotEmpty()) return@serially ImportPreview("", "", label, bundle.createdAt,
                ImportArea.entries.map { ImportSection(it, emptyList()) }, emptySet(), emptyList(), errors.size, profilesOnly)
            // A newly shared profile never silently replaces a locally assigned profile with the same ID.
            val shared = bundle.profiles.singleOrNull()?.takeIf { bundle.scope == BackupScope.PROFILE }
            val copy = shared?.takeIf { profile(it.id)?.let { local -> local != it } == true }
            val input = if (copy == null) bundle else bundle.copy(profiles = listOf(copy.copy(
                id = java.util.UUID.randomUUID().toString(), days = emptySet(),
                name = context.getString(R.string.profiles_copy_name, copy.name.take(100)))))
            val encoded = BackupCodec.portable(input)
            val checked = BackupCodec.decode(encoded)
            val finalErrors = BackupValidator.validate(checked)
            if (finalErrors.isNotEmpty()) throw BackupException(finalErrors)
            val projected = if (onlyProfiles) profileImportProjection(checked) else restoreProjection(checked, now())
            try {
                requireRestorableProjection(projected)
            } catch (e: BackupException) {
                return@serially ImportPreview("", "", label, checked.createdAt,
                    ImportArea.entries.map { ImportSection(it, emptyList()) }, emptySet(), emptyList(), e.errors.size, profilesOnly)
            }
            val sections = importSections(current, if (onlyProfiles) projected else checked, projected)
            val impact = importImpact(current, projected, now())
            if (onlyProfiles) return@serially ImportPreview(encoded, importFingerprint(projected), label, checked.createdAt,
                sections, emptySet(), emptyList(), 0, profilesOnly = true, impact = impact, addedAsCopy = copy != null)
            val originals = checked.slotBackups + projected.slotBackups
            val devices = (listOfNotNull(checked.settings.targetDevice, checked.settings.setupFanCheckedDevice,
                checked.settings.platform.chargerDevice, checked.settings.platform.autoStart?.deviceId) +
                checked.settings.rememberedBedJets + checked.slotBackups.map { it.deviceId } + checked.history.map { it.deviceId }).distinct().sorted()
            val warnings = buildSet {
                if (io.github.willzy12h.nocturne.core.plan.NapProgramme.needsReview(checked.settings.napPreset))
                    add(ImportWarning.NAP_REVIEW)
                if (originals.any { it.uncertain || savedAfterLoss(it) }) add(ImportWarning.UNCERTAIN_ORIGINALS)
                if (originals.any { it.deviceId == Migrations.UNKNOWN_DEVICE }) add(ImportWarning.UNASSIGNED_ORIGINALS)
                if (devices.isNotEmpty()) add(ImportWarning.DEVICE_ASSOCIATIONS)
                if (checked.slotBackups.any { original -> original.program?.steps.orEmpty().any {
                        it.mode != io.github.willzy12h.nocturne.core.protocol.Mode.STANDBY &&
                            it.mode != io.github.willzy12h.nocturne.core.protocol.Mode.WAIT && it.temperature !in it.mode.temperatureRange
                    } }) add(ImportWarning.UNSUPPORTED_ORIGINALS)
                if (sections.first { it.area == ImportArea.ORIGINALS }.count(ImportDisposition.PRESERVED) > 0)
                    add(ImportWarning.ORIGINALS_PROTECTED)
                if (sections.first { it.area == ImportArea.HISTORY }.count(ImportDisposition.OMITTED) > 0)
                    add(ImportWarning.HISTORY_OMITTED)
                if (checked.settings.platform.chargerAutoStart || current.settings.platform.chargerAutoStart ||
                    checked.settings.platform.autoStart?.enabled == true || current.settings.platform.autoStart?.enabled == true ||
                    checked.settings.platform.healthSleepExport || current.settings.platform.healthSleepExport)
                    add(ImportWarning.AUTOMATIC_ACTIONS_DISABLED)
            }
            ImportPreview(encoded, importFingerprint(projected), label, checked.createdAt, sections, warnings, devices, 0,
                sourceSnapshotId = sourceSnapshotId, impact = impact, settingsOnly = checked.scope == BackupScope.SETTINGS_AND_PROFILES)
        } } finally { admission.close() }
    }

    /** Profiles import merges by ID; every other part of the local bundle remains byte-for-byte owned locally. */
    private fun profileImportProjection(incoming: BackupBundle): BackupBundle {
        val replacements = incoming.profiles.associateBy { it.id }
        val current = _profiles.value
        val currentIds = current.map { it.id }.toSet()
        return bundle().copy(profiles = current.map { replacements[it.id] ?: it } + incoming.profiles.filter { it.id !in currentIds })
    }

    suspend fun previewSnapshot(id: String): ImportPreview? {
        val bundle = serially {
            bundle() // Enforce the real-session boundary before reading a saved snapshot, under the writer.
            retainedSnapshot(id)
        } ?: return null
        return previewImport(bundle, context.getString(R.string.snapshot_label_before_restore), sourceSnapshotId = id)
    }

    /** Compare the data and protection state as well as the projected result, including time-based retention. */
    private fun importFingerprint(projected: BackupBundle): String {
        val state = JsonArray(listOf(
            BackupCodec.json.encodeToJsonElement(BackupBundle.serializer(), bundle().copy(createdAt = "")),
            BackupCodec.json.encodeToJsonElement(BackupBundle.serializer(), projected.copy(createdAt = "")),
            BackupCodec.json.encodeToJsonElement(ActiveNight.serializer().nullable, _activeNight.value),
            BackupCodec.json.encodeToJsonElement(RuntimeState.serializer(), _runtime.value),
            JsonPrimitive(_sessionRevision.value),
            JsonPrimitive(originalsIntegrityBlocked), JsonPrimitive(originalsLossAcceptedAt),
            JsonArray(_unreadable.value.map(::JsonPrimitive)),
        ))
        return digest(state.toString().toByteArray(Charsets.UTF_8))
    }

    /** Revalidate the reviewed bytes and local state after the writer wait, then apply that exact projection. */
    suspend fun applyImport(preview: ImportPreview) {
        if (!preview.canApply) throw BackupException("BACKUP_FIELD_INVALID")
        val admission = operationAdmission.tryImport() ?: throw importBusy()
        try { serially {
            requireImportIdle()
            val checked = BackupCodec.decode(preview.encodedInput)
            if (preview.sourceSnapshotId != null && retainedSnapshot(preview.sourceSnapshotId) != checked)
                throw BackupException(context.getString(R.string.import_preview_changed), failure = BackupFailure.CHANGED)
            val errors = BackupValidator.validate(checked)
            if (errors.isNotEmpty()) throw BackupException(errors)
            val projected = if (preview.profilesOnly) profileImportProjection(checked) else restoreProjection(checked, now())
            if (importFingerprint(projected) != preview.expectedState)
                throw BackupException(context.getString(R.string.import_preview_changed), failure = BackupFailure.CHANGED)
            if (preview.profilesOnly) {
                requireRestorableProjection(projected)
                trackedSnapshot { snapshots.save(bundle(), preview.snapshotLabel, manual = true) }
                _snapshotList.value = snapshots.list()
                writeProfileLibrary(projected.profiles, projected.settings, journal = true)
            } else restoreLocked(checked, preview.snapshotLabel, projected)
        } } finally { admission.close() }
    }

    /** Restores a snapshot; false when it couldn't be read. */
    suspend fun restoreSnapshot(id: String): Boolean {
        val preview = previewSnapshot(id) ?: return false
        applyImport(preview)
        return true
    }

    /** A snapshot's old retention setting cannot bring back nights that aged out while the app was closed. */
    private fun retainedSnapshot(id: String): BackupBundle? {
        val snapshot = snapshots.load(id) ?: return null
        return snapshot.copy(history = snapshot.history.filter(retainCurrentHistory(now())))
    }

    /** Capture the exact selected profile, with default settings only, in the existing backup format. */
    internal fun profileShareRequest(profile: Profile): ProfileShareRequest = ProfileShareRequest(
        BackupCodec.encode(BackupBundle(createdAt = now().toString(), profiles = listOf(profile), settings = Settings(), scope = BackupScope.PROFILE)),
        sessionRevision.value, shareInstanceNonce)

    /** A provider result cannot read a new profile or cross a real/demo session boundary. */
    internal suspend fun exportProfileTo(uri: Uri, request: ProfileShareRequest) {
        ExportDestination.check(context, uri)
        val bytes = serially {
            requireRealSession()
            if (request.repositoryNonce != shareInstanceNonce || request.sessionRevision != sessionRevision.value)
                throw IOException(context.getString(R.string.parity_profile_share_changed))
            BackupCodec.verifiedBytes(request.encodedProfile)
        }
        withContext(Dispatchers.IO) {
            ExportDestination.open(context, uri, openOutput).use { it.write(bytes) }
        }
    }

    suspend fun exportTo(uri: Uri, settingsOnly: Boolean = false) {
        ExportDestination.check(context, uri)
        try {
            val bytes = serially {
                val current = bundle()
                val copy = if (settingsOnly) current.copy(history = emptyList(), slotBackups = emptyList(),
                    scope = BackupScope.SETTINGS_AND_PROFILES) else current
                BackupCodec.verifiedBytes(BackupCodec.portable(copy))
            }
            // Document providers can block. Only capturing the real data needs the night writer.
            withContext(Dispatchers.IO) {
                ExportDestination.open(context, uri, openOutput).use { it.write(bytes) }
            }
            if (!settingsOnly) backupResult("export")
        } catch (e: Exception) {
            if (!settingsOnly) backupResult("export", e)
            throw e
        }
    }

    /**
     * Reads a backup file; throws [BackupException] when it isn't one or is over [BackupValidator.MAX_BYTES]. Check it
     * with [restore], which validates it before changing anything.
     */
    suspend fun importFrom(uri: Uri): BackupBundle {
        serially { requireRealSession() }
        return withContext(Dispatchers.IO) {
            openInput(uri)?.use { importFrom(it) } ?: throw IOException(context.getString(R.string.runtime_import_open_failed))
        }
    }

    /** As [importFrom], from a stream. The size is checked before any decoding. */
    fun importFrom(input: InputStream): BackupBundle {
        requireRealSession()
        return BackupCodec.decode(BackupValidator.readWithinLimit(input))
    }

    private suspend fun autoSnapshot(pruneExpired: Boolean = false) = serially {
        if (isDemoSession || startupMigrationBlocked || hasPendingErasure()) return@serially
        // Snapshots of the defaults standing in for an unreadable file would push the good ones out.
        if (_unreadable.value.isNotEmpty()) return@serially
        if (pruneExpired) {
            val at = now()
            val keep = retainCurrentHistory(at)
            try {
                val retained = _history.value.filter(keep)
                if (expiredOnDisk || retained.size != _history.value.size) {
                    writeValue(HISTORY, ListSerializer(NightRecord.serializer()), retained)
                    _history.value = retained
                    expiredOnDisk = false
                }
                snapshots.redactHistory(keep)
            } catch (e: IOException) {
                // Manual erasure surfaces unreadable snapshots and is resumable. A maintenance
                // failure must not prevent access to other backups. Restore also checks the cut-off.
                Log.w(TAG, "Could not finish routine snapshot retention", e)
            }
            val latest = snapshots.list().firstOrNull { !it.manual }?.createdAt
                ?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
            if (latest != null && !latest.isBefore(at.minusDays(1))) return@serially
        }
        try {
            if (trackedSnapshot { snapshots.saveIfChanged(bundle()) }) _snapshotList.value = snapshots.list()
        } catch (e: BackupException) {
            // A legacy library may need repair. Keep the previous usable snapshot and avoid
            // crashing the application from the background snapshot job.
            Log.w(TAG, "Automatic snapshot could not be verified (${e.failure.name})")
        } catch (_: IOException) {
            Log.w(TAG, "Could not save an automatic snapshot")
        }
    }

    // Files

    /** Runs [work] on the writer, one at a time. */
    private suspend fun <T> serially(work: suspend () -> T): T = withContext(writer) { lock.withLock { work() } }

    private suspend fun <T> update(flow: MutableStateFlow<T>, name: String, serializer: KSerializer<T>, change: (T) -> T): Unit = serially {
        if (isDemoSession && name == HISTORY) return@serially
        val value = change(flow.value)
        writeValue(name, serializer, value)
        flow.value = value
        if (name == SETTINGS) _settingsPublication.value += 1
    }

    private fun <T> writeValue(name: String, serializer: KSerializer<T>, value: T) {
        if (isDemoSession) return
        finishJournalBefore(name)
        writeFile(File(dir, name), encode(serializer, value))
    }

    /** One file of a [writeAllOrNone] change: its bytes before and after, and how to show the new value. */
    private class Write(val name: String, val old: ByteArray, val new: ByteArray, val publish: () -> Unit)
    @Serializable private data class JournalWrite(val name: String, val bytes: String, val sha256: String)
    @Serializable private data class RestoreJournal(val writes: List<JournalWrite>)

    /**
     * Writes several files as one change. A journal of the new contents is saved first; from then on the change is
     * committed, as the next start rolls it forward. Call on the writer.
     *
     * - Every file written: the values are published and the journal removed. If it can't be removed it stays
     *   pending ([pendingJournal]), to be removed before these files are next written.
     * - A file fails (an Error too): the files already written are put back and the journal removed, and the failure
     *   is thrown with nothing published. If a file can't be put back, or the journal can't be removed, the change
     *   stays committed instead: the new values are published, as the next start will load them, the journal stays
     *   pending, and [RestoreUnfinished] is thrown (an Error as it is). Nothing written after that is lost to the
     *   roll-forward, as every later write of these files finishes the journal first or is refused.
     */
    private fun writeAllOrNone(writes: List<Write>) {
        require(RestoreJournalFiles.supports(writes.map { it.name })) { "Unsupported restore journal file set." }
        if (isDemoSession) { writes.forEach { it.publish() }; return }
        // A journal still pending is finished first: the new one replaces it.
        finishJournalBefore(*writes.map { it.name }.toTypedArray())
        val entries = writes.associate { it.name to it.new }
        val journal = RestoreJournal(writes.map { JournalWrite(it.name, Base64.getEncoder().encodeToString(it.new), digest(it.new)) })
        writeValue(RESTORE_JOURNAL, RestoreJournal.serializer(), journal)
        writes.forEachIndexed { i, write ->
            try {
                writeFile(File(dir, write.name), write.new)
            } catch (e: Throwable) {
                var putBack = true
                writes.take(i).forEach { done ->
                    runCatching { writeFile(File(dir, done.name), done.old) }.onFailure { e.addSuppressed(it); putBack = false }
                }
                if (putBack && removeJournal()) throw e
                pendingJournal = entries
                writes.forEach { it.publish() }
                throw if (e is Exception) RestoreUnfinished(e, context.getString(R.string.runtime_change_unfinished)) else e
            }
        }
        writes.forEach { it.publish() }
        if (!removeJournal()) {
            Log.w(TAG, "Couldn't remove $RESTORE_JOURNAL; it is finished before these files are next written")
            pendingJournal = entries
        }
    }

    /**
     * Before any of [names] is written: finishes a pending journal that holds one of them, so the next start doesn't
     * roll it forward over the write. Throws [RestoreUnfinished], and then nothing is written, when it can't be done.
     */
    private fun finishJournalBefore(vararg names: String) {
        val entries = pendingJournal ?: return
        if (names.none { it in entries }) return
        try {
            finishJournal()
        } catch (e: Exception) {
            throw RestoreUnfinished(e, context.getString(R.string.runtime_earlier_change_unfinished))
        }
    }

    /** Writes every file of [pendingJournal], then removes the journal. Throws, leaving it pending, when either fails. */
    private fun finishJournal() {
        val entries = pendingJournal ?: return
        entries.forEach { (name, bytes) -> writeFile(File(dir, name), bytes) }
        if (!removeJournal()) throw IOException("Couldn't remove $RESTORE_JOURNAL.")
        pendingJournal = null
        if (journalStuck) {
            journalStuck = false
            _unreadable.value = _unreadable.value - RESTORE_JOURNAL
        }
    }

    /** Removes the journal; true only when none of its files is left behind. */
    private fun removeJournal(): Boolean {
        runCatching { deleteFile(File(dir, RESTORE_JOURNAL)) }.onFailure { Log.w(TAG, "Couldn't remove $RESTORE_JOURNAL", it) }
        return listOf("", ".new", ".bak").none { File(dir, RESTORE_JOURNAL + it).exists() }
    }

    /**
     * Runs before anything is loaded: rolls an interrupted multi-file change forward from its journal, through
     * [writeFile]. A journal that can't be read, names other files or fails its checks changes no file: it is noted
     * to be set aside and reported in [unreadable] instead of stopping start-up ([JournalState.DAMAGED]). When a
     * file can't be written now the journal stays pending ([JournalState.STUCK]): the loads read its contents, it is
     * reported in [unreadable] with a notice, and it is finished before any of its files is next written.
     */
    private fun recoverPendingRestore(): JournalState {
        val file = AtomicFile(File(dir, RESTORE_JOURNAL))
        val entries = try {
            readJournal(file.readFully())
        } catch (_: FileNotFoundException) {
            return JournalState.NONE
        } catch (e: IOException) {
            Log.e(TAG, "Couldn't use $RESTORE_JOURNAL; it will be moved aside (${e.javaClass.simpleName})")
            toSetAside += file.baseFile
            return JournalState.DAMAGED
        }
        // Only a full restore clears the unreadable report.
        if (entries.keys == setOf(PROFILES, SETTINGS, HISTORY, SLOT_BACKUPS)) AtomicFile(File(dir, UNREADABLE)).delete()
        pendingJournal = entries
        return try {
            finishJournal()
            JournalState.NONE
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't finish the interrupted change yet", e)
            JournalState.STUCK
        }
    }

    private enum class JournalState { NONE, DAMAGED, STUCK }

    /** Every entry of a journal, checked before any is used. Throws [IOException] when it can't be trusted. */
    private fun readJournal(bytes: ByteArray): Map<String, ByteArray> {
        val journal = try { decode(RestoreJournal.serializer(), bytes.decodeToString()) }
            catch (e: IllegalArgumentException) { throw IOException("The restore journal is unreadable.", e) }
        val names = journal.writes.map { it.name }
        if (!RestoreJournalFiles.supports(names)) {
            throw IOException("The restore journal does not name the expected files.")
        }
        return journal.writes.associate { entry ->
            val content = try { Base64.getDecoder().decode(entry.bytes) }
                catch (e: IllegalArgumentException) { throw IOException("The restore journal is damaged.", e) }
            if (digest(content) != entry.sha256) throw IOException("The restore journal failed its integrity check.")
            entry.name to content
        }
    }

    private fun digest(bytes: ByteArray): String = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun <T> encode(serializer: KSerializer<T>, value: T) = BackupCodec.json.encodeToString(serializer, value).toByteArray()

    private fun <T> decode(serializer: KSerializer<T>, text: String): T = BackupCodec.json.decodeFromString(serializer, text)

    /**
     * Null when the file doesn't exist yet, or couldn't be read; then it's moved aside and reported in [unreadable]. A
     * file in a pending journal is read from the journal, which is what it will hold.
     */
    private fun <T> load(name: String, decode: (String) -> T): T? {
        pendingJournal?.get(name)?.let { bytes ->
            runCatching { decode(bytes.decodeToString()) }.onSuccess { return it }.onFailure { Log.e(TAG, "Couldn't read $name from the journal (${it.javaClass.simpleName})") }
        }
        val file = AtomicFile(File(dir, name))
        return try {
            decode(file.readFully().decodeToString())
        } catch (_: FileNotFoundException) {
            null
        } catch (e: IOException) {
            setAside(file.baseFile, e)
        } catch (e: IllegalArgumentException) {
            // SerializationException is one: bad JSON, or a value from a newer version such as an unknown enum.
            setAside(file.baseFile, e)
        }
    }

    /** Notes [file] as unreadable; [setAsidePending] moves it aside on the writer. */
    private fun <T> setAside(file: File, cause: Exception): T? {
        Log.w(TAG, "Couldn't read ${file.name}; it will be moved aside (${cause.javaClass.simpleName})")
        toSetAside += file
        _unreadable.value = (_unreadable.value + file.name).distinct()
        if (file.name == SLOT_BACKUPS) originalsIntegrityBlocked = true
        return null
    }

    /** Runs on the writer. A report that can't be saved is shown as unreadable too, rather than lost on a restart. */
    private fun setAsidePending() {
        // Write the independent barrier before moving the corrupt file. If this write fails, a restart will still
        // encounter the corrupt original and refuse slot mutations rather than treating a missing file as new.
        val barrierSaved = if (toSetAside.any { it.name == SLOT_BACKUPS }) {
            runCatching { writeValue(SLOT_BACKUPS_BLOCK, String.serializer(), "blocked") }.onFailure {
                Log.e(TAG, "Couldn't save $SLOT_BACKUPS_BLOCK", it)
            }.isSuccess
        } else true
        val lossRecordAside = toSetAside.any { it.name == SLOT_BACKUPS_LOSS }
        toSetAside.forEach { file ->
            if (file.name == SLOT_BACKUPS && !barrierSaved) return@forEach
            val aside = File(dir, "${file.name}.corrupt-${System.currentTimeMillis()}")
            // If it can't be moved, a copy still keeps the original from being lost on the next write.
            if (!file.renameTo(aside)) runCatching { file.copyTo(aside) }.onFailure { Log.e(TAG, "Couldn't keep ${file.name}", it) }
        }
        toSetAside.clear()
        // A damaged record of the accepted loss is replaced by the time it is now read as.
        if (lossRecordAside) originalsLossAcceptedAt?.let { at ->
            runCatching { writeValue(SLOT_BACKUPS_LOSS, String.serializer(), at) }.onFailure { Log.e(TAG, "Couldn't save $SLOT_BACKUPS_LOSS", it) }
        }
        // A journal still pending is reported only while it is: each start finds it again.
        val names = _unreadable.value
        runCatching { writeValue(UNREADABLE, ListSerializer(String.serializer()), if (journalStuck) names - RESTORE_JOURNAL else names) }.onFailure {
            Log.e(TAG, "Couldn't save $UNREADABLE", it)
            _unreadable.value = (names + UNREADABLE).distinct()
        }
    }

    /** Whether [backup] was saved by this app after the loss of unreadable originals was accepted. */
    private fun savedAfterLoss(backup: SlotBackup): Boolean {
        val lossAt = originalsLossAcceptedAt ?: return false
        return backup.uncertain && !backup.imported &&
            runCatching { !ZonedDateTime.parse(backup.savedAt).isBefore(ZonedDateTime.parse(lossAt)) }.getOrDefault(true)
    }

    /** True when [deviceId] takes over an original saved with [recordedFor] before devices were recorded. */
    private fun adopts(deviceId: String, recordedFor: String) = recordedFor == Migrations.UNKNOWN_DEVICE && DeviceId.address(deviceId) != null

    /** Two backups of the same slot of the same BedJet, counting a migrated one as the real BedJet's. */
    private fun SlotBackup.covers(other: SlotBackup) =
        slot == other.slot && (DeviceId.same(deviceId, other.deviceId) ||
            adopts(deviceId, other.deviceId) || (!imported && adopts(other.deviceId, deviceId)))

    /** Re-tags, durably, the migrated originals of slots [deviceId] has none for. Call on the writer. */
    private fun adoptMigrated(deviceId: String) {
        if (originalsIntegrityBlocked) return
        val list = _slotBackups.value
        val adopted = list.map { backup ->
            if (!backup.imported && adopts(deviceId, backup.deviceId) && list.none { it.deviceId == deviceId && it.slot == backup.slot }) backup.copy(deviceId = deviceId) else backup
        }
        if (adopted == list) return
        writeValue(SLOT_BACKUPS, ListSerializer(SlotBackup.serializer()), adopted)
        _slotBackups.value = adopted
    }

    private fun readUnreadableMarker(): List<String> =
        runCatching { decode(ListSerializer(String.serializer()), AtomicFile(File(dir, UNREADABLE)).readFully().decodeToString()) }.getOrDefault(emptyList())

    private fun clearUnreadable() {
        AtomicFile(File(dir, UNREADABLE)).delete()
        // A restore that still isn't finished stays reported: dismissing the notice doesn't finish it.
        _unreadable.value = if (journalStuck) listOf(RESTORE_JOURNAL) else emptyList()
    }

    companion object {
        private const val TAG = "Repository"
        private const val PROFILES = RestoreJournalFiles.PROFILES
        private const val SETTINGS = RestoreJournalFiles.SETTINGS
        private const val HISTORY = RestoreJournalFiles.HISTORY
        private const val HISTORY_ERASURE = "history-erasure-pending.json"
        private const val SLOT_BACKUPS = RestoreJournalFiles.SLOT_BACKUPS
        private const val SLOT_BACKUPS_BLOCK = "slot-backups-integrity.json"
        /**
         * When the loss of unreadable originals was accepted. It travels with [SLOT_BACKUPS] and [SLOT_BACKUPS_BLOCK]
         * in cloud backup and device transfer (res/xml/backup_rules.xml, data_extraction_rules.xml).
         */
        private const val SLOT_BACKUPS_LOSS = "slot-backups-loss-accepted.json"
        const val RESTORE_JOURNAL = "restore-pending.json"
        private const val RUNTIME = RestoreJournalFiles.RUNTIME
        private const val AUTOMATION = "automation.json"
        private const val ACTIVE_NIGHT = RestoreJournalFiles.ACTIVE_NIGHT
        private const val NOTICES = "notices.json"
        /** Lists the files in [unreadable], so the report survives a restart. */
        private const val UNREADABLE = "unreadable.json"

        /** One write at a time, on an IO thread. */
        @OptIn(ExperimentalCoroutinesApi::class)
        fun defaultWriter(): CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

        /**
         * AtomicFile syncs before replacing the old file, so a power cut leaves either the old or the new one. The
         * directory is synced after the rename ([syncDirectory]), so the replacement itself is durable too (IR-29).
         */
        fun writeDurably(file: File, bytes: ByteArray, syncDirectory: (File) -> Unit = ::syncDirectory) {
            val atomic = AtomicFile(file)
            val out = atomic.startWrite()
            try {
                out.write(bytes)
                atomic.finishWrite(out)
                // AndroidX AtomicFile logs a failed rename without throwing. On Windows test hosts,
                // File.renameTo cannot replace an existing destination, leaving the old bytes visible.
                // A failed replacement must never be reported as a durable write.
                val pending = File(file.path + ".new")
                if (pending.exists()) finishAtomicReplacement {
                    Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                }
            } catch (e: IOException) {
                atomic.failWrite(out)
                throw e
            }
            file.absoluteFile.parentFile?.let(syncDirectory)
        }

        /** Windows can briefly deny replacement while another handle is closing. Keep the staged bytes until the move succeeds. */
        internal fun finishAtomicReplacement(onWindows: Boolean = File.separatorChar == '\\', move: () -> Unit) {
            var backoffMs = 10L
            while (true) {
                try {
                    move()
                    return
                } catch (denied: AccessDeniedException) {
                    // Five waits total 310 ms. Android and permanent errors retain the ordinary failure path.
                    if (!onWindows || backoffMs > 160) throw denied
                    try { Thread.sleep(backoffMs) } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        denied.addSuppressed(interrupted)
                        throw denied
                    }
                    backoffMs *= 2
                }
            }
        }

        /**
         * Syncs [dir] so a rename in it survives a power cut, as far as the platform allows: fsync on the directory,
         * else forcing it as a channel, else nothing. Best effort; it never fails a write that is already on disk.
         */
        fun syncDirectory(dir: File) {
            try {
                val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
                try { Os.fsync(fd) } finally { Os.close(fd) }
            } catch (e: Exception) {
                forceDirectory(dir)
            } catch (e: LinkageError) {
                forceDirectory(dir)
            }
        }

        private fun forceDirectory(dir: File) {
            try { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
            catch (e: Exception) { Log.w(TAG, "Couldn't sync ${dir.name}", e) }
        }
    }
}

/**
 * A change of several files (a restore, or an accepted morning suggestion) is committed, but not every file could be
 * written yet. It is shown as made, and finished before any of those files is next written, or at the next start;
 * a later change that can't wait for that is refused with this.
 */
class RestoreUnfinished(
    cause: Throwable,
    // The repository passes runtime_change_unfinished from resources; this English default is for callers without a Context.
    message: String = "The change is kept, but not every file could be written yet. Nocturne finishes it before your next change, or when it next starts.",
) : IOException(message, cause)

/** The saved slot originals are unreadable and this slot has none, so it must not be written (IR-03). */
class SlotBackupsUnreadable : IOException("Saved slot originals are unreadable. Restore a backup of this BedJet's slot before writing it.")
