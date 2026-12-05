package io.github.willzy12h.nocturne.platform
import android.app.Activity
import android.content.Intent
import androidx.activity.ComponentActivity
import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertIsOff
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.writableTestDocument
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.ble.DeviceNames
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.CommandOrigin
import io.github.willzy12h.nocturne.night.CommandOutcome
import io.github.willzy12h.nocturne.night.OutcomeKind
import io.github.willzy12h.nocturne.ui.features.*
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference
@RunWith(RobolectricTestRunner::class) @Config(sdk=[34])
class FeatureUiTest : io.github.willzy12h.nocturne.platform.PlatformGraphFixture() {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Test fun settingsExplainsAutoStartTimingAndNeverOffersAHealthConnectWrite() {
        val graph=(RuntimeEnvironment.getApplication() as Context).graph
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            PlatformSettingsSection(graph)
            PlatformSettingsSection(graph, healthOnly = true)
        } } }
        compose.onNodeWithText("Auto-start").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Auto-start").assertIsDisplayed().assertIsOff()
        compose.onNodeWithText("Skip if a night is already running", substring=true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Only if the phone is charging").performScrollTo().assertIsDisplayed().assertIsOff()
        compose.onNodeWithText("15-minute window", substring=true).performScrollTo().assertIsDisplayed()
        assertTrue(compose.onAllNodesWithContentDescription("Export BedJet programmes").fetchSemanticsNodes().isEmpty())
        val disclosure = graph.context.getString(R.string.health_explainer_never)
        compose.onNodeWithText(disclosure).assertDoesNotExist()
        compose.onNodeWithText(graph.context.getString(R.string.health_access_show)).performScrollTo().performClick()
        compose.onNodeWithText(disclosure).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(graph.context.getString(R.string.health_access_disconnect)).performScrollTo().assertIsDisplayed()
    }
    @Test fun historyExportRestoresTheExplicitIdentifierChoiceForOnlyThePendingFile() {
        val graph = (RuntimeEnvironment.getApplication() as Context).graph
        val restore = StateRestorationTester(compose)
        restore.setContent { MaterialTheme { HistoryExportButton(graph) } }
        val export = compose.onNodeWithText(graph.context.getString(R.string.feature_csv))
        val identifiers = compose.onNodeWithText(graph.context.getString(R.string.feature_identifiers))
        export.performClick()
        identifiers.assertIsOff().performClick()
        compose.onNodeWithText(graph.context.getString(R.string.feature_save)).performClick()
        val request = requireNotNull(shadowOf(compose.activity).nextStartedActivityForResult)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, request.intent.action)
        restore.emulateSavedInstanceStateRestore()

        val uri = writableTestDocument("history.csv")
        val output = ByteArrayOutputStream()
        shadowOf(graph.context.contentResolver).registerOutputStream(uri, output)
        compose.runOnUiThread {
            assertTrue(compose.activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, Intent().setData(uri)))
        }
        compose.waitUntil(5_000) { output.size() > 0 }
        assertTrue(output.toString(Charsets.UTF_8).lineSequence().first().endsWith(",device identifier"))
        export.performClick()
        identifiers.assertIsOff()
    }
    @Test fun manualPhoneReleaseIsVisible() {
        val graph=(RuntimeEnvironment.getApplication() as Context).graph
        compose.setContent { MaterialTheme { Column { PhoneHandoverMenuItems(graph) {} } } }
        compose.onNodeWithText("Release BedJet for another phone").assertIsDisplayed()
    }

}
