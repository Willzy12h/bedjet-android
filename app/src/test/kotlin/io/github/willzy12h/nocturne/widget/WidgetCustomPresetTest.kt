package io.github.willzy12h.nocturne.widget

import androidx.datastore.preferences.core.preferencesOf
import io.github.willzy12h.nocturne.core.plan.QuickPreset
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.platform.PlatformGraphFixture
import io.github.willzy12h.nocturne.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetCustomPresetTest : PlatformGraphFixture() {
    private val app = RuntimeEnvironment.getApplication()
    private val quiet = QuickPreset("quiet,1", "Quiet cool-down", listOf(Mode.TURBO, Mode.WAIT, Mode.COOL).map {
        QuickPreset.defaultStep(it)
    })

    @Test fun aPinnedPresetTracksItsIdAcrossEditsAndNeverFallsBackToACommandOnDeletion() = runBlocking {
        val key = customPresetKey(quiet.id)
        val prefs = preferencesOf(SingleActionWidget.KEY_PRESET to key, SingleActionWidget.KEY_COMMAND to "START_NIGHT")
        app.graph.repository.updateSettings { it.copy(customPresets = listOf(quiet)) }
        assertTrue(widgetPresetChoices(app).any { it.key == key })
        assertEquals(listOf(key, "COOL"), controlKeys(app, "$key,COOL"))
        assertEquals("Quiet cool-down", tileAction(app, prefs).label)
        assertNull(tileAction(app, prefs).command)

        app.graph.repository.updateSettings { it.copy(customPresets = listOf(quiet.copy(name = "Gentle cool-down"))) }
        assertEquals("Gentle cool-down", tileAction(app, prefs).label)

        app.graph.repository.updateSettings { it.copy(customPresets = emptyList()) }
        assertEquals(listOf("COOL"), controlKeys(app, "$key,COOL"))
        assertNull(tileAction(app, prefs).command)
        assertEquals(key, tileAction(app, prefs).key)
    }

    @Test fun eachReviewLaunchKeepsItsOwnPresetId() {
        val quietReview = editPresetsIntent(app, quiet.id)
        val otherReview = editPresetsIntent(app, "other")
        assertFalse(quietReview.filterEquals(otherReview))
        assertEquals(quiet.id, quietReview.getStringExtra(MainActivity.EXTRA_REVIEW_PRESET))
        assertTrue(quietReview.getBooleanExtra(MainActivity.EXTRA_EDIT_PRESETS, false))
    }
}
