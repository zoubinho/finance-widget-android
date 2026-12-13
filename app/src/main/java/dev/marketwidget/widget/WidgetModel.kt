package dev.marketwidget.widget

import dev.marketwidget.data.WidgetDataSource
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote

data class WatchRow(val symbol: String, val quote: Quote?)

/** Everything one render needs, read from local data only. */
data class WidgetModel(
    val rows: List<WatchRow>,
    val focusedSymbol: String?,
    val focused: Quote?,
    val range: ChartRange,
    val series: PriceSeries?,
    /** Always 1D: the small layout shows a sparkline regardless of the selected range. */
    val sparkline: PriceSeries?,
) {
    /** Exchange time of the focused price (fetch time if the provider gave none). */
    val asOfMillis: Long? get() = focused?.asOfMillis

    companion object {
        fun build(source: WidgetDataSource, storedFocus: String?, range: ChartRange): WidgetModel {
            val watchlist = source.watchlist()
            val focus = resolveFocus(watchlist, storedFocus)
            return WidgetModel(
                rows = watchlist.map { WatchRow(it, source.quote(it)) },
                focusedSymbol = focus,
                focused = focus?.let(source::quote),
                range = range,
                series = focus?.let { source.series(it, range) },
                sparkline = focus?.let { source.series(it, ChartRange.D1) },
            )
        }
    }
}

/**
 * Direction used to colour the chart line: 1D follows the sign of the day's change against the
 * previous close; other ranges compare the last point with the first.
 */
fun PriceSeries.isUp(quote: Quote?): Boolean {
    if (range == ChartRange.D1) {
        val change = quote?.change
        if (change != null) return change >= 0
    }
    val first = points.firstOrNull()?.close ?: return true
    val last = points.lastOrNull()?.close ?: return true
    return last >= first
}
