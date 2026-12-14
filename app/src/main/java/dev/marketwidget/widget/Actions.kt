package dev.marketwidget.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.state.updateAppWidgetState
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.nextSymbol
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange
import dev.marketwidget.work.RefreshScheduler

/*
 * Tap handlers. Each one writes per-widget state, re-renders from the cache straight away so the
 * switch is instant, then enqueues an expedited RefreshFocusWorker for fresh data. No network
 * here: callbacks have a short time budget.
 */

/** List row tapped: focus that symbol, in place. */
class SelectSymbolAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val symbol = parameters[WidgetParams.Symbol] ?: return
        val default = MarketRepository.get(context).settings().defaultRange
        var range = default
        updateAppWidgetState(context, glanceId) {
            it[WidgetKeys.FocusedSymbol] = symbol
            it.remove(WidgetKeys.Probe)
            range = it.rangeOr(default)
        }
        MarketWidget().update(context, glanceId)
        RefreshScheduler.refreshFocus(context, symbol, range)
    }
}

/** Range chip tapped: switch the chart range, in place. */
class SetRangeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val range = ChartRange.fromKey(parameters[WidgetParams.Range])
        val watchlist = MarketRepository.get(context).watchlist()
        var symbol: String? = null
        updateAppWidgetState(context, glanceId) {
            it[WidgetKeys.Range] = range.name
            it.remove(WidgetKeys.Probe)
            symbol = resolveFocus(watchlist, it[WidgetKeys.FocusedSymbol])
        }
        MarketWidget().update(context, glanceId)
        symbol?.let { RefreshScheduler.refreshFocus(context, it, range) }
    }
}

/** Small layout tapped: move focus to the next symbol on the watchlist, wrapping around. */
class CycleSymbolAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val repo = MarketRepository.get(context)
        val watchlist = repo.watchlist()
        val default = repo.settings().defaultRange
        var next: String? = null
        var range = default
        updateAppWidgetState(context, glanceId) { prefs ->
            val current = resolveFocus(watchlist, prefs[WidgetKeys.FocusedSymbol])
            next = nextSymbol(watchlist, current)
            next?.let { prefs[WidgetKeys.FocusedSymbol] = it }
            prefs.remove(WidgetKeys.Probe)
            range = prefs.rangeOr(default)
        }
        MarketWidget().update(context, glanceId)
        next?.let { RefreshScheduler.refreshFocus(context, it, range) }
    }
}

/** Chart tapped: mark the data point under that tap zone, or clear the mark on a second tap. No network. */
class ProbeChartAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val strip = parameters[WidgetParams.Strip] ?: return
        val repo = MarketRepository.get(context)
        val watchlist = repo.watchlist()
        val default = repo.settings().defaultRange
        updateAppWidgetState(context, glanceId) { prefs ->
            val symbol = resolveFocus(watchlist, prefs[WidgetKeys.FocusedSymbol]) ?: return@updateAppWidgetState
            val probe = ChartProbe.afterTap(
                ChartProbe.decode(prefs[WidgetKeys.Probe]), strip, symbol, prefs.rangeOr(default), System.currentTimeMillis(),
            )
            if (probe == null) prefs.remove(WidgetKeys.Probe) else prefs[WidgetKeys.Probe] = probe.encode()
        }
        MarketWidget().update(context, glanceId)
    }
}
