package dev.marketwidget.data

import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote

/**
 * What the widget renders from. Reads are local and cheap: no network, ever, because
 * `provideGlance` and action callbacks have short time budgets.
 *
 * Phase 1 is backed by [FakeMarketData]. Phase 2 swaps in the Room cache.
 */
interface WidgetDataSource {
    /** True while the data is fabricated, so the widget can say so on screen. */
    val isDemo: Boolean

    fun watchlist(): List<String>
    fun quote(symbol: String): Quote?
    fun series(symbol: String, range: ChartRange): PriceSeries?
}

/** Next symbol after [current], wrapping around. Unknown or null [current] gives the first. */
fun nextSymbol(watchlist: List<String>, current: String?): String? {
    if (watchlist.isEmpty()) return null
    val i = watchlist.indexOf(current)
    return if (i < 0) watchlist.first() else watchlist[(i + 1) % watchlist.size]
}

/** The focused symbol to show: the stored one if still on the list, else the first entry. */
fun resolveFocus(watchlist: List<String>, stored: String?): String? =
    stored?.takeIf { it in watchlist } ?: watchlist.firstOrNull()
