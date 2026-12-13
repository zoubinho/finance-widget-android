package dev.marketwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.work.RefreshScheduler

class MarketWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(WidgetLayout.sizes)

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Local reads only (the cache file), never the network.
        val repo = MarketRepository.get(context)
        val initial = repo.snapshot()
        val initialSettings = repo.settings()
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent {
            // Re-renders by itself when a worker writes the cache, or the theme changes, while
            // this session is alive.
            val snapshot by repo.snapshots.collectAsState(initial)
            val settings by repo.settings.collectAsState(initialSettings)
            val prefs = currentState<Preferences>()
            val model = WidgetModel.build(
                source = snapshot,
                storedFocus = prefs[WidgetKeys.FocusedSymbol],
                range = prefs.rangeOr(settings.defaultRange),
            )
            val colors = WidgetTheme.colorsFor(settings.theme)
            CompositionLocalProvider(
                LocalMarketPalette provides MarketPalette.of(settings.theme),
                LocalAppWidgetId provides appWidgetId,
            ) {
                if (colors == null) {
                    GlanceTheme { MarketWidgetContent(model) }
                } else {
                    GlanceTheme(colors = colors) { MarketWidgetContent(model) }
                }
            }
        }
    }
}

class MarketWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MarketWidget()

    /** Widget placed, device booted, or app updated: make sure refresh is scheduled and run one now. */
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        RefreshScheduler.ensurePeriodic(context)
        RefreshScheduler.refreshAll(context, force = false)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        RefreshScheduler.cancelAll(context)
    }
}
