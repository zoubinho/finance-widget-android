package dev.marketwidget.widget

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import dev.marketwidget.data.FakeMarketData
import dev.marketwidget.data.WidgetDataSource
import dev.marketwidget.model.ChartRange

class MarketWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(WidgetLayout.sizes)

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val prefs = currentState<Preferences>()
            val model = WidgetModel.build(
                source = dataSource,
                storedFocus = prefs[WidgetKeys.FocusedSymbol],
                range = ChartRange.fromKey(prefs[WidgetKeys.Range]),
            )
            GlanceTheme {
                MarketWidgetContent(model)
            }
        }
    }

    companion object {
        /** Phase 1: fake data. Phase 2: the Room-backed cache. */
        val dataSource: WidgetDataSource = FakeMarketData
    }
}

class MarketWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MarketWidget()
}
