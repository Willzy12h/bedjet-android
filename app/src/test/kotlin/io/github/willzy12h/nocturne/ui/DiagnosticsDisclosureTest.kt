package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.writableTestDocument
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.core.store.*
import io.github.willzy12h.nocturne.data.CrashLog
import io.github.willzy12h.nocturne.R
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The visible consent copy must name personal alarm data that the diagnostics file actually contains. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
class DiagnosticsDisclosureTest {
    private val ui = LargeTextActivityFixture(FixtureLook.SIMPLE_MIDNIGHT) { fixture, _ ->
        val graph = fixture.graph
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
        val operation = PendingIntent.getBroadcast(graph.context, 1_247,
            Intent("test.diagnostics.exposed.phone.alarm"), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(operation).setCreatorPackage(ALARM_SOURCE)
        graph.context.getSystemService(AlarmManager::class.java).setAlarmClock(
            AlarmManager.AlarmClockInfo(ALARM_AT.toEpochMilli(), operation), operation)
    }
    @get:Rule val rules = ui.rules

    @Test fun settingsDiscloseExportedAlarmTimeAndSourceAt320DpAnd200Percent() {
        // A next phone alarm is exported even when there is no tracked night to describe it.
        assertNull(ui.graph.repository.activeNight.value)
        val output = ByteArrayOutputStream()
        ui.compose.runOnIdle { runBlocking {
            ui.graph.actions.exportDiagnostics(writableTestDocument("diagnostics-disclosure")) { output }
        } }
        val saved = Json.parseToJsonElement(output.toString(Charsets.UTF_8)).jsonObject
        assertEquals(JsonNull, saved.getValue("activeNight"))
        // No crash yet, so the field is there and empty; the explanation names it either way.
        assertEquals(JsonNull, saved.getValue("lastCrash"))
        val alarm = saved.getValue("alarm").jsonObject
        assertTrue("Precise alarm times are opt-in", "alarmAt" !in alarm)
        val detailed = Json.parseToJsonElement(ui.graph.actions.diagnostics(includeAlarmTimes = true)).jsonObject
        assertEquals(ALARM_AT, ZonedDateTime.parse(detailed.getValue("alarm").jsonObject.getValue("alarmAt").jsonPrimitive.content).toInstant())
        assertTrue(saved.getValue("settings").jsonObject.keys.none { it in setOf("targetDevice", "rememberedBedJets", "manualControls") })
        assertEquals(ALARM_SOURCE, alarm.getValue("creatorPackage").jsonPrimitive.content)

        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("about")
        val explanation = ui.s(R.string.settings_diagnostics_help)
        // This checks the actual visible node, every rendered character, and clipping at 320 dp / 200% text.
        ui.checkLayout(ui.compose.onNodeWithText(explanation), "Diagnostics export data disclosure")
        assertTrue("The export explanation must disclose the next phone alarm: $explanation",
            explanation.contains("next phone alarm", ignoreCase = true))
        assertTrue("The export explanation must disclose its time: $explanation",
            explanation.contains("alarm time", ignoreCase = true))
        assertTrue("The export explanation must disclose the source app: $explanation",
            explanation.contains("source app", ignoreCase = true))
        assertTrue("The export contains a package name, so that identifier must be disclosed: $explanation",
            explanation.contains("package", ignoreCase = true))
        assertTrue("The export can include the last crash, so that must be disclosed: $explanation",
            explanation.contains("crash", ignoreCase = true))
    }


    @Test fun bluetoothTraceIsOptInHasASeparateReviewAndCancellationAndDeleteAreSafe() {
        val graph = ui.graph
        val c = ui.compose
        val trace = graph.bluetoothTrace
        assertEquals(io.github.willzy12h.nocturne.diagnostics.BluetoothTrace.State.OFF, trace.state())
        ui.tab(ui.s(R.string.tab_settings))
        c.openSettingsPage("about")
        fun tap(tag: String, scroll: Boolean = true) {
            ui.checkControl(c.onNodeWithTag(tag), tag, scroll).performTouchInput { click() }
        }
        tap("ble-activity")
        ui.checkLayout(c.onNodeWithText(ui.s(R.string.ble_activity_privacy)), "Bluetooth privacy")
        ui.capture("bluetooth-consent")
        tap("ble-start")
        tap("ble-close", false)
        assertTrue(trace.recording)
        trace.event(io.github.willzy12h.nocturne.diagnostics.RadioEvent.GRACE_MS, value = 876543L)
        assertTrue(!graph.actions.diagnostics().contains("876543"))
        tap("ble-activity")
        tap("ble-stop")
        tap("ble-review")
        c.onNodeWithTag("ble-report").assertIsDisplayed()
        ui.capture("bluetooth-review")
        val uri = writableTestDocument("cancelled-bluetooth.txt")
        val output = ByteArrayOutputStream()
        shadowOf(graph.context.contentResolver).registerOutputStream(uri, output)
        tap("ble-save", false)
        val request = requireNotNull(shadowOf(c.activity).nextStartedActivityForResult)
        assertEquals("text/plain", request.intent.type)
        c.runOnUiThread {
            assertTrue(c.activity.activityResultRegistry.dispatchResult(request.requestCode,
                android.app.Activity.RESULT_CANCELED, Intent().setData(uri)))
        }
        ui.waitUntil { c.onAllNodesWithTag("ble-review").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, output.size())
        tap("ble-review")
        tap("ble-save", false)
        val save = requireNotNull(shadowOf(c.activity).nextStartedActivityForResult)
        c.runOnUiThread {
            assertTrue(c.activity.activityResultRegistry.dispatchResult(save.requestCode,
                android.app.Activity.RESULT_OK, Intent().setData(uri)))
        }
        ui.waitUntil { output.size() > 0 }
        val body = output.toString(Charsets.UTF_8)
        assertTrue(body.contains("GRACE_MS value=876543"))
        assertTrue(body.contains("relative times"))
        assertTrue(!body.contains(ALARM_SOURCE))
        tap("ble-delete")
        tap("ble-close", false)
        tap("ble-delete")
        val labels = mutableListOf<TextLayoutResult>()
        c.onNode(hasText(ui.s(R.string.settings_delete)) and hasAnyAncestor(hasTestTag("ble-delete-confirm")),
            useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(labels) }
        assertEquals(Palette.MIDNIGHT_INK.tokens.onPrimary, labels.single().layoutInput.style.color)
        tap("ble-delete-confirm")
        assertEquals(io.github.willzy12h.nocturne.diagnostics.BluetoothTrace.State.OFF, trace.state())
        tap("ble-close", false)
    }

    @Test fun activitySummaryControlsAreReachableAt320DpAnd200PercentAndNotInExports() {
        val graph = ui.graph
        graph.activityMeter.record(io.github.willzy12h.nocturne.diagnostics.ActivityField.HOST, 876543)
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("about")
        // Exercise first entry, re-opening the same counts and cancelling without clearing anything.
        // A window with only its title and footer is not a successful open.
        repeat(3) { pass ->
            if (pass == 0) ui.control(ui.s(R.string.daily_activity)).performClick()
            else ui.compose.onNodeWithTag("daily-activity").performScrollTo().performClick()
            try {
                ui.waitUntil { ui.compose.onAllNodesWithTag("daily-reasons").fetchSemanticsNodes().isNotEmpty() }
            } catch (failure: AssertionError) {
                val dialog = ui.compose.onAllNodesWithTag("daily-close").fetchSemanticsNodes().isNotEmpty()
                val problem = ui.compose.onAllNodesWithText(ui.s(R.string.daily_unavailable)).fetchSemanticsNodes().isNotEmpty()
                ui.capture("unexpected daily panel $pass")
                throw AssertionError("Activity entry $pass failed, dialog=$dialog, error=$problem", failure)
            }
            ui.compose.onNodeWithTag("widget-count-daily-host")
                .assertTextEquals(ui.s(R.string.widget_counts_system), "876543")
            if (pass < 2) ui.compose.onNodeWithTag("daily-close").performClick()
        }
        ui.checkLayout(ui.compose.onNodeWithTag("widget-count-daily-host"), "daily Android requests")
        ui.control(ui.s(R.string.daily_background)).performClick()
        ui.compose.onNodeWithTag("daily-background").assertIsSelected()
        ui.compose.onNodeWithTag("widget-count-daily-host").assertTextEquals(ui.s(R.string.widget_counts_system), "0")
        ui.control(ui.s(R.string.daily_foreground)).performClick()
        ui.compose.onNodeWithTag("daily-foreground").assertIsSelected()
        ui.compose.onNodeWithTag("widget-count-daily-host").assertTextEquals(ui.s(R.string.widget_counts_system), "876543")
        ui.control(ui.s(R.string.daily_all)).performClick()
        ui.control(ui.s(R.string.daily_show)).performClick()
        ui.checkLayout(ui.compose.onNodeWithTag("widget-count-daily-spared"), "daily skipped tiles")
        ui.control(ui.s(R.string.daily_clear))
        ui.control(ui.s(R.string.daily_refresh), scroll = false)
        ui.control(ui.s(R.string.lake_close), scroll = false).performClick()
        assertNull(shadowOf(ui.compose.activity).nextStartedActivityForResult)
        val text = graph.actions.diagnostics()
        assertTrue("Local activity is separate from the shared diagnostic snapshot", "876543" !in text && "daily_v1" !in text)
    }

    @Test fun cancellingThePreviewLeavesTheDocumentPickerClosed() {
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("about")
        ui.control(ui.s(R.string.settings_diagnostics_export)).performClick()
        ui.waitUntil { ui.compose.onAllNodesWithTag("diagnostics-preview-content").fetchSemanticsNodes().isNotEmpty() }
        ui.compose.onNodeWithText(ui.s(R.string.feature_cancel)).performClick()
        ui.compose.onNodeWithTag("diagnostics-preview-content").assertDoesNotExist()
        assertNull(shadowOf(ui.compose.activity).nextStartedActivityForResult)
    }

    @Test fun exportOnlyContainsReviewedDataEvenWhenTheReportChangesWhileThePickerIsOpen() {
        val graph = ui.graph
        val repo = graph.repository
        val at = graph.now().toString()
        val address = "ble:11:22:33:44:55:66"
        val profileName = "Synthetic private profile"
        val eventDetail = "Synthetic event detail"
        val noticeTitle = "Synthetic notice title"
        val noticeBody = "Synthetic notice body"
        val path = "/synthetic/private/path"
        val message = "Synthetic exception message"
        val threadName = "synthetic-private-thread"
        val appClass = "io.github.willzy12h.nocturne.night.NightActions"
        val failure = IllegalStateException("$message $path").apply {
            stackTrace = arrayOf(StackTraceElement(appClass, "execute", "$path/Private.kt", 12))
        }
        ui.compose.runOnIdle {
            runBlocking {
                repo.addRecord(NightRecord("record", "profile", profileName, at, at, false, deviceId = address,
                    events = listOf(HistoryEvent(at, EventKind.ERROR, eventDetail))))
                repo.addNotice(LoggedNotice(at, NoticeKind.PROBLEM, noticeTitle, noticeBody))
            }
            CrashLog.record(graph.context.filesDir, "local", threadName, failure, graph.now())
            val trace = requireNotNull(CrashLog.read(graph.context.filesDir))
            assertTrue(listOf(message, path, threadName).all { it in trace })
        }
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("about")
        val marker = "diagnostics-preview-content"
        val privateValues = listOf(address, profileName, eventDetail, noticeTitle, noticeBody, threadName, path, message)
        for (includeTimes in listOf(false, true)) {
            if (includeTimes) ui.compose.onNodeWithText(ui.s(R.string.diagnostics_times)).performScrollTo().performClick()
            ui.control(ui.s(R.string.settings_diagnostics_export)).performClick()
            ui.waitUntil { ui.compose.onAllNodesWithTag(marker).fetchSemanticsNodes().isNotEmpty() }
            val reviewed = ui.compose.onNodeWithTag(marker).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
            val report = Json.parseToJsonElement(reviewed).jsonObject
            assertEquals(includeTimes, "alarmAt" in report.getValue("alarm").jsonObject)
            assertTrue(report.getValue("events").toString().contains(EventKind.ERROR.name))
            assertTrue(report.getValue("notices").toString().contains(NoticeKind.PROBLEM.name))
            assertTrue(report.getValue("lastCrash").toString().contains("$appClass.execute"))
            privateValues.forEach { assertTrue("Found private text in preview", it !in reviewed) }
            assertNull(shadowOf(ui.compose.activity).nextStartedActivityForResult)
            ui.compose.onNodeWithTag("diagnostics-save").performClick()
            val request = requireNotNull(shadowOf(ui.compose.activity).nextStartedActivityForResult)
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
            val uri = writableTestDocument("$includeTimes.json")
            val output = ByteArrayOutputStream()
            shadowOf(graph.context.contentResolver).registerOutputStream(uri, output)
            ui.compose.runOnUiThread {
                graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(8))
                assertTrue(ui.compose.activity.activityResultRegistry.dispatchResult(request.requestCode,
                    android.app.Activity.RESULT_OK, Intent().setData(uri)))
            }
            ui.waitUntil { output.size() > 0 }
            assertTrue(reviewed.toByteArray(Charsets.UTF_8).contentEquals(output.toByteArray()))
        }
    }

