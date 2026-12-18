package io.github.willzy12h.nocturne.core.store

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.FileOutputStream
import java.io.Reader
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.ZonedDateTime
import kotlin.io.path.bufferedReader
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

data class SnapshotInfo(val id: String, val createdAt: String, val label: String?, val manual: Boolean)

/** Point-in-time copies of everything, to restore from. Manual ones are kept; the last [KEEP_AUTOMATIC] automatic ones too. */
class SnapshotStore(private val dir: Path, private val now: () -> ZonedDateTime) {

    init {
        if (dir.exists()) {
            // A completed snapshot never has this suffix. Leave every other file alone.
            dir.listDirectoryEntries("snap-*.json.tmp").forEach { path ->
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    try { path.deleteIfExists() } catch (_: IOException) { /* A good snapshot remains usable. */ }
                }
            }
        }
    }

    /** Written header first, so [list] can stop reading before the bundle. */
    @Serializable
    private data class SnapshotFile(val createdAt: String, val label: String? = null, val manual: Boolean, val bundle: BackupBundle) {
        fun bytes(): ByteArray {
            val plain = BackupCodec.json.encodeToString(serializer(), this)
            if (!BackupCodec.needsArchive(plain, bundle)) return plain.toByteArray()
            val body = HistoryArchive.pack(bundle)
            return """{"createdAt":${JsonPrimitive(createdAt)},"label":${JsonPrimitive(label)},"manual":$manual,"bundle":$body}"""
                .toByteArray()
        }
    }

    private data class Header(val createdAt: String, val label: String?, val manual: Boolean)

    /** Syncs contents before atomic publication, then syncs the directory where supported. Power-loss guarantees vary by filesystem. */
    fun save(bundle: BackupBundle, label: String?, manual: Boolean): SnapshotInfo {
        if (bundle.scope != BackupScope.FULL) throw BackupException("SNAPSHOT_REQUIRES_FULL_COPY")
        Files.createDirectories(dir)
        val time = now()
        var id = "snap-${time.toInstant().toEpochMilli()}-${if (manual) "m" else "a"}"
        while (dir.resolve("$id.json").exists()) id += "x"
        val file = SnapshotFile(time.toString(), label, manual, bundle)
        publish(dir.resolve("$id.json"), file)
        prune()
        return SnapshotInfo(id, file.createdAt, label, manual)
    }

    private fun publish(path: Path, file: SnapshotFile) {
        val temp = path.resolveSibling("${path.name}.tmp")
        try {
            FileOutputStream(temp.toFile()).use { out ->
                out.write(file.bytes())
                out.fd.sync()
            }
            // Import limits apply to the entire snapshot file, including the header.
            check(temp.bufferedReader().use { HeaderReader(it).read() } == Header(file.createdAt, file.label, file.manual))
            BackupValidator.requireValid(readBundle(temp))
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.deleteIfExists()
        }
        syncDirectoryIfSupported()
    }

    /** Saves an automatic snapshot unless nothing changed since the last one. Returns whether it saved. */
    fun saveIfChanged(bundle: BackupBundle): Boolean {
        val latest = list().firstOrNull { !it.manual }?.let { load(it.id) }
        if (latest != null && latest.copy(createdAt = "") == bundle.copy(createdAt = "")) return false
        save(bundle, label = null, manual = false)
        return true
    }

    /** Newest first. Reads only each file's header, not the bundle after it. */
    fun list(includeUnreadable: Boolean = false): List<SnapshotInfo> {
        if (!dir.exists()) return emptyList()
        return dir.listDirectoryEntries("snap-*.json")
            .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
            .mapNotNull { path ->
                val id = path.name.removeSuffix(".json")
                val info = runCatching { path.bufferedReader().use { HeaderReader(it).read() } }
                    .getOrNull()?.let { SnapshotInfo(id, it.createdAt, it.label, it.manual) }
                info ?: if (includeUnreadable && validId(id)) {
                    val millis = id.substringAfter("snap-").substringBefore('-').toLongOrNull()
                    millis?.let { SnapshotInfo(id, java.time.Instant.ofEpochMilli(it).atZone(now().zone).toString(), null,
                        id.substringAfterLast('-').startsWith("m")) }
                } else null
            }
            .sortedWith(compareByDescending<SnapshotInfo> {
                it.id.substringAfter("snap-").substringBefore("-").toLongOrNull() ?: 0
            }.thenByDescending { it.manual }.thenByDescending { it.id.length })
    }

    /** Rewrite each app-managed copy in place, retaining its label, time, manual flag and non-history data. */
    fun redactHistory(keep: (NightRecord) -> Boolean) {
        if (!dir.exists()) return
        for (path in dir.listDirectoryEntries("snap-*.json")) {
            val id = path.name.removeSuffix(".json")
            if (!validId(id)) continue
            try {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Invalid snapshot file")
                val header = path.bufferedReader().use { HeaderReader(it).read() } ?: throw IOException("Unreadable header")
                val bundle = readBundle(path)
                val remaining = bundle.history.filter(keep)
                if (remaining.size != bundle.history.size) {
                    publish(path, SnapshotFile(header.createdAt, header.label, header.manual, bundle.copy(history = remaining)))
                }
            } catch (e: Exception) {
                throw IOException("History erasure is unfinished in snapshot $id. Retry, or remove that snapshot in Backups.", e)
            }
        }
    }

    /** Null when missing, unreadable, or written by a newer version than this one. Older ones are migrated. */
    fun load(id: String): BackupBundle? = runCatching {
        if (!validId(id)) return@runCatching null
        val path = dir.resolve("$id.json")
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching null
        readBundle(path)
    }.getOrNull()

    private fun readBundle(path: Path): BackupBundle {
        val file = Files.newInputStream(path).use { BackupCodec.parseDocument(BackupValidator.readWithinLimit(it)) }
        return BackupCodec.decode(file.getValue("bundle").jsonObject)
    }

    /** Listing is intentionally fast and reads only headers. A verification claim needs the whole file. */
    fun latestVerified(entries: List<SnapshotInfo>): SnapshotInfo? = entries.firstOrNull { info ->
        load(info.id)?.let { it.scope == BackupScope.FULL && BackupValidator.validate(it).isEmpty() } == true
    }

    fun delete(id: String) {
        require(validId(id)) { "SNAPSHOT_ID_INVALID" }
        dir.resolve("$id.json").deleteIfExists()
    }

    private fun validId(id: String): Boolean = id.length <= 128 && Regex("snap-[0-9]+-[am]x*").matches(id)

    private fun prune() {
        list().filter { !it.manual }.drop(KEEP_AUTOMATIC).forEach { delete(it.id) }
    }

    private fun syncDirectoryIfSupported() {
        // Android/filesystems differ on whether a directory can be opened as a channel.
        try { FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) } }
        catch (_: IOException) { }
        catch (_: UnsupportedOperationException) { }
        catch (_: SecurityException) { }
    }

    /**
     * Reads `createdAt`, `label` and `manual` from the start of a snapshot file and stops at `bundle`, which can be
     * large. Null when the file doesn't start that way.
     */
    private class HeaderReader(private val reader: Reader) {
        private var consumed = 0
        private fun nextCharacter(): Int {
            check(++consumed <= 8_192) { "SNAPSHOT_HEADER_LIMIT" }
            return reader.read()
        }

        fun read(): Header? {
            if (nextToken() != '{'.code) return null
            var createdAt: String? = null
            var label: String? = null
            var manual: Boolean? = null
            var c = nextToken()
            while (c != '}'.code) {
                if (c == ','.code) c = nextToken()
                if (c != '"'.code) return null
                val key = string()
                if (nextToken() != ':'.code) return null
                if (key == "bundle") break
                c = nextToken()
                when (key) {
                    "createdAt" -> createdAt = if (c == '"'.code) string() else return null
                    "label" -> label = when (c) {
                        '"'.code -> string()
                        'n'.code -> if (literal("ull")) null else return null
                        else -> return null
                    }
                    "manual" -> manual = when (c) {
                        't'.code -> if (literal("rue")) true else return null
                        'f'.code -> if (literal("alse")) false else return null
                        else -> return null
                    }
                    else -> return null
                }
                c = nextToken()
            }
            return Header(createdAt ?: return null, label, manual ?: return null)
        }

        private fun nextToken(): Int {
            var c: Int
            do c = nextCharacter() while (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code)
            return c
        }

        private fun literal(rest: String) = rest.all { nextCharacter() == it.code }

        /** The rest of a string whose opening quote has been read. */
        private fun string(): String = buildString {
            while (true) {
                check(length <= 2_048) { "SNAPSHOT_HEADER_STRING_LIMIT" }
                when (val c = nextCharacter()) {
                    -1 -> error("Unterminated string")
                    '"'.code -> return@buildString
                    '\\'.code -> when (val e = nextCharacter()) {
                        'n'.code -> append('\n')
                        't'.code -> append('\t')
                        'r'.code -> append('\r')
                        'b'.code -> append('\b')
                        'f'.code -> append('\u000C')
                        'u'.code -> append(CharArray(4) { nextCharacter().toChar() }.concatToString().toInt(16).toChar())
                        -1 -> error("Unterminated string")
                        else -> append(e.toChar())
                    }
                    else -> append(c.toChar())
                }
            }
        }
    }

    companion object {
        const val KEEP_AUTOMATIC = 20
    }
}
