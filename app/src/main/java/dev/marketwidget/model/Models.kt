package dev.marketwidget.model

/**
 * Chart ranges offered by the focus panel. The Yahoo range/interval pairs are the ones fixed
 * in the spec; they are unused until the data phase.
 */
enum class ChartRange(val label: String, val yahooRange: String, val yahooInterval: String) {
    D1("1D", "1d", "5m"),
    D5("5D", "5d", "15m"),
    M1("1M", "1mo", "1d"),
    Y1("1Y", "1y", "1d");

    companion object {
        val Default = D1

        /** Unknown or missing keys fall back to [Default] so stale widget state never crashes. */
        fun fromKey(key: String?): ChartRange = entries.firstOrNull { it.name == key } ?: Default
    }
}

/**
 * Last known quote for one instrument. Every market field is nullable: a provider that does not
 * return a field leaves it null and the UI renders "—".
 */
data class Quote(
    val symbol: String,
    val shortName: String?,
    val price: Double?,
    val previousClose: Double?,
    val currency: String?,
    val exchangeName: String?,
    val exchangeTimezone: String?,
    val marketTimeEpochSec: Long?,
    val dayHigh: Double?,
    val dayLow: Double?,
    val fiftyTwoWeekHigh: Double?,
    val fiftyTwoWeekLow: Double?,
    val volume: Long?,
    val fetchedAtMillis: Long,
) {
    val change: Double?
        get() = if (price != null && previousClose != null) price - previousClose else null

    val changePercent: Double?
        get() {
            val c = change ?: return null
            val base = previousClose ?: return null
            return if (base == 0.0) null else c / base * 100.0
        }
}

data class SeriesPoint(val epochSec: Long, val close: Double)

data class PriceSeries(
    val symbol: String,
    val range: ChartRange,
    val points: List<SeriesPoint>,
    /** Reference line for the 1D chart (previous close). Null for other ranges. */
    val baseline: Double?,
    val fetchedAtMillis: Long,
)

data class QuoteWithSeries(val quote: Quote, val series: PriceSeries)

data class SymbolMatch(
    val symbol: String,
    val name: String?,
    val exchange: String?,
    val type: String?,
)
