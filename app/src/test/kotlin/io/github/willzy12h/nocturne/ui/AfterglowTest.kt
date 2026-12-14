package io.github.willzy12h.nocturne.ui

import org.junit.Assert.*
import org.junit.Test

class AfterglowTest {
    @Test fun oneRareDrawOutOfTenAndThreeEqualCommonScenes() {
        val draws = (0..9).map { LakeScene.draw(it) }
        assertEquals(1, draws.count { it == LakeScene.PHOENIX })
        LakeScene.entries.filterNot { it == LakeScene.PHOENIX }.forEach { scene ->
            assertEquals(3, draws.count { it == scene })
        }
    }

    @Test fun eightConsecutiveTapsUnlockOneSceneAndResetTheSequence() {
        val taps = LakeTaps()
        repeat(7) { assertFalse(taps.tap(it * 200L)) }
        repeat(7) { assertFalse(taps.tap(2000L + it * 150)) }
        assertTrue(taps.tap(3050))
        assertFalse(taps.tap(3150))
    }
}
