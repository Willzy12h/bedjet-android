package io.github.willzy12h.nocturne

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import org.robolectric.RuntimeEnvironment

/** The document and temporary write grant a successful CreateDocument picker would return. */
internal fun writableTestDocument(id: String): Uri {
    val context = RuntimeEnvironment.getApplication()
    val uri = DocumentsContract.buildDocumentUri("test.documents", id)
    context.grantUriPermission(context.packageName, uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    return uri
}
