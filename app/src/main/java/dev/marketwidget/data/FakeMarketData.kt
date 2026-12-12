package dev.marketwidget.data

import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.QuoteWithSeries
import dev.marketwidget.model.SeriesPoint
import dev.marketwidget.model.SymbolMatch
import kotlin.math.abs
import kotlin.random.Random

/**
 * Hard-coded demo data for the phase 1 interaction spike. Prices are invented, not market data.
 * Series are deterministic per (symbol, range) so the same chip always draws the same chart.
 */
object FakeMarketData : WidgetDataSource, QuoteProvider {

    private class Instrument(
        val symbol: String,
        val name: String,
        val price: Double,
        val previousClose: Double,
        val currency: String,
        val exchange: String,
        val timezone: String,
        val volume: Long?,
    )

    private val instruments = listOf(
        Instrument("^GSPC", "S&P 500", 6812.40, 6790.12, "USD", "SNP", "America/New_York", 2_930_000_000),
        Instrument("AAPL", "Apple Inc.", 261.35, 258.90, "USD", "NMS", "America/New_York", 48_200_000),
        Instrument("D05.SI", "DBS Group Holdings Ltd", 55.12, 55.40, "SGD", "SES", "Asia/Singapore", 3_410_000),
        Instrument("0700.HK", "Tencent Holdings Limited", 612.50, 605.00, "HKD", "HKG", "Asia/Hong_Kong", 15_800_000),
        Instrument("MC.PA", "LVMH Moët Hennessy Louis Vuitton", 642.30, 650.80, "EUR", "PAR", "Europe/Paris", 412_000),
        Instrument("BTC-USD", "Bitcoin USD", 97_420.15, 95_880.00, "USD", "CCC", "UTC", null),
    )

    private val bySymbol = instruments.associateBy { it.symbol }
    private val createdAt = System.currentTimeMillis()

    private val seriesCache: Map<Pair<String, ChartRange>, PriceSeries> =
        instruments.flatMap { inst -> ChartRange.entries.map { r -> (inst.symbol to r) to generate(inst, r) } }
            .toMap()

    private val quotes: Map<String, Quote> = instruments.associate { inst ->
        val day = seriesCache.getValue(inst.symbol to ChartRange.D1).points.map { it.close }
        val year = seriesCache.getValue(inst.symbol to ChartRange.Y1).points.map { it.close }
        inst.symbol to Quote(
            symbol = inst.symbol,
            shortName = inst.name,
            price = inst.price,
            previousClose = inst.previousClose,
            currency = inst.currency,
            exchangeName = inst.exchange,
            exchangeTimezone = inst.timezone,
            marketTimeEpochSec = createdAt / 1000,
            dayHigh = day.max(),
            dayLow = day.min(),
            fiftyTwoWeekHigh = maxOf(year.max(), day.max()),
            fiftyTwoWeekLow = minOf(year.min(), day.min()),
            volume = inst.volume,
            fetchedAtMillis = createdAt,
        )
    }

    // ---- WidgetDataSource ----

    override val isDemo: Boolean = true

    override fun watchlist(): List<String> = instruments.map { it.symbol }

    override fun quote(symbol: String): Quote? = quotes[symbol]

    override fun series(symbol: String, range: ChartRange): PriceSeries? = seriesCache[symbol to range]

    // ---- QuoteProvider (unused by the widget; here to prove the seam) ----

    override suspend fun quote(symbol: String, range: ChartRange): QuoteWithSeries {
        val q = quotes[symbol] ?: error("Unknown demo symbol $symbol")
        return QuoteWithSeries(q, seriesCache.getValue(symbol to range))
    }

    override suspend fun quotes(symbols: List<String>): List<Quote> = symbols.mapNotNull { quotes[it] }

    override suspend fun search(query: String): List<SymbolMatch> = instruments
        .filter { it.symbol.contains(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true) }
        .map { SymbolMatch(it.symbol, it.name, it.exchange, null) }

    // ---- generation ----

    private fun generate(inst: Instrument, range: ChartRange): PriceSeries {
        val (count, stepSec) = when (range) {
            ChartRange.D1 -> 78 to 300L      // 6.5 h of 5-minute bars
            ChartRange.D5 -> 130 to 900L     // 5 x 26 bars of 15 min
            ChartRange.M1 -> 22 to 86_400L   // trading days
            ChartRange.Y1 -> 252 to 86_400L
        }
        val rnd = Random(inst.symbol.hashCode() * 31 + range.ordinal)
        val end = inst.price
        val start = when (range) {
            ChartRange.D1 -> inst.previousClose * (1 + rnd.nextDouble(-0.002, 0.002))
            ChartRange.D5 -> end / (1 + rnd.nextDouble(-0.03, 0.03))
            ChartRange.M1 -> end / (1 + rnd.nextDouble(-0.07, 0.07))
            ChartRange.Y1 -> end / (1 + rnd.nextDouble(-0.25, 0.35))
        }

        // Random walk pinned to 0 at both ends (a Brownian bridge), then laid over the start->end trend.
        val walk = DoubleArray(count)
        for (i in 1 until count) walk[i] = walk[i - 1] + rnd.nextDouble(-1.0, 1.0)
        val last = walk[count - 1]
        for (i in 0 until count) walk[i] -= last * i / (count - 1)
        val maxAbs = walk.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        val amplitude = abs(end - start) * 0.5 + end * 0.004

        val firstEpoch = createdAt / 1000 - stepSec * (count - 1)
        val points = (0 until count).map { i ->
            val trend = start + (end - start) * i / (count - 1)
            SeriesPoint(firstEpoch + stepSec * i, trend + walk[i] / maxAbs * amplitude)
        }
        return PriceSeries(
            symbol = inst.symbol,
            range = range,
            points = points,
            baseline = if (range == ChartRange.D1) inst.previousClose else null,
            fetchedAtMillis = createdAt,
        )
    }
}
