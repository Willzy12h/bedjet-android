package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.widget.WidgetMetrics.Counts
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetActivityPanelTest : ComposeActivityFixture() {
    private fun tag(name: String) = compose.onNodeWithTag("widget-$name")
    private fun show(read: suspend (Boolean) -> Counts) {
        setContent {
            NocturneTheme(Settings(), ZonedDateTime.parse("2026-10-26T12:00Z")) {
                WidgetActivityPanel(read)
            }
        }
        tag("activity").performClick()
    }

    private fun snapshot(pushes: Long) = Counts(1, pushes, 0, 0, 0, 0, 0, 0)

    @Test fun openingAndRefreshingReadOnceAndOnlyAConfirmedResetClears() {
        val first = CompletableDeferred<Counts>()
        val refresh = CompletableDeferred<Counts>()
        val clear = CompletableDeferred<Counts>()
        val calls = mutableListOf<Boolean>()
        show { reset ->
            calls += reset
            when (calls.size) {
                1 -> first.await()
                2 -> refresh.await()
                else -> clear.await()
            }
        }
        tag("activity-done").assertDoesNotExist()
        tag("activity").performClick()
        compose.runOnIdle {
            assertEquals(listOf(false), calls)
            first.complete(snapshot(7))
        }
        tag("count-pushes").assertTextContains("7")
        tag("counts-reset").performClick()
        tag("counts-reload").performScrollTo().performClick()
        tag("counts-reload").assertIsNotEnabled()
        tag("counts-reset").assertIsNotEnabled()
        tag("count-pushes").assertTextContains("7")
        compose.runOnIdle { refresh.complete(snapshot(8)) }
        tag("count-pushes").assertTextContains("8")
        tag("counts-reset").performClick()
        compose.runOnIdle { assertEquals(listOf(false, false), calls) }
        tag("counts-reset").performClick()
        tag("counts-reset").assertIsNotEnabled()
        tag("counts-reload").assertIsNotEnabled()
        compose.runOnIdle { clear.complete(snapshot(0)) }
        tag("count-pushes").assertTextContains("0")
        tag("activity-done").performClick()
        tag("activity-done").assertDoesNotExist()
        assertEquals(listOf(false, false, true), calls)
    }

    @Test fun failedReadShowsNoInventedCountsAndCanBeRetried() {
        var calls = 0
        show { reset ->
            check(!reset)
            if (++calls == 1) error("unavailable")
            snapshot(11)
        }
        tag("count-pushes").assertDoesNotExist()
        tag("counts-reset").assertDoesNotExist()
        tag("counts-reload").performScrollTo().performClick()
        tag("count-pushes").assertTextContains("11")
        tag("activity-done").performClick()
        assertEquals(2, calls)
    }

    @Test fun closingDuringRefreshDiscardsTheOldResultAndReopeningReadsAgain() {
        val stale = CompletableDeferred<Counts>()
        var calls = 0
        show { reset ->
            check(!reset)
            if (++calls == 2) stale.await() else snapshot(calls.toLong())
        }
        tag("counts-reload").performScrollTo().performClick()
        tag("counts-reload").assertIsNotEnabled()
        tag("activity-done").performClick()
        tag("activity-done").assertDoesNotExist()
        tag("activity").performClick()
        tag("count-pushes").assertTextContains("3")
        compose.runOnIdle { stale.complete(snapshot(2)) }
        tag("count-pushes").assertTextContains("3")
        tag("activity-done").performClick()
        assertEquals(3, calls)
    }
}
