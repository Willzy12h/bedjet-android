package io.github.willzy12h.nocturne.widget

import org.junit.Assert.*
import org.junit.Test

class PresenceStateTest {
    @Test fun firstGrantWithoutPlacementDoesNotStartAndOnlyTheSelectedWidgetIsResumed() {
        val changes = mutableListOf<Pair<Int, Boolean>>()
        var state = PresenceState()
        fun apply(placed: Boolean, target: Int? = 4, granted: Int? = null) {
            state = state.reconcile(setOf(2, 4, 5), target, placed, granted) { id, enable ->
                changes.add(id to enable)
            }
        }
        apply(false, granted = 4)
        assertTrue(changes.isEmpty())
        apply(true)
        apply(true)
        apply(false)
        apply(false)
        apply(true)
        apply(true, null)
        assertEquals(listOf(4 to true, 4 to false, 4 to true, 4 to false), changes)
        assertEquals(setOf(4), state.paused)
        assertTrue(state.watching.isEmpty())
    }

    @Test fun placementRefreshBeforeTheSystemConsentCallbackCannotSwallowTheNewGrant() {
        val owned = setOf(4)
        val early = PresenceState().reconcile(owned, 4, true) { _, _ -> error("not approved yet") }
        val changes = mutableListOf<Pair<Int, Boolean>>()
        val approved = early.reconcile(owned, 4, true, approved = 4) { id, on -> changes.add(id to on) }
        approved.reconcile(owned, 4, true) { id, on -> changes.add(id to on) }
        assertEquals(listOf(4 to true), changes)
    }

    @Test fun legacyPermissionIsNeverStartedBlindlyAndRevocationDropsOldIds() {
        val active = PresenceState().reconcile(setOf(1, 4), 4, true) { _, _ -> error("no unsolicited start") }
        val failed = active.reconcile(setOf(1, 4), 4, false) { id, on -> assertEquals(4, id); assertFalse(on); false }
        assertEquals(active, failed)
        val paused = failed.reconcile(setOf(1, 4), 4, false) { _, _ -> true }
        val retry = paused.reconcile(setOf(1, 4), 4, true) { _, _ -> false }
        assertEquals(paused, retry)
        assertEquals(PresenceState(), retry.reconcile(setOf(1), 4, true) { _, _ -> error("unowned") })
    }
}
