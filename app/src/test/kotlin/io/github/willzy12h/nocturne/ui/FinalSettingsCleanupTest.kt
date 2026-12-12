package io.github.willzy12h.nocturne.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.notify.Notifications
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
class FinalSettingsCleanupTest {
    private val ui = LargeTextActivityFixture(FixtureLook.SIMPLE_MIDNIGHT)
    @get:Rule val rules = ui.rules

    private fun settings() = ui.tab("Settings")

    @Test fun longSettingsRowsAndVisibleTabLabelsFitAtTwoHundredPercent() {
        settings()
        listOf("Wake & reminders", "Profiles and backups", "Night history").forEach { label ->
            ui.checkLayout(ui.compose.onNodeWithText(label, useUnmergedTree = true), label)
        }
        val summary = ui.s(R.string.parity_settings_no_notices)
        for (text in listOf(ui.s(R.string.settings_nav_notifications), summary)) {
            val node = ui.compose.onNodeWithText(text, useUnmergedTree = true)
            ui.checkLayout(node, text)
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            Regex("\\S+").findAll(text).forEach { word ->
                assertEquals("Keep '${word.value}' together", layout.getLineForOffset(word.range.first),
                    layout.getLineForOffset(word.range.last))
            }
        }
        listOf("Tonight", "Remote", "Profiles", "Settings").forEach { label ->
            ui.compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("main-navigation")))
                .assertIsDisplayed().assertHasClickAction()
        }
    }

    @Test fun theAlertsChannelDescribesOnlyTheRemainingNotificationFeatures() {
        val context = ui.compose.activity
        Notifications.createChannels(context)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel("alerts")
        assertNotNull(channel)
        assertEquals("Changes and problems", channel.name.toString())
        assertEquals("When your wake-up moves with your alarm or something didn't work.", channel.description)
    }

    @Test fun updatesOpenTheFixedGitHubReleasesPageInTheBrowser() {
        settings()
        ui.compose.openSettingsPage("about")
        ui.control("Check for a newer build").performClick()
        val latest = shadowOf(ui.compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, latest.action)
        // Betas are pre-releases, which GitHub's releases/latest leaves out, so the check opens the full list.
        assertEquals("https://github.com/Willzy12h/bedjet-android/releases", latest.dataString)
    }

    @Test fun aboutKeepsAttributionVersionAndProjectHelpReadableAtTwoHundredPercent() {
        settings()
        ui.compose.openSettingsPage("about")
        listOf("Nocturne controls BedJet 3 nights over Bluetooth.", "Not affiliated with BedJet LLC",
            "BedJet protocol work by the Lull project (github.com/rkanjani/lull, MIT)").forEach {
            ui.checkLayout(ui.compose.onNodeWithText(it), it)
        }
        ui.checkLayout(ui.compose.onNodeWithText(ui.model.version, substring = true), "Installed version")
        ui.control("Nocturne on GitHub").performClick()
        val intent = shadowOf(ui.compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://github.com/Willzy12h/bedjet-android", intent.dataString)
    }

    @Test fun obsoleteUpdaterAndIphoneHandoverControlsAreAbsent() {
        settings()
        listOf("Lull phone hand-over", "Check weekly", "GitHub token", "Repository").forEach {
            ui.compose.onNodeWithText(it).assertDoesNotExist()
        }
        // Concrete old descriptions guard against label-only removal.
        ui.compose.onNodeWithText("Only when the app is opened. This is the app's only internet use.").assertDoesNotExist()
        ui.compose.onNodeWithText("Uses the BedJet name to request a short hand-over. No shared night state is exchanged. Android may not see background iPhone advertisements. Foreground two-phone acceptance is pending.").assertDoesNotExist()
    }

    @Test fun theAppHasNoNetworkOrBleAdvertisingPermission() {
        @Suppress("DEPRECATION")
        val permissions = ui.compose.activity.packageManager.getPackageInfo(
            ui.compose.activity.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        assertFalse("The external browser owns network access", Manifest.permission.INTERNET in permissions)
        assertFalse("Removed iPhone handover must not retain advertising access", Manifest.permission.BLUETOOTH_ADVERTISE in permissions)
    }

    @Test fun backupsNoLongerContainUpdaterOrLullSettings() {
        val text = BackupCodec.encode(ui.graph.repository.bundle())
        listOf("updateRepo", "autoUpdateCheck", "lullHandover").forEach {
            assertFalse("Removed setting $it must not be exported", text.contains("\"$it\""))
        }
    }
}
