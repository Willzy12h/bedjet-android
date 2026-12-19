package io.github.willzy12h.nocturne.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicInteger

// Robolectric gives each test a fresh data directory, but Glance can keep its
// process-wide DataStore by numeric widget ID. Never inherit the last test's files.
private val nextPlacement = AtomicInteger(1000)

internal fun bindFeedbackWidget(context: Context, info: AppWidgetProviderInfo): GlanceId {
    val placement = nextPlacement.incrementAndGet()
    shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(placement, info)
    return GlanceAppWidgetManager(context).getGlanceIdBy(placement)
}
