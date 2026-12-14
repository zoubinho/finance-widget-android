package dev.marketwidget.widget

import dev.marketwidget.data.MarketHours
import dev.marketwidget.data.WidgetDataSource
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.FetchFailure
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
    /** Focused quote older than 30 min while its market trades: the panel is greyed out. */
    val stale: Boolean = false,
    /** Why [series] / [sparkline] is missing, when its last fetch failed. */
    val seriesFailure: FetchFailure? = null,
    val sparklineFailure: FetchFailure? = null,
    /** The chart point tapped on this widget, if it is for this symbol and range and still fresh. */
    val probe: ChartProbe? = null,
) {
    /**
     * Whether this widget should ask for its focused chart: it shows a series it has no data for,
     * and has not just failed to get it (a failure is retried after [RETRY_AFTER_FAILURE_MS], or
     * at once by tapping the chip). Covers every way a widget can land on an uncached range: a
     * chip tap whose job was held back, the app's default range, a pruned cache, a new widget.
     */
    fun needsFetch(nowMillis: Long): Boolean {
        if (focusedSymbol == null) return false
        fun missing(s: PriceSeries?, f: FetchFailure?) =
            s == null && (f == null || nowMillis - f.atMillis >= RETRY_AFTER_FAILURE_MS)
        return missing(series, seriesFailure) || missing(sparkline, sparklineFailure)
    }

    /** Exchange time of the focused price (fetch time if the provider gave none). */
    val asOfMillis: Long? get() = focused?.asOfMillis

    companion object {
        fun build(
            source: WidgetDataSource,
            storedFocus: String?,
            range: ChartRange,
            nowMillis: Long = System.currentTimeMillis(),
            storedProbe: ChartProbe? = null,
        ): WidgetModel {
            val watchlist = source.watchlist()
            val focus = resolveFocus(watchlist, storedFocus)
            val focused = focus?.let(source::quote)
            return WidgetModel(
                rows = watchlist.map { WatchRow(it, source.quote(it)) },
                focusedSymbol = focus,
                focused = focused,
                range = range,
                series = focus?.let { source.series(it, range) },
                sparkline = focus?.let { source.series(it, ChartRange.D1) },
                stale = focus != null && MarketHours.isStale(focus, focused, nowMillis),
                seriesFailure = focus?.let { source.failure(it, range) },
                sparklineFailure = focus?.let { source.failure(it, ChartRange.D1) },
                probe = storedProbe?.takeIf { it.isFor(focus, range, nowMillis) },
            )
        }

        const val RETRY_AFTER_FAILURE_MS = 5 * 60_000L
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
