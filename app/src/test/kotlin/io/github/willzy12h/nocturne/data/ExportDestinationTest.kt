package io.github.willzy12h.nocturne.data

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayOutputStream
import java.io.File

/** SEC-01: a picker's answer is checked before anything is opened or truncated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExportDestinationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun rejected(uri: Uri, using: Context = context) {
        var opened = false
        val error = runCatching { ExportDestination.open(using, uri) { opened = true; ByteArrayOutputStream() } }.exceptionOrNull()
        assertTrue("$uri must be refused, got $error", error is UnsafeExportDestination)
        assertFalse("$uri must not be opened", opened)
    }

    @Test fun aFileUriIntoPrivateStorageIsRefusedBeforeOpening() {
        val private = File(context.filesDir, "settings.json").apply { writeText("keep me") }
        rejected(Uri.fromFile(private))
        assertEquals("keep me", private.readText())
    }

    @Test fun nocturnesOwnProvidersAreRefused() {
        rejected(Uri.parse("content://${context.packageName}.androidx-startup/x"))
        rejected(Uri.parse("content://${context.packageName}/files/settings.json"))
    }

    @Test fun otherSchemesAndMissingAuthoritiesAreRefused() {
        rejected(Uri.parse("android.resource://${context.packageName}/raw/x"))
        rejected(Uri.parse("content:///settings.json"))
        rejected(Uri.parse("/data/data/${context.packageName}/files/settings.json"))
    }

    // Robolectric's ActivityManager binder is a null proxy. Model only the OS grant decision;
    // the URI, package lookup, ContentResolver and selected DocumentsProvider remain Android APIs.
    private fun withGrant(grantedUri: Uri, modes: Int): Context = object : ContextWrapper(context) {
        override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int): Int {
            assertEquals(grantedUri, uri)
            assertEquals(Process.myPid(), pid)
            assertEquals(Process.myUid(), uid)
            assertEquals(Intent.FLAG_GRANT_WRITE_URI_PERMISSION, modeFlags)
            return if (modeFlags and modes == modeFlags) PackageManager.PERMISSION_GRANTED
                else PackageManager.PERMISSION_DENIED
        }
    }

    @Test fun anExternalFileRequiresAnExplicitWriteGrant() {
        val doc = DocumentsContract.buildDocumentUri("cloud.example", "export")
        rejected(doc, withGrant(doc, Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    @Test fun collectionAndChildrenUrisAreNeverOpened() {
        rejected(Uri.parse("content://cloud.example/collection"))
        rejected(DocumentsContract.buildTreeDocumentUri("cloud.example", "folder"))
        rejected(DocumentsContract.buildChildDocumentsUri("cloud.example", "folder"))
    }

    @Test fun aUserQualifiedLocalAuthorityIsStillLocal() {
        rejected(DocumentsContract.buildDocumentUri("10@${context.packageName}.files", "report"))
    }

    @Test fun aGrantedDocumentInATreeRetainsItsOpaqueIdAndAndroidUser() {
        val tree = DocumentsContract.buildTreeDocumentUri("10@cloud.example", "folder/10")
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, "private:01/final")
        ExportDestination.open(withGrant(doc, Intent.FLAG_GRANT_WRITE_URI_PERMISSION), doc) {
            assertEquals(doc, it)
            ByteArrayOutputStream()
        }.close()
    }

    @Test fun anExternalDocumentsProviderReceivesTheSelectedDocumentThroughContentResolver() {
        val authority = "documents.example"
        val documentId = "opaque:reports/42"
        val destination = DocumentsContract.buildDocumentUri(authority, documentId)
        val output = File(context.cacheDir, "provider-output").apply { writeText("previous contents") }
        val provider = object : DocumentsProvider() {
            override fun onCreate() = true
            override fun queryRoots(projection: Array<out String>?): Cursor = error("Unexpected query")
            override fun queryDocument(id: String, projection: Array<out String>?): Cursor = error("Unexpected query")
            override fun queryChildDocuments(id: String, projection: Array<out String>?, sortOrder: String?): Cursor = error("Unexpected query")
            override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
                assertEquals(documentId, id)
                assertEquals("wt", mode)
                return ParcelFileDescriptor.open(output, ParcelFileDescriptor.parseMode(mode))
            }
        }
        provider.attachInfo(context, ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = Manifest.permission.MANAGE_DOCUMENTS
            writePermission = Manifest.permission.MANAGE_DOCUMENTS
        })
        ShadowContentResolver.registerProviderInternal(authority, provider)
        ExportDestination.open(withGrant(destination, Intent.FLAG_GRANT_WRITE_URI_PERMISSION), destination).use { it.write("new".toByteArray()) }
        assertEquals("new", output.readText())
    }

    @Test fun aNormalDocumentProviderStillSaves() {
        val out = ByteArrayOutputStream()
        val uri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2Fnocturne.json")
        ExportDestination.open(withGrant(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION), uri) { out }.use { it.write("ok".toByteArray()) }
        assertEquals("ok", out.toString())
    }
}
