package dev.marketwidget.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import dev.marketwidget.data.nextSymbol
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange

/*
 * Tap handlers. Each one writes per-widget state and re-renders from local data straight away,
 * so the switch is instant. No network here: callbacks have a short time budget.
 * Phase 2 adds: enqueue an expedited RefreshFocusWorker for (symbol, range) after the update.
 */

/** List row tapped: focus that symbol, in place. */
class SelectSymbolAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val symbol = parameters[WidgetParams.Symbol] ?: return
        updateAppWidgetState(context, glanceId) { it[WidgetKeys.FocusedSymbol] = symbol }
        MarketWidget().update(context, glanceId)
    }
}

/** Range chip tapped: switch the chart range, in place. */
class SetRangeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val range = ChartRange.fromKey(parameters[WidgetParams.Range])
        updateAppWidgetState(context, glanceId) { it[WidgetKeys.Range] = range.name }
        MarketWidget().update(context, glanceId)
    }
}

/** Small layout tapped: move focus to the next symbol on the watchlist, wrapping around. */
class CycleSymbolAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val watchlist = MarketWidget.dataSource.watchlist()
        updateAppWidgetState(context, glanceId) { prefs ->
            val current = resolveFocus(watchlist, prefs[WidgetKeys.FocusedSymbol])
            nextSymbol(watchlist, current)?.let { prefs[WidgetKeys.FocusedSymbol] = it }
        }
        MarketWidget().update(context, glanceId)
    }
}
