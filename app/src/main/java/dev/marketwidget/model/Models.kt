package dev.marketwidget.model

import kotlinx.serialization.Serializable

/** Chart ranges offered by the focus panel, with the Yahoo range/interval pairs fixed in the spec. */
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
 * return a field leaves it null and the UI renders "—". Stored in the cache as JSON, so new
 * fields need a default.
 */
@Serializable
data class Quote(
    val symbol: String,
    val shortName: String? = null,
    val price: Double? = null,
    val previousClose: Double? = null,
    val currency: String? = null,
    val exchangeName: String? = null,
    val exchangeTimezone: String? = null,
    /** Yahoo's `instrumentType`: EQUITY, INDEX, CURRENCY, CRYPTOCURRENCY, FUTURE, ETF… */
    val instrumentType: String? = null,
    /** When the exchange last printed this price (Yahoo `regularMarketTime`), epoch seconds. */
    val marketTimeEpochSec: Long? = null,
    val dayHigh: Double? = null,
    val dayLow: Double? = null,
    val fiftyTwoWeekHigh: Double? = null,
    val fiftyTwoWeekLow: Double? = null,
    val volume: Long? = null,
    /** When this device fetched it. */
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

    /** The time the price refers to: the exchange's print time, else the fetch time. */
    val asOfMillis: Long
        get() = marketTimeEpochSec?.times(1000) ?: fetchedAtMillis
}

data class SeriesPoint(val epochSec: Long, val close: Double)

data class PriceSeries(
    val symbol: String,
    val range: ChartRange,
    val points: List<SeriesPoint>,
    /** Reference line for the 1D chart (previous close). Null for other ranges. */
    val baseline: Double?,
    val fetchedAtMillis: Long,
    /**
     * The trading session the 1D points belong to, epoch seconds, so the chart can place them on
     * a time axis (a chart at 11:00 stops part-way). Null when unknown or for other ranges.
     */
    val sessionStartSec: Long? = null,
    val sessionEndSec: Long? = null,
)

data class QuoteWithSeries(val quote: Quote, val series: PriceSeries)

/**
 * The last failed fetch of one (symbol, range), kept until that series next arrives. The widget
 * shows [reason] where the chart would be, rather than a bare "no data".
 */
@Serializable
data class FetchFailure(val reason: String, val atMillis: Long)

data class SymbolMatch(
    val symbol: String,
    val name: String?,
    val exchange: String?,
    val type: String?,
)
