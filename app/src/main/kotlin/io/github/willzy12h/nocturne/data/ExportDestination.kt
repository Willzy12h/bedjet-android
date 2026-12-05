package io.github.willzy12h.nocturne.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import io.github.willzy12h.nocturne.R
import java.io.IOException
import java.io.OutputStream

/** A save location returned by a picker that Nocturne must not write to with its own permissions. */
class UnsafeExportDestination(message: String) : IOException(message)

/**
 * A picker may return an arbitrary URI. Only open an external SAF document with an explicit write grant
 * for this process. An opaque document ID can contain slashes; it is never treated as a filesystem path.
 */
object ExportDestination {
    fun check(context: Context, uri: Uri) {
        // A cross-profile URI can carry an Android user ID before the authority. Keep the original URI for
        // the grant check and the write, but compare the provider's actual authority for local ownership.
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        val own = context.packageName
        val path = uri.pathSegments
        val document = (path.size == 2 && path[0] == "document") ||
            (path.size == 4 && path[0] == "tree" && path[2] == "document")
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || authority.isEmpty() || !document ||
            authority == own || authority.startsWith("$own.")) {
            throw UnsafeExportDestination(context.getString(R.string.export_destination_unsafe))
        }
        // Do not enumerate installed DocumentsProviders: package visibility and cross-profile providers
        // make that an unreliable allow-list. Android grants the selected URI independently of visibility.
        val safe = try {
            context.packageManager.resolveContentProvider(authority, 0)?.packageName != own &&
                context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        } catch (_: SecurityException) {
            false
        }
        if (!safe) throw UnsafeExportDestination(context.getString(R.string.export_destination_unsafe))
    }

    /** Checks [uri], then opens it for a fresh write ("wt"). Throws rather than returning null, so nothing claims it saved. */
    fun open(context: Context, uri: Uri, open: (Uri) -> OutputStream? = { context.contentResolver.openOutputStream(it, "wt") }): OutputStream {
        check(context, uri)
        return open(uri) ?: throw IOException(context.getString(R.string.runtime_export_open_failed))
    }
}
