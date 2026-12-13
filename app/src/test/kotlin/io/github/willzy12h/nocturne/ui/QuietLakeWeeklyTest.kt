package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.core.store.AutoStartMode
import io.github.willzy12h.nocturne.core.store.AutoStartSettings
import io.github.willzy12h.nocturne.core.store.WeeklySchedule
import java.time.DayOfWeek.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class QuietLakeWeeklyTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, test ->
        val id = "ble:AA:BB:CC:DD:EE:FF"
        val repo = f.graph.repository
        val first = repo.profiles.value.first()
        val relative = test.methodName.startsWith("guarded")
        runBlocking {
            repo.updateSettings {
                it.copy(demoMode = false, targetDevice = id,
                    weeklySchedule = WeeklySchedule(fallbackProfileId = first.id),
                    wakeProtection = WakeProtection(WakingDayRule(420, 360, 480),
                        mapOf(SATURDAY to WakingDayRule(510, 450, 570))),
                    platform = it.platform.copy(autoStart = AutoStartSettings(
                        deviceId = id, profileId = first.id, enabled = relative,
                        mode = if (relative) AutoStartMode.BEFORE_WAKE else AutoStartMode.FIXED,
                        fixedMinute = 22 * 60 + 30)))
            }
        }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private val repo get() = ui.graph.repository
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun tap(id: String) {
        val node = tag(id)
        if (id != "profiles-weekly-schedule" && !id.startsWith("profile-") && id != "editor-save") node.performScrollTo()
        node.assertIsEnabled().performTouchInput { click() }
        c.waitForIdle()
    }
    private fun openWeek() {
        ui.tab("Profiles")
        tap("profiles-weekly-schedule")
    }

    @Test fun fridayAssignmentShowsSaturdayAndDoesNotChangeTheAuthorisedAutomaticProfile() {
        val chosen = repo.profiles.value[1]
        val before = repo.settings.value.platform.autoStart
        openWeek()
        tap("weekly-day-5")
        tap("weekly-pick-" + chosen.id)
        ui.capture("friday-before-save")
        tag("weekly-wake-preview").performScrollTo().assertIsDisplayed().assert(hasText("Saturday", substring = true))
            .assert(hasText(Format.clockOfDay(510), substring = true))
        ui.capture("saturday-rule")
        tap("weekly-save-day")
        ui.waitUntil { repo.settings.value.weeklySchedule?.profileIdFor(FRIDAY) == chosen.id }
        tag("weekly-day-5").assert(hasText(chosen.name, substring = true))
        tap("weekly-day-7")
        tag("weekly-wake-preview").assert(hasText("Monday", substring = true))
            .assert(hasText(Format.clockOfDay(420), substring = true))
        val saturday = ui.graph.now().plusDays(2).withHour(1)
        val saved = repo.settings.value
        assertEquals(FRIDAY, saved.manualNightDate(saturday).dayOfWeek)
        assertEquals(chosen, saved.resolveProfile(repo.profiles.value, saturday))
        assertEquals(before, saved.platform.autoStart)
        assertNull(repo.activeNight.value)
    }

    @Test fun changeFridayTimeFromWeeklyAndResetWithoutEnablingOrReplacingAnAssignment() {
        val initial = repo.settings.value
        openWeek()
        tap("weekly-automatic")
        tap("daily-start-times")
        tap("fixed-day-5")
        val keyboard = c.onNode(hasText(ui.s(R.string.wake_keyboard)) and hasAnyAncestor(isDialog()))
        keyboard.performScrollTo().performClick()
        val minutes = c.onAllNodes(hasSetTextAction() and hasAnyAncestor(isDialog()))[1]
        minutes.performTextReplacement("15")
        c.onNode(hasText(ui.s(R.string.wake_save)) and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil { repo.settings.value.platform.autoStart?.fixedByDay?.get(FRIDAY.name) == 22 * 60 + 15 }
        val changed = repo.settings.value.platform.autoStart!!
        assertEquals(initial.platform.autoStart!!.copy(fixedByDay = mapOf(FRIDAY.name to 1335)), changed)
        assertEquals(initial.weeklySchedule, repo.settings.value.weeklySchedule)
        ui.capture("friday-time")
        c.onNodeWithText(ui.s(R.string.wake_use_default_action)).performScrollTo().performClick()
        ui.waitUntil { repo.settings.value.platform.autoStart == initial.platform.autoStart }
        assertNull(repo.activeNight.value)
    }

    @Test fun guardedBeforeWakeNeverClaimsAFallbackIfNoEligibleAlarmExists() {
        ui.tab("Settings")
        c.openSettingsPage("night")
        assertNull(io.github.willzy12h.nocturne.platform.AutoStartSchedule.next(ui.graph))
        val message = c.onNodeWithText("profile fallback", substring = true)
        if (message.isDisplayed()) ui.capture("no-guarded-wake")
        message.assertDoesNotExist()
        tag("before-wake-preview").performScrollTo().assertIsDisplayed()
            .assert(hasText("No start", substring = true))
        ui.capture("guarded-before-wake")
        assertNull(repo.activeNight.value)
    }
    @Test fun duplicateRenameAndDeleteKeepsTheOriginalAndReportsTheExactFallback() {
        val profiles = repo.profiles.value
        val source = profiles.first()
        fun reveal(id: String) {
            c.onNode(hasScrollToKeyAction()).performScrollToKey(id)
            c.waitForIdle()
        }
        fun menu(id: String, caption: Int) {
            reveal(id)
            tap("profile-more-" + id)
            c.onNodeWithText(ui.s(caption)).performScrollTo().performClick()
            c.waitForIdle()
        }
        ui.tab("Profiles")
        menu(source.id, R.string.parity_duplicate)
        ui.waitUntil { repo.profiles.value.size > profiles.size }
        val copy = (repo.profiles.value - profiles.toSet()).single()
        assertNotEquals(source.id, copy.id)
        reveal(copy.id)
        val oldY = tag("profile-more-" + copy.id).getUnclippedBoundsInRoot().top.value
        tap("profile-edit-" + copy.id)
        c.onNode(hasSetTextAction() and hasText(ui.s(R.string.editor_name), substring = true))
            .performScrollTo().performTextReplacement("Friday wind down")
        tap("editor-save")
        ui.waitUntil { repo.profile(copy.id)?.name == "Friday wind down" }
        ui.capture("after-rename")
        tag("profile-more-" + copy.id).assertIsDisplayed()
        assertEquals(oldY, tag("profile-more-" + copy.id).getUnclippedBoundsInRoot().top.value, 1f)
        assertEquals(source, repo.profile(source.id))
        tap("profiles-weekly-schedule")
        tap("weekly-day-5")
        tap("weekly-pick-" + copy.id)
        tap("weekly-save-day")
        ui.waitUntil { repo.settings.value.weeklySchedule?.profileIdFor(FRIDAY) == copy.id }
        tap("weekly-back")
        menu(copy.id, R.string.profiles_delete)
        c.onNodeWithText(ui.s(R.string.profiles_delete_fallback, FRIDAY.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()), source.name))
            .performScrollTo().assertIsDisplayed()
        ui.capture("delete-fallback")
        c.onNodeWithText("Snapshots keep a copy", substring = true).assertDoesNotExist()
        c.onNode(hasText(ui.s(R.string.feature_cancel)) and hasAnyAncestor(isDialog())).performClick()
        c.waitForIdle()
        assertEquals(copy.id, repo.settings.value.weeklySchedule?.profileIdFor(FRIDAY))
        menu(copy.id, R.string.profiles_delete)
        c.onNode(hasText(ui.s(R.string.profiles_delete)) and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil { repo.profile(copy.id) == null }
        assertEquals(source.id, repo.settings.value.weeklySchedule?.fallbackProfileId)
        assertNull(repo.settings.value.weeklySchedule?.profileIdFor(FRIDAY))
        assertEquals(profiles, repo.profiles.value)
        assertNull(repo.activeNight.value)
    }
}
