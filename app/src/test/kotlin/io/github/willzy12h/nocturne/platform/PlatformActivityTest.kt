package io.github.willzy12h.nocturne.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import android.content.Context
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.night.CommandOrigin
import io.github.willzy12h.nocturne.ui.ShortcutActivity
import org.robolectric.Shadows.shadowOf
import android.content.DialogInterface
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.NightActions.Command
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.time.*
@RunWith(RobolectricTestRunner::class) @Config(sdk=[34])
class PlatformActivityTest : io.github.willzy12h.nocturne.platform.PlatformGraphFixture() {
    @Test fun shortcutAndWidgetAskForTheWakeWithoutStartingOrSubstitutingAnotherProfile() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as io.github.willzy12h.nocturne.App
        val graph = app.graph
        val repo = graph.repository
        graph.clock = Clock.fixed(Instant.parse("2026-12-31T01:46:00Z"), ZoneOffset.UTC)
        repo.updateSettings { it.copy(demoMode = true, wakePreference = WakePreference.CONFIRM_PHONE,
            wakeProtection = WakeProtection(WakingDayRule(645, 300, 690))) }
        val profile = requireNotNull(repo.tonightsProfile())
        val event = PendingIntent.getBroadcast(app, 742, Intent("test.review.event"), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(event).setCreatorPackage("com.sec.android.app.clockpackage")
        app.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(
            Instant.parse("2026-12-31T06:45:00Z").toEpochMilli(), event), event)
        val shortcut = Robolectric.buildActivity(ShortcutActivity::class.java, Intent(app, ShortcutActivity::class.java)
            .putExtra("command", Command.START_NIGHT.name).putExtra("profile", profile.id)).setup()
        val review = shadowOf(app).nextStartedActivity
        assertEquals(PlatformActionActivity::class.java.name, review.component!!.className)
        val request = PlatformActionActivity.readRequest(review)
        assertEquals(profile.id, request.profileId)
        assertEquals(CommandOrigin.SHORTCUT, request.origin)
        assertTrue(request.requireIdentity)
        assertNull(request.confirmedPhoneAlarm)
        val origin = Robolectric.buildActivity(PlatformActionActivity::class.java, review).setup()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).text.contains("10:45"))
        assertTrue(dialog.getButton(DialogInterface.BUTTON_NEUTRAL).text.contains("6:45"))
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(repo.activeNight.value)
        assertNull(repo.settings.value.tonightOverride)
        val widget = graph.actions.capture(Command.START_NIGHT, profile.id, requireIdentity = true)
            .copy(origin = CommandOrigin.WIDGET)
        val intent = requireNotNull(PlatformActionActivity.wakeReviewIntent(app, widget))
        assertEquals(widget, PlatformActionActivity.readRequest(intent))
        assertNull(PlatformActionActivity.wakeReviewIntent(app, widget.copy(command = Command.OFF)))
        repo.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false)))
        assertNull(PlatformActionActivity.wakeReviewIntent(app, widget))
        origin.pause().stop().destroy()
        shortcut.pause().stop().destroy()
        Unit
    }

    @Test fun operationTimeoutIsShownAtOrigin() = runBlocking {
        val app=RuntimeEnvironment.getApplication() as io.github.willzy12h.nocturne.App
        var connecting=false
        val demo=io.github.willzy12h.nocturne.core.link.DemoBedJet()
        val link=object:io.github.willzy12h.nocturne.core.link.BedJetLink by demo {
            override suspend fun connect() {connecting=true;kotlinx.coroutines.awaitCancellation()}
        }
        val graph=fresh { io.github.willzy12h.nocturne.Graph(app,link) }
        io.github.willzy12h.nocturne.App::class.java.getDeclaredField("graph").apply {isAccessible=true}.set(app,graph)
        graph.clock=Clock.fixed(Instant.parse("2026-10-22T22:30:00Z"),ZoneOffset.UTC)
        graph.repository.updateSettings {it.copy(demoMode=true)}
        val controller=Robolectric.buildActivity(PlatformActionActivity::class.java,
            PlatformActionActivity.intent(app,graph.actions.capture(Command.START_NIGHT,requireIdentity=true))).setup()
        ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        val looper=org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        var deadline=System.nanoTime()+30_000_000_000L
        while(!connecting && System.nanoTime()<deadline){looper.idle();Thread.yield()}
        assertTrue(connecting)
        looper.idleFor(java.time.Duration.ofSeconds(91))
        deadline=System.nanoTime()+30_000_000_000L
        while(org.robolectric.Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message.toString() != "The operation timed out. Check the BedJet status before trying again." && System.nanoTime()<deadline){looper.idle();Thread.yield()}
        assertEquals("The operation timed out. Check the BedJet status before trying again.",org.robolectric.Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).message.toString())
        controller.pause().stop().destroy()
        Unit
    }
    @Test fun offDoesNotAddAReplacementConfirmation() = runBlocking {
        val context:Context=RuntimeEnvironment.getApplication();val graph=context.graph
        graph.repository.updateSettings {it.copy(demoMode=true)}
        val controller=Robolectric.buildActivity(PlatformActionActivity::class.java,
            PlatformActionActivity.intent(context,graph.actions.capture(Command.OFF,requireIdentity=true))).setup()
        assertNotEquals("Continue",ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE)?.text?.toString())
        controller.pause().stop().destroy()
        Unit
    }
    @Test fun widgetPreviewKeepsOriginVisibleUntilOutcome() = runBlocking {
        val context:Context=RuntimeEnvironment.getApplication();val graph=context.graph
        graph.clock=Clock.fixed(Instant.parse("2026-10-22T22:30:00Z"),ZoneOffset.UTC)
        graph.repository.updateSettings {it.copy(demoMode=true)}
        val intent=PlatformActionActivity.intent(context,graph.actions.capture(Command.START_NIGHT,requireIdentity=true))
        val controller=Robolectric.buildActivity(PlatformActionActivity::class.java,intent).setup()
        ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("Keep origin open to show the typed command outcome",controller.get().isFinishing)
        controller.pause().stop().destroy()
        Unit
    }
}
