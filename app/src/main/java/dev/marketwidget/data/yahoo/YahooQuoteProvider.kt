package dev.marketwidget.data.yahoo

import dev.marketwidget.data.HttpStatusException
import dev.marketwidget.data.MarketDataException
import dev.marketwidget.data.QuoteProvider
import dev.marketwidget.data.RateLimitedException
import dev.marketwidget.data.SymbolNotFoundException
import dev.marketwidget.data.http.HttpGet
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.Quote
import dev.marketwidget.model.QuoteWithSeries
import dev.marketwidget.model.SymbolMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

/**
 * Yahoo Finance's unofficial endpoints, as fixed in the spec. Personal use only; they can break,
 * and [QuoteProvider] is the escape hatch to a paid provider.
 */
class YahooQuoteProvider(
    private val http: HttpGet,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxParallel: Int = 4,
) : QuoteProvider {

    /** After spark fails for a reason other than 429, skip it until this time (epoch ms). */
    @Volatile private var sparkOffUntil = 0L

    /** How the last list refresh got its quotes, for the status line. */
    @Volatile var lastListSource: String = "none yet"
        private set

    override suspend fun quote(symbol: String, range: ChartRange): QuoteWithSeries {
        val url = "$QUERY1/v8/finance/chart/${enc(symbol)}" +
            "?range=${range.yahooRange}&interval=${range.yahooInterval}&includePrePost=false"
        val r = http.get(url)
        when {
            r.code == 429 -> throw RateLimitedException(r.retryAfterSec)
            r.code in 200..299 -> return YahooParser.chart(r.body, symbol, range, clock())
            r.code == 400 || r.code == 404 ->
                throw YahooParser.chartErrorOrNull(r.body, symbol) ?: SymbolNotFoundException(symbol, "HTTP ${r.code}")
            else -> throw HttpStatusException(r.code, "chart $symbol")
        }
    }

    override suspend fun quotes(symbols: List<String>): List<Quote> = listQuotes(symbols).map { it.quote }

    /**
     * Quotes for the list rows, plus the 1D series that comes with them. Spark first (one request
     * for up to 20 symbols); symbols it does not return are fetched one by one with the chart
     * endpoint, [maxParallel] at a time. 429 is never answered with more requests.
     */
    suspend fun listQuotes(symbols: List<String>): List<QuoteWithSeries> {
        if (symbols.isEmpty()) return emptyList()
        val found = LinkedHashMap<String, QuoteWithSeries>()
        var sparkNote: String
        if (clock() >= sparkOffUntil) {
            try {
                for (chunk in symbols.chunked(SPARK_MAX_SYMBOLS)) {
                    sparkQuotes(chunk).forEach { found[it.quote.symbol] = it }
                }
                sparkNote = "spark"
            } catch (e: RateLimitedException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sparkOffUntil = clock() + SPARK_RETRY_AFTER_MS
                sparkNote = "spark failed (${e.message}), per-symbol chart"
            }
        } else {
            sparkNote = "per-symbol chart (spark off)"
        }
        val missing = symbols.filter { it !in found }
        if (missing.isNotEmpty()) {
            chartQuotes(missing).forEach { found[it.quote.symbol] = it }
            if (sparkNote == "spark") sparkNote = "spark + chart for ${missing.size}"
        }
        lastListSource = sparkNote
        return symbols.mapNotNull { found[it] }
    }

    /** Spark only, no fallback. Public for the endpoint check. */
    suspend fun sparkQuotes(symbols: List<String>): List<QuoteWithSeries> {
        val url = "$QUERY1/v7/finance/spark?symbols=${symbols.joinToString(",") { enc(it) }}" +
            "&range=${ChartRange.D1.yahooRange}&interval=${ChartRange.D1.yahooInterval}"
        val r = http.get(url)
        if (r.code == 429) throw RateLimitedException(r.retryAfterSec)
        if (r.code !in 200..299) throw HttpStatusException(r.code, "spark")
        val requested = symbols.toSet()
        return YahooParser.spark(r.body, clock()).filter { it.quote.symbol in requested }
    }

    /**
     * Per-symbol chart calls, at most [maxParallel] at once. A symbol that fails is left out. If
     * every symbol fails, the first error is thrown so the caller can report it. After a 429 no
     * further requests are started.
     */
    private suspend fun chartQuotes(symbols: List<String>): List<QuoteWithSeries> = coroutineScope {
        val gate = Semaphore(maxParallel)
        val rateLimited = AtomicReference<RateLimitedException?>(null)
        val firstError = AtomicReference<Exception?>(null)
        val results = symbols.map { symbol ->
            async {
                gate.withPermit {
                    if (rateLimited.get() != null) return@withPermit null
                    try {
                        quote(symbol, ChartRange.D1)
                    } catch (e: RateLimitedException) {
                        rateLimited.compareAndSet(null, e); null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        firstError.compareAndSet(null, e); null
                    }
                }
            }
        }.awaitAll().filterNotNull()
        if (results.isEmpty()) {
            rateLimited.get()?.let { throw it }
            firstError.get()?.let { throw it }
        }
        results
    }

    override suspend fun search(query: String): List<SymbolMatch> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val url = "$QUERY2/v1/finance/search?q=${enc(q)}&quotesCount=10&newsCount=0"
        val r = http.get(url)
        if (r.code == 429) throw RateLimitedException(r.retryAfterSec)
        if (r.code !in 200..299) throw HttpStatusException(r.code, "search")
        return YahooParser.search(r.body)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        const val QUERY1 = "https://query1.finance.yahoo.com"
        const val QUERY2 = "https://query2.finance.yahoo.com"
        private const val SPARK_MAX_SYMBOLS = 20
        private const val SPARK_RETRY_AFTER_MS = 6 * 60 * 60 * 1000L

        /** Human-readable reason for the status line. */
        fun describe(e: Throwable): String = when (e) {
            is MarketDataException -> e.message.orEmpty()
            is java.net.UnknownHostException -> "Offline (cannot resolve ${e.message})"
            is java.io.IOException -> "Network error: ${e.javaClass.simpleName} ${e.message.orEmpty()}".trim()
            else -> "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
        }
    }
}
