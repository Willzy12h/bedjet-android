package io.github.willzy12h.nocturne.ui

import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the released and cancelled pointer streams on the actual Profiles list. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-xhdpi")
class ProfileListDragTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 320, fontScale = 1f)
    @get:Rule val rules = ui.rules

    @Test fun anotherCardCannotTakeOverOrFinishTheHeldCard() {
        val reorder = ProfileReorder()
        val original = listOf("first", "second")
        reorder.start("first", original)
        reorder.order = original.reversed()

        reorder.start("second", original)
        reorder.cancel("second")
        assertEquals(null, reorder.finish("second"))
        assertEquals("first", reorder.dragging)
        assertEquals(original.reversed(), reorder.finish("first"))
    }

    @Test fun aStationaryHoldDoesNotOpenOrSelectAProfile() {
        ui.tab("Profiles")
        val repo = ui.graph.repository
        val settings = repo.settings.value
        val profiles = repo.profiles.value
        val selected = settings.resolveProfile(profiles, ui.graph.now())?.id
        val other = profiles.first { it.id != selected }.id
        ui.compose.onNode(hasScrollToKeyAction()).performScrollToKey(other)
        val card = ui.compose.onNodeWithTag("profile-card-$other", useUnmergedTree = true)
        card.performTouchInput { longClick(Offset(8f * ui.compose.density.density, centerY)) }
        ui.compose.onNodeWithTag("editor-save").assertDoesNotExist()

        ui.compose.onNodeWithTag("profile-use-$other").performScrollTo().performTouchInput { longClick() }
        ui.compose.waitForIdle()
        assertEquals(settings.tonightChoice, repo.settings.value.tonightChoice)
        assertEquals(profiles, repo.profiles.value)
    }

    @Test fun onlyReleasingTheDragSavesTheNewOrder() {
        ui.tab("Profiles")
        val stored = ui.graph.repository.profiles.value
        val first = stored[0].id
        val second = stored[1].id
        val firstCard = ui.compose.onNodeWithTag("profile-card-$first", useUnmergedTree = true)
        val secondCard = ui.compose.onNodeWithTag("profile-card-$second", useUnmergedTree = true)
        ui.compose.onNode(hasScrollToKeyAction()).performScrollToKey(first)
        fun dragPastSecondCard() {
            val from = firstCard.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val to = secondCard.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            firstCard.performTouchInput {
                down(Offset(8f * ui.compose.density.density, centerY))
                advanceEventTime(ViewConfiguration.getLongPressTimeout().toLong() + 1)
                moveBy(Offset(0f, to.center.y - from.center.y + 8f))
            }
            ui.compose.waitForIdle()
            val actions = firstCard.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertTrue("The held card must cross the visible neighbour: from=$from to=$to, actions=${actions.map { it.label }}", actions.any { it.label == ui.s(R.string.profiles_move_up) })
            assertEquals("Movement alone does not save", stored, ui.graph.repository.profiles.value)
        }

        dragPastSecondCard()
        firstCard.performTouchInput { cancel() }
        ui.compose.waitForIdle()
        assertEquals("A cancelled drag keeps the original order and contents", stored, ui.graph.repository.profiles.value)
        firstCard.assertIsDisplayed()
        ui.compose.onNodeWithTag("editor-save").assertDoesNotExist()

        dragPastSecondCard()
        firstCard.performTouchInput { up() }
        val expected = listOf(stored[1], stored[0]) + stored.drop(2)
        ui.waitUntil { ui.graph.repository.profiles.value == expected }
        ui.compose.onNodeWithTag("editor-save").assertDoesNotExist()
    }
}
