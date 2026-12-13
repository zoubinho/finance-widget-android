package dev.marketwidget.data.yahoo

import dev.marketwidget.data.BadResponseException
import dev.marketwidget.data.SymbolNotFoundException
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.QuoteWithSeries
import dev.marketwidget.model.SeriesPoint
import dev.marketwidget.model.SymbolMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Parses Yahoo Finance JSON field by field from the JSON tree rather than into strict classes:
 * a missing or oddly typed field becomes null (rendered "—") instead of failing the whole quote.
 */
object YahooParser {

    /** `/v8/finance/chart/{symbol}`. [symbol] is the symbol as requested, used as the cache key. */
    fun chart(body: String, symbol: String, range: ChartRange, fetchedAtMillis: Long): QuoteWithSeries {
        val chart = root(body)["chart"].obj() ?: throw BadResponseException("no 'chart' object")
        val result = chart["result"].arr()?.firstOrNull().obj()
            ?: throw chartError(chart, symbol)
        return chartResult(result, symbol, range, fetchedAtMillis)
    }

    /** Error body of a failed chart call (Yahoo answers 404 with `chart.error` for unknown symbols). */
    fun chartErrorOrNull(body: String, symbol: String): Exception? {
        val chart = runCatching { root(body)["chart"].obj() }.getOrNull() ?: return null
        if (chart["error"].obj() == null) return null
        return chartError(chart, symbol)
    }

    private fun chartError(chart: JsonObject, symbol: String): Exception {
        val error = chart["error"].obj()
        val code = error?.get("code").str()
        val description = error?.get("description").str()
        return if (error != null && (code == null || code.equals("Not Found", ignoreCase = true))) {
            SymbolNotFoundException(symbol, description)
        } else {
            BadResponseException(description ?: code ?: "empty chart result")
        }
    }

    /** One element of `chart.result` (the same shape appears inside spark responses). */
    internal fun chartResult(result: JsonObject, symbol: String, range: ChartRange, fetchedAtMillis: Long): QuoteWithSeries {
        val meta = result["meta"].obj() ?: JsonObject(emptyMap())
        // For a 1d range, chartPreviousClose is yesterday's close. For longer ranges it is the
        // close before the window starts, so it must not be used as the day's reference.
        val previousClose = if (range == ChartRange.D1) {
            meta["previousClose"].dbl() ?: meta["chartPreviousClose"].dbl()
        } else {
            meta["previousClose"].dbl()
        }
        val quote = Quote(
            symbol = symbol,
            shortName = meta["shortName"].str() ?: meta["longName"].str(),
            price = meta["regularMarketPrice"].dbl(),
            previousClose = previousClose,
            currency = meta["currency"].str(),
            exchangeName = meta["fullExchangeName"].str() ?: meta["exchangeName"].str(),
            exchangeTimezone = meta["exchangeTimezoneName"].str(),
            instrumentType = meta["instrumentType"].str(),
            marketTimeEpochSec = meta["regularMarketTime"].lng(),
            dayHigh = meta["regularMarketDayHigh"].dbl(),
            dayLow = meta["regularMarketDayLow"].dbl(),
            fiftyTwoWeekHigh = meta["fiftyTwoWeekHigh"].dbl(),
            fiftyTwoWeekLow = meta["fiftyTwoWeekLow"].dbl(),
            volume = meta["regularMarketVolume"].lng(),
            fetchedAtMillis = fetchedAtMillis,
        )
        val times = result["timestamp"].arr().orEmpty()
        val closes = result["indicators"].obj()?.get("quote").arr()?.firstOrNull().obj()?.get("close").arr().orEmpty()
        // Drop null closes (halts, gaps, the bar still forming).
        val points = times.zip(closes).mapNotNull { (t, c) ->
            val epoch = t.lng() ?: return@mapNotNull null
            val close = c.dbl() ?: return@mapNotNull null
            SeriesPoint(epoch, close)
        }
        val session = if (range == ChartRange.D1) session(meta, points) else null
        val series = PriceSeries(
            symbol = symbol,
            range = range,
            points = points,
            baseline = if (range == ChartRange.D1) previousClose else null,
            fetchedAtMillis = fetchedAtMillis,
            sessionStartSec = session?.first,
            sessionEndSec = session?.second,
        )
        return QuoteWithSeries(quote, series)
    }

    /**
     * Session bounds for 1D points: `tradingPeriods` (the day the data covers), else
     * `currentTradingPeriod.regular`. On a weekend the latter is the next session, so bounds are
     * used only if the points fall inside them.
     */
    private fun session(meta: JsonObject, points: List<SeriesPoint>): Pair<Long, Long>? {
        val first = points.firstOrNull()?.epochSec ?: return null
        val last = points.last().epochSec
        val periods = meta["tradingPeriods"].arr()?.flatMap { it.arr().orEmpty() }?.mapNotNull { it.obj() }.orEmpty()
        val candidates = listOfNotNull(
            periods.firstOrNull()?.get("start").lng()?.let { s -> periods.last()["end"].lng()?.let { e -> s to e } },
            meta["currentTradingPeriod"].obj()?.get("regular").obj()?.let { r ->
                r["start"].lng()?.let { s -> r["end"].lng()?.let { e -> s to e } }
            },
        )
        // A few minutes of slack: the closing print can be stamped just after the session end.
        return candidates.firstOrNull { (s, e) -> e > s && first >= s - 60 && last <= e + 600 }
    }

    /**
     * `/v7/finance/spark?symbols=…`: `spark.result[] = { symbol, response: [ <chart result> ] }`.
     * Returns the quotes it could read; throws if the body is not a spark response at all, so the
     * caller falls back to per-symbol chart calls.
     */
    fun spark(body: String, fetchedAtMillis: Long): List<QuoteWithSeries> {
        val spark = root(body)["spark"].obj() ?: throw BadResponseException("no 'spark' object")
        val results = spark["result"].arr()
            ?: throw BadResponseException(spark["error"].obj()?.get("description").str() ?: "no spark results")
        return results.mapNotNull { item ->
            val obj = item.obj() ?: return@mapNotNull null
            val symbol = obj["symbol"].str() ?: return@mapNotNull null
            val response = obj["response"].arr()?.firstOrNull().obj() ?: return@mapNotNull null
            chartResult(response, symbol, ChartRange.D1, fetchedAtMillis)
        }
    }

    /** `/v1/finance/search`: `quotes[]`. Entries without a symbol (private companies, news) are skipped. */
    fun search(body: String): List<SymbolMatch> {
        val quotes = root(body)["quotes"].arr() ?: throw BadResponseException("no 'quotes' array")
        return quotes.mapNotNull { item ->
            val q = item.obj() ?: return@mapNotNull null
            val symbol = q["symbol"].str()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SymbolMatch(
                symbol = symbol,
                name = q["longname"].str() ?: q["shortname"].str(),
                exchange = q["exchDisp"].str() ?: q["exchange"].str(),
                type = q["typeDisp"].str() ?: q["quoteType"].str(),
            )
        }
    }

    // ---- tolerant JSON access ----

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun root(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body) }.getOrNull().obj()
            ?: throw BadResponseException("not a JSON object: ${body.take(80)}")

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonElement?.dbl(): Double? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    private fun JsonElement?.lng(): Long? =
        (this as? JsonPrimitive)?.takeIf { !it.isString }?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
}
