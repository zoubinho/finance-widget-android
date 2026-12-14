package dev.marketwidget.data.store

import dev.marketwidget.data.WidgetDataSource
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.FetchFailure
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SeriesPoint
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** Widget colours: follow the phone's dark mode, or force one. */
@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** App-level settings shared by every widget instance. */
@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Chart range of a widget whose range chips were never tapped. */
    val defaultRange: ChartRange = ChartRange.Default,
)

/** The ordered watchlist, shared by every widget instance. */
@Serializable
data class Watchlist(val symbols: List<String>) {
    companion object {
        /** First-run list: one of each symbol convention the spec names. */
        val Default = Watchlist(
            listOf("^GSPC", "^STI", "AAPL", "D05.SI", "0700.HK", "7203.T", "MC.PA", "USDSGD=X", "BTC-USD", "GC=F"),
        )
    }
}

/** A series as stored: parallel arrays keep the JSON small. */
@Serializable
data class StoredSeries(
    val t: List<Long>,
    val c: List<Double>,
    val baseline: Double? = null,
    val fetchedAtMillis: Long,
    /** Session bounds (added in phase 3; absent in older caches). */
    val s0: Long? = null,
    val s1: Long? = null,
) {
    fun toPriceSeries(symbol: String, range: ChartRange) = PriceSeries(
        symbol = symbol,
        range = range,
        points = t.zip(c) { epoch, close -> SeriesPoint(epoch, close) },
        baseline = baseline,
        fetchedAtMillis = fetchedAtMillis,
        sessionStartSec = s0,
        sessionEndSec = s1,
    )

    companion object {
        fun of(series: PriceSeries) = StoredSeries(
            t = series.points.map { it.epochSec },
            c = series.points.map { it.close },
            baseline = series.baseline,
            fetchedAtMillis = series.fetchedAtMillis,
            s0 = series.sessionStartSec,
            s1 = series.sessionEndSec,
        )
    }
}

/** Last quote per symbol and last series per (symbol, range), each with its fetch time. */
@Serializable
data class MarketCache(
    val quotes: Map<String, Quote> = emptyMap(),
    val series: Map<String, StoredSeries> = emptyMap(),
    /** Last failed fetch per (symbol, range) since its last success. Absent in older caches. */
    val failures: Map<String, FetchFailure> = emptyMap(),
) {
    fun withQuotes(fresh: List<Quote>): MarketCache =
        copy(quotes = quotes + fresh.map { it.symbol to mergeQuote(quotes[it.symbol], it) })

    /** Stores non-empty series and clears their recorded failures. */
    fun withSeries(fresh: List<PriceSeries>): MarketCache {
        val stored = fresh.filter { it.points.isNotEmpty() }.associate { key(it.symbol, it.range) to StoredSeries.of(it) }
        return copy(series = series + stored, failures = failures - stored.keys)
    }

    fun withFailure(symbol: String, range: ChartRange, reason: String, atMillis: Long): MarketCache =
        copy(failures = failures + (key(symbol, range) to FetchFailure(reason, atMillis)))

    /** Drop data for symbols no longer on the watchlist. */
    fun retainOnly(symbols: Collection<String>): MarketCache {
        val keep = symbols.toSet()
        return MarketCache(
            quotes = quotes.filterKeys { it in keep },
            series = series.filterKeys { it.substringBeforeLast('|') in keep },
            failures = failures.filterKeys { it.substringBeforeLast('|') in keep },
        )
    }

    companion object {
        fun key(symbol: String, range: ChartRange) = "$symbol|${range.name}"
    }
}

/**
 * New quote over old. A field the new response lacks keeps its old value when it cannot have
 * changed (name, currency, exchange) or when both quotes are from the same trading day (day
 * high/low, volume). Price, previous close and times always come from the new quote.
 */
fun mergeQuote(old: Quote?, new: Quote): Quote {
    if (old == null) return new
    val oldTime = old.marketTimeEpochSec
    val newTime = new.marketTimeEpochSec
    val sameDay = oldTime != null && newTime != null && abs(newTime - oldTime) < 12 * 3600
    return new.copy(
        shortName = new.shortName ?: old.shortName,
        currency = new.currency ?: old.currency,
        exchangeName = new.exchangeName ?: old.exchangeName,
        exchangeTimezone = new.exchangeTimezone ?: old.exchangeTimezone,
        instrumentType = new.instrumentType ?: old.instrumentType,
        fiftyTwoWeekHigh = new.fiftyTwoWeekHigh ?: old.fiftyTwoWeekHigh,
        fiftyTwoWeekLow = new.fiftyTwoWeekLow ?: old.fiftyTwoWeekLow,
        dayHigh = new.dayHigh ?: old.dayHigh.takeIf { sameDay },
        dayLow = new.dayLow ?: old.dayLow.takeIf { sameDay },
        volume = new.volume ?: old.volume.takeIf { sameDay },
    )
}

/** What the widget renders from: a read-only, in-memory view of the store. */
data class CacheSnapshot(val symbols: List<String>, val cache: MarketCache) : WidgetDataSource {
    override fun watchlist(): List<String> = symbols
    override fun quote(symbol: String): Quote? = cache.quotes[symbol]
    override fun series(symbol: String, range: ChartRange): PriceSeries? =
        cache.series[MarketCache.key(symbol, range)]?.toPriceSeries(symbol, range)
    override fun failure(symbol: String, range: ChartRange): FetchFailure? =
        cache.failures[MarketCache.key(symbol, range)]

    companion object {
        val Empty = CacheSnapshot(emptyList(), MarketCache())
    }
}
