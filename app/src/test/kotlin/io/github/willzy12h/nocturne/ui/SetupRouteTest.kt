package io.github.willzy12h.nocturne.ui

import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.ThemeMode
import io.github.willzy12h.nocturne.graph
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** P5 F08: with no BedJet chosen, setup is reachable from Tonight and Remote, with a separate demo choice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SetupRouteTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixture = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val graph = (RuntimeEnvironment.getApplication() as App).graph
            val previous = graph.clock
            graph.clock = Clock.fixed(Instant.parse("2026-10-22T22:30:00Z"), ZoneOffset.UTC)
            runBlocking {
                graph.repository.setActiveNight(null)
                graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null, themeMode = ThemeMode.DARK) }
            }
            try { base.evaluate() } finally { graph.clock = previous }
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(fixture).around(compose)
    private val graph get() = compose.activity.graph
    private fun s(id: Int) = compose.activity.getString(id)
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        condition()
    }

    @Test fun optionalWakeSetupClosesWithoutChoosingAnAlarmOrEnablingControl() {
        val before = graph.repository.settings.value
        compose.onNodeWithTag("setup-plan").performScrollTo().performClick()
        compose.onNodeWithTag("setup-wake").performScrollTo().performClick()
        compose.onNodeWithText(s(R.string.wake_not_now)).performScrollTo().performClick()
        assertEquals(before.wakeProtection, graph.repository.settings.value.wakeProtection)
        assertEquals(before.platform, graph.repository.settings.value.platform)
        assertNull(graph.repository.settings.value.targetDevice)
    }

    @Test fun firstRunOffersSeparateConnectAndDemoActions() {
        compose.onNodeWithTag("setup-pair").assertTextEquals(s(R.string.first_run_connect)).assertIsDisplayed()
        compose.onNodeWithTag("setup-demo").assertTextEquals(s(R.string.first_run_demo)).assertIsDisplayed()
        assertFalse(graph.repository.settings.value.demoMode)
        assertNull(graph.repository.settings.value.targetDevice)
        compose.onNodeWithTag("setup-demo").performClick()
        waitUntil { graph.repository.isDemoSession && graph.repository.settings.value.demoMode }
        compose.onNodeWithTag("header-readings").performClick()
        compose.onNodeWithText(s(R.string.gpt12_exit_demo)).performScrollTo().assertIsDisplayed()
    }

    @Test fun remoteRoutesToChoosingABedJet() {
        compose.openRemote()
        compose.onNodeWithText(s(R.string.setup_choose_title)).assertIsDisplayed()
        compose.onNodeWithText(s(R.string.setup_find)).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Connect to your BedJet to use the remote.").fetchSemanticsNodes().isEmpty())
    }

    @Test fun settingsPhoneSetupHasSamsungBatteryGuidanceOnASamsungPhone() {
        val maker = android.os.Build.MANUFACTURER
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "samsung")
        try {
            compose.onAllNodesWithText("Settings")[0].performClick()
            compose.openSettingsPage("permissions")
            compose.onNodeWithText(s(R.string.setup_samsung_title)).performScrollTo().performClick()
            compose.onNodeWithText(s(R.string.setup_samsung_help)).assertExists()
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", maker)
        }
    }

    @Test fun otherPhonesAreNotShownSamsungBatteryGuidance() {
        compose.onAllNodesWithText("Settings")[0].performClick()
        compose.openSettingsPage("permissions")
        assertTrue(compose.onAllNodesWithText(s(R.string.setup_samsung_title)).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Samsung", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun anHonorPhoneGetsHonorStepsAndAnOpenSettingsButton() {
        val maker = android.os.Build.MANUFACTURER
        val brand = android.os.Build.BRAND
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", "HONOR")
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "BRAND", "HONOR")
        try {
            compose.onAllNodesWithText("Settings")[0].performClick()
            compose.openSettingsPage("permissions")
            compose.onNodeWithText(s(R.string.setup_maker_honor_title)).performScrollTo().performClick()
            compose.onNodeWithText(s(R.string.setup_maker_honor_help)).assertExists()
            compose.onNodeWithTag("setup-maker-open").performScrollTo().performClick()
            assertNotNull(shadowOf(compose.activity.application).nextStartedActivity)
            assertTrue(compose.onAllNodesWithText(s(R.string.setup_samsung_title)).fetchSemanticsNodes().isEmpty())
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MANUFACTURER", maker)
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "BRAND", brand)
        }
    }
}
