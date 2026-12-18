package io.github.willzy12h.nocturne.core.store

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.security.MessageDigest
import java.util.Base64

/**
 * A portable fallback for long, detailed histories. The one document still fits under 5 MiB.
 * Independently bounded, uncompressed parts avoid raising the legacy reader’s allocation limits.
 * The checksums detect truncation and mixing of parts. They do not authenticate the sender.
 */
internal object HistoryArchive {
    const val SCHEMA = 6
    private const val LIBRARY_SCHEMA = 5
    private const val VERSION = 1
    private const val ROWS = 90
    private const val FRAGMENT = 1536
    private val compact = Json(BackupCodec.json) { prettyPrint = false }

    @Serializable
    private data class Manifest(val schema: Int, val archiveVersion: Int, val records: Int,
        val library: Part, val history: List<Part>, val checksum: String)

    @Serializable private data class Segment(val first: Int, val records: List<NightRecord>)

    @Serializable private data class Part(val hash: String, val data: List<String>) {
        fun read(): JsonObject {
            require(data.isNotEmpty() && data.all { it.length in 1..FRAGMENT })
            val bytes = Base64.getDecoder().decode(data.joinToString(""))
            require(digest(bytes) == hash)
            return BackupCodec.parseDocument(BackupValidator.readWithinLimit(bytes.inputStream()))
        }
    }

    private fun digest(bytes: ByteArray) = Base64.getEncoder().encodeToString(
        MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun part(text: String): Part {
        val bytes = text.toByteArray()
        return Part(digest(bytes), Base64.getEncoder().encodeToString(bytes).chunked(FRAGMENT))
    }

    private fun checksum(count: Int, library: Part, history: List<Part>): String =
        digest((listOf(VERSION.toString(), count.toString(), library.hash) + history.map { it.hash })
            .joinToString("\n").toByteArray())

    fun pack(bundle: BackupBundle): String {
        BackupValidator.requireValid(bundle)
        val library = part(compact.encodeToString(BackupBundle.serializer(), bundle.copy(history = emptyList())))
        val segments = mutableListOf<Part>()
        fun append(first: Int, records: List<NightRecord>) {
            val text = compact.encodeToString(Segment.serializer(), Segment(first, records))
            try {
                BackupCodec.checkStructure(text)
            } catch (e: BackupException) {
                if (records.size < 2 || e.message != "BACKUP_COLLECTION_LIMIT") throw e
                val mid = records.size / 2
                append(first, records.take(mid))
                append(first + mid, records.drop(mid))
                return
            }
            segments += part(text)
        }
        bundle.history.chunked(ROWS).forEachIndexed { index, rows -> append(index * ROWS, rows) }
        val count = bundle.history.size
        val result = compact.encodeToString(Manifest.serializer(), Manifest(SCHEMA, VERSION, count,
            library, segments, checksum(count, library, segments)))
        if (result.length > BackupValidator.MAX_BYTES) throw BackupException("BACKUP_TOO_LARGE",
            failure = BackupFailure.TOO_LARGE)
        return result
    }

    /** No recursion through the manifest. The library must be a conventional version-five bundle. */
    fun unpack(obj: JsonObject): BackupBundle {
        val manifest = BackupCodec.strictObject(Manifest.serializer(), obj)
        require(manifest.schema == SCHEMA && manifest.archiveVersion == VERSION)
        require(manifest.records in 1..BackupValidator.MAX_HISTORY && manifest.history.size in 1..manifest.records)
        require(manifest.checksum == checksum(manifest.records, manifest.library, manifest.history))
        val header = manifest.library.read()
        require((header["schema"] as? JsonPrimitive)?.intOrNull == LIBRARY_SCHEMA)
        val base = BackupCodec.decode(header)
        require(base.history.isEmpty())
        val history = ArrayList<NightRecord>(manifest.records)
        for (part in manifest.history) {
            val segment = BackupCodec.strictObject(Segment.serializer(), part.read())
            require(segment.first == history.size && segment.records.size in 1..ROWS)
            require(history.size + segment.records.size <= manifest.records)
            history.addAll(segment.records)
        }
        require(history.size == manifest.records)
        return base.copy(history = history).also(BackupValidator::requireValid)
    }
}