    @Test fun statusReviewKeepsButtonsReachableAndCancellingThePickerDoesNotWrite() {
        val c = ui.compose
        c.onNodeWithTag("header-readings").performTouchInput { click() }
        ui.control(ui.s(R.string.settings_diagnostics_export)).performTouchInput { click() }
        val content = "diagnostics-preview-content"
        ui.waitUntil { c.onAllNodesWithTag(content).fetchSemanticsNodes().isNotEmpty() }
        fun current() = c.onNodeWithTag(content).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val snapshot = current()
        val output = ByteArrayOutputStream()
        val uri = writableTestDocument("cancelled-status.txt")
        shadowOf(ui.graph.context.contentResolver).registerOutputStream(uri, output)
        val clipboard = c.activity.getSystemService(ClipboardManager::class.java)
        val original = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        val copy = ui.checkControl(c.onNodeWithTag("diagnostics-copy"), "preserve-private-copy", scroll = false)
        val save = ui.checkControl(c.onNodeWithTag("diagnostics-save"), "preserve-private-save", scroll = false)
        val cancel = ui.control(ui.s(R.string.feature_cancel), scroll = false)
        val targets = listOf(copy, save, cancel).map { it.fetchSemanticsNode().touchBoundsInRoot }
        println("Diagnostics at 320 dp 200%: copy, save, cancel $targets")
        for ((index, rect) in targets.withIndex()) {
            assertTrue("Independent actions in the status dialog: $targets", targets.drop(index + 1).none { rect.overlaps(it) })
        }
        save.performTouchInput { click() }
        val request = requireNotNull(shadowOf(c.activity).nextStartedActivityForResult)
        c.runOnUiThread {
            assertTrue(c.activity.activityResultRegistry.dispatchResult(request.requestCode,
                android.app.Activity.RESULT_CANCELED, Intent().setData(uri)))
        }
        ui.waitUntil { c.onAllNodesWithTag(content).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(snapshot, current())
        ui.control(ui.s(R.string.feature_cancel), scroll = false).performTouchInput { click() }
        c.onNodeWithTag(content).assertDoesNotExist()
        assertEquals(0, output.size())
        assertEquals(original, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        assertNull(shadowOf(c.activity).nextStartedActivityForResult)
    }

    @Test fun bedJetStatusCopiesAndSavesTheSameReviewedSnapshot() {
        ui.compose.onNodeWithTag("header-readings").performClick()
        ui.compose.onNodeWithText(ui.s(R.string.remote_device_report)).assertIsDisplayed()
        ui.control(ui.s(R.string.settings_diagnostics_export)).performClick()
        val marker = "diagnostics-preview-content"
        ui.waitUntil { ui.compose.onAllNodesWithTag(marker).fetchSemanticsNodes().isNotEmpty() }
        val reviewed = ui.compose.onNodeWithTag(marker).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertTrue("alarmAt" !in Json.parseToJsonElement(reviewed).jsonObject.getValue("alarm").jsonObject)
        ui.compose.onNodeWithTag("diagnostics-short").performScrollTo().performClick()
        val brief = ui.compose.onNodeWithTag(marker).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals(supportSummary(reviewed), brief)
        assertTrue(listOf("creatorPackage", "deviceModel", "lastCrash", "alarmAt", "wakeAt", "phone").none { it in brief })
        ui.compose.onNodeWithTag("diagnostics-save").assertDoesNotExist()
        ui.compose.onNodeWithTag("diagnostics-copy").performClick()
        val copied = ui.compose.activity.getSystemService(ClipboardManager::class.java)
        ui.compose.runOnIdle { assertEquals(brief, copied.primaryClip?.getItemAt(0)?.text.toString()) }
        ui.compose.onNodeWithTag("diagnostics-short").performScrollTo().performClick()
        ui.compose.onNodeWithTag("diagnostics-copy").performClick()
        val clipboard = ui.compose.activity.getSystemService(ClipboardManager::class.java)
        ui.compose.runOnIdle {
            val clip = requireNotNull(clipboard.primaryClip)
            assertEquals(reviewed, clip.getItemAt(0).text.toString())
            assertTrue(clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true)
        }
        ui.compose.onNodeWithTag("diagnostics-save").performClick()
        val request = requireNotNull(shadowOf(ui.compose.activity).nextStartedActivityForResult)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        assertEquals("text/plain", request.intent.type)
        val uri = writableTestDocument("reviewed-status.txt")
        val output = ByteArrayOutputStream()
        val graph = ui.graph
        shadowOf(graph.context.contentResolver).registerOutputStream(uri, output)
        ui.compose.activityRule.scenario.recreate()
        ui.compose.onNodeWithText(ui.s(R.string.remote_device_report)).assertIsDisplayed()
        ui.compose.onNodeWithTag(marker).assertDoesNotExist()
        ui.compose.runOnUiThread {
            graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(8))
            assertTrue(ui.compose.activity.activityResultRegistry.dispatchResult(request.requestCode,
                android.app.Activity.RESULT_OK, Intent().setData(uri)))
        }
        ui.waitUntil { output.size() > 0 }
        assertEquals(reviewed, output.toString(Charsets.UTF_8))
    }

    private companion object {
        val ALARM_AT: Instant = Instant.parse("2026-10-27T06:30:00Z")
        const val ALARM_SOURCE = "com.sec.android.app.clockpackage"
    }
}
