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

    @Test fun pinOrderAndThemeRoundTripWithoutRewritingOrSubstitutingAnotherPinsActions() {
        val existing = androidx.datastore.preferences.core.mutablePreferencesOf(
            QuickControlsWidget.KEY_PRESETS to "COOL,HEAT",
            QuickControlsWidget.KEY_LAYOUT to QuickControlsWidget.LAYOUT_NIGHT)
        val untouched = existing.toPreferences()
        val draft = WidgetDraft.fromPin(app, existing)
        draft.copy(skin = WidgetSkin.LIGHT).writePin(existing)
        assertNull(existing[QuickControlsWidget.KEY_ORDER])
        for (remote in listOf(false, true))
            assertEquals(pinButtons(app, untouched, remote), pinButtons(app, existing, remote))
        val reordered = draft.swap("COOL", PRESET_OFF).copy(skin = WidgetSkin.DARK)
        reordered.writePin(existing)
        val restored = WidgetDraft.fromPin(app, existing)
        assertEquals(reordered.buttons, restored.buttons)
        assertEquals(WidgetSkin.DARK, restored.skin)
        assertEquals(PRESET_OFF, restored.buttons.first())
        assertEquals(1, restored.buttons.count { it == PRESET_OFF })
        assertEquals(restored, restored.toggle(PRESET_OFF))
        assertEquals(listOf("COOL", "HEAT", PRESET_OFF), pinButtons(app, untouched, false))
        assertEquals(listOf(PRESET_OFF, "COOL"), orderedButtons(app,
            encodeButtons(listOf(PROFILE_PREFIX + "missing", PRESET_OFF, "COOL", PRESET_OFF))))
    }

    @Test fun aMissingProfileKeyCannotResolveToStartTonightOrToADifferentLegacyProfile() {
        val profile = app.graph.repository.profiles.value.first()
        val key = PROFILE_PREFIX + "no-longer-in-library"
        assertNull(widgetPreset(app, key))
        // A partial restore may have only the stored key or a different legacy fallback.
        for (stored in listOf(
            preferencesOf(SingleActionWidget.KEY_PRESET to key),
            preferencesOf(SingleActionWidget.KEY_PRESET to key, SingleActionWidget.KEY_COMMAND to "START_NIGHT",
                SingleActionWidget.KEY_PROFILE to profile.id),
        )) {
            val action = tileAction(app, stored)
            assertNull(action.command)
            assertEquals(key, action.key)
        }
        val retained = preferencesOf(SingleActionWidget.KEY_PRESET to PROFILE_PREFIX + profile.id)
        assertEquals(profile.id, tileAction(app, retained).profileId)
        val legacy = preferencesOf(SingleActionWidget.KEY_COMMAND to "START_NIGHT",
            SingleActionWidget.KEY_PROFILE to profile.id)
        assertEquals(profile.id, tileAction(app, legacy).profileId)
    }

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
