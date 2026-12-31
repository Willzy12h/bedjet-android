package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.diagnostics.ActivityCounts
import io.github.willzy12h.nocturne.diagnostics.ActivityField
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Hold storage at a known point. No sleeps, real disk races or relaxed frame budget. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivitySummaryPanelTest : ComposeActivityFixture() {
    private fun tag(name: String) = compose.onNodeWithTag("daily-$name")
    private fun show(read: suspend (Boolean) -> ActivityCounts) {
        setContent {
            NocturneTheme(Settings(), ZonedDateTime.parse("2026-10-26T12:00Z")) {
                ActivitySummaryPanel(read)
            }
        }
        tag("activity").performClick()
    }

    @Test fun slowStorageCannotShowAnEmptyWindowOrReplaceTheVisibleSnapshotDuringRefresh() {
        val first = CompletableDeferred<ActivityCounts>()
        val next = CompletableDeferred<ActivityCounts>()
        var calls = 0
        show { clear ->
            check(!clear)
            if (++calls == 1) first.await() else next.await()
        }
        compose.waitForIdle()
        tag("close").assertDoesNotExist()
        tag("activity").performClick()
        compose.runOnIdle { assertEquals(1, calls) }
        fun snapshot(n: Long) = ActivityCounts().apply { add(ActivityField.HOST, n, ActivityFilter.BACKGROUND) }
        fun host(value: String) = compose.onNodeWithTag("widget-count-daily-host").assertTextContains(value)
        compose.runOnIdle { first.complete(snapshot(4)) }
        tag("close").assertExists()
        host("4")
        tag("background").performScrollTo().performClick().assertIsSelected()
        tag("refresh").performClick()
        tag("refresh").assertIsNotEnabled()
        host("4")
        compose.runOnIdle { next.complete(snapshot(9)) }
        host("9")
        tag("background").assertIsSelected()
        tag("refresh").assertIsEnabled()
        tag("close").performClick()
        tag("close").assertDoesNotExist()
        assertEquals(2, calls)
    }

    @Test fun readErrorOffersRetryAndNeverPresentsInventedZeros() {
        var calls = 0
        show { clear ->
            check(!clear)
            if (++calls == 1) error("unavailable")
            ActivityCounts().apply { add(ActivityField.PUSH, 21, ActivityFilter.FOREGROUND) }
        }
        compose.onNodeWithTag("widget-count-daily-pushes").assertDoesNotExist()
        tag("clear").assertDoesNotExist()
        tag("refresh").performClick()
        compose.onNodeWithTag("widget-count-daily-pushes").assertTextContains("21")
        tag("close").performClick()
        assertEquals(2, calls)
    }
}
