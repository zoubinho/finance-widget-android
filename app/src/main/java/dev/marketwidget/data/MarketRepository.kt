package dev.marketwidget.data

import android.content.Context
import android.util.Log
import dev.marketwidget.BuildConfig
import dev.marketwidget.data.http.HttpGet
import dev.marketwidget.data.http.RecordingHttp
import dev.marketwidget.data.http.UrlConnectionHttp
import dev.marketwidget.data.store.AppSettings
import dev.marketwidget.data.store.CacheSnapshot
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.data.store.MarketStore
import dev.marketwidget.data.yahoo.YahooQuoteProvider
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SymbolMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.IOException

/**
 * The one place that talks to both the network and the cache. Workers and the app screen call
 * it; the widget only reads [snapshots].
 */
class MarketRepository private constructor(context: Context) {
    private val store = MarketStore(context)
    val status = RefreshStatus(context)
    val provider: YahooQuoteProvider = YahooQuoteProvider(httpFor(context))
    private val clock: () -> Long = System::currentTimeMillis

    val snapshots: Flow<CacheSnapshot> get() = store.snapshots

    suspend fun snapshot(): CacheSnapshot = store.snapshot()

    suspend fun watchlist(): List<String> = store.watchlist()

    val settings: Flow<AppSettings> get() = store.settings

    suspend fun settings(): AppSettings = store.settings.first()

    suspend fun setTheme(mode: ThemeMode) = store.updateSettings { it.copy(theme = mode) }

    suspend fun setDefaultRange(range: ChartRange) = store.updateSettings { it.copy(defaultRange = range) }

    // ---- watchlist edits (the app screen) ----

    val watchlistFlow: Flow<List<String>> get() = store.watchlistFlow

    suspend fun addSymbol(symbol: String): AddResult {
        var result = AddResult.INVALID
        store.updateWatchlist { list -> WatchlistEdits.add(list, symbol).also { result = it.second }.first }
        return result
    }

    /** Removes [symbol]; returns where it was, for undo (-1 if it was not there). */
    suspend fun removeSymbol(symbol: String): Int {
        var index = -1
        store.updateWatchlist { list -> index = list.indexOf(symbol); WatchlistEdits.remove(list, symbol) }
        return index
    }

    suspend fun restoreSymbol(symbol: String, index: Int) {
        store.updateWatchlist { WatchlistEdits.insert(it, symbol, index) }
    }

    /** Store a dragged order; ignored if the list changed underneath. Returns the stored list. */
    suspend fun reorder(wanted: List<String>): List<String> =
        store.updateWatchlist { WatchlistEdits.reorder(it, wanted) }

    /** Drop cached quotes and series of symbols no longer on the watchlist. */
    suspend fun pruneCache() {
        val keep = store.watchlist()
        store.updateCache { it.retainOnly(keep) }
    }

    // ---- search and look-up (the app screen) ----

    /** Yahoo symbol search. Throws on failure; [RateLimitedException] while backing off after a 429. */
    suspend fun search(query: String): List<SymbolMatch> {
        val now = clock()
        if (status.isRateLimited(now)) throw RateLimitedException((status.rateLimitedUntil - now) / 1000)
        return try {
            provider.search(query)
        } catch (e: RateLimitedException) {
            status.onRateLimited(clock(), e.retryAfterSec)
            throw e
        }
    }

    sealed interface LookUp {
        data class Found(val quote: Quote) : LookUp
        data object NotFound : LookUp
        /** Could not ask Yahoo (offline, 429, server error): the symbol may still be fine. */
        data class Unverified(val reason: String) : LookUp
    }

    /** Check a typed symbol against Yahoo before adding it; a found quote goes into the cache. */
    suspend fun lookUp(symbol: String): LookUp {
        if (status.isRateLimited(clock())) return LookUp.Unverified("paused after Yahoo rate-limited this phone")
        return try {
            val fetched = provider.quote(symbol, ChartRange.D1)
            store.updateCache { it.withQuotes(listOf(fetched.quote)).withSeries(listOf(fetched.series)) }
            LookUp.Found(fetched.quote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SymbolNotFoundException) {
            LookUp.NotFound
        } catch (e: RateLimitedException) {
            status.onRateLimited(clock(), e.retryAfterSec)
            LookUp.Unverified("Yahoo rate limit")
        } catch (e: Exception) {
            LookUp.Unverified(YahooQuoteProvider.describe(e))
        }
    }

    enum class Outcome { UPDATED, FRESH, RATE_LIMITED, NETWORK_ERROR, FAILED }

    /**
     * Fetch the quote and 1D series for [symbol], plus the [range] series when it is not 1D.
     * Skips the network when the cache is younger than [freshForMs] of each range. A failure is
     * recorded against each range it was fetching, so the widget can say why a chart is missing.
     */
    suspend fun refreshFocus(symbol: String, range: ChartRange, force: Boolean = false): Outcome {
        val now = clock()
        val snap = store.snapshot()
        val needed = listOf(ChartRange.D1, range).distinct().filter { r ->
            force || isStale(snap.series(symbol, r)?.fetchedAtMillis, r, now) ||
                (r == ChartRange.D1 && isStale(snap.quote(symbol)?.fetchedAtMillis, r, now))
        }
        if (needed.isEmpty()) return Outcome.FRESH
        return guarded("focus $symbol ${range.label}", onFailure = { reason -> recordFailure(symbol, needed, reason) }) {
            val fetched = needed.map { provider.quote(symbol, it) }
            // Only the 1D response carries the day's previous close, so only it updates the quote.
            val quotes = fetched.filter { it.series.range == ChartRange.D1 }.map { it.quote }
            val empty = fetched.map { it.series }.filter { it.points.isEmpty() }
            store.updateCache { cache ->
                empty.fold(cache.withQuotes(quotes).withSeries(fetched.map { f -> f.series })) { c, s ->
                    c.withFailure(symbol, s.range, "Yahoo sent no ${s.range.label} prices", clock())
                }
            }
            status.onSuccess(clock())
            "$symbol ${needed.joinToString(",") { it.label }}" +
                if (empty.isEmpty()) "" else " (empty: ${empty.joinToString(",") { it.range.label }})"
        }
    }

    /** Record a focus fetch that could not start or failed (offline, rate limited, server error). */
    suspend fun recordFailure(symbol: String, ranges: Collection<ChartRange>, reason: String) {
        val now = clock()
        store.updateCache { cache -> ranges.fold(cache) { c, r -> c.withFailure(symbol, r, reason, now) } }
    }

    /** Refresh list quotes (and their 1D series) for [symbols]. */
    suspend fun refreshList(symbols: List<String>): Outcome {
        if (symbols.isEmpty()) return Outcome.FRESH
        return guarded("list ${symbols.size} symbols") {
            val fetched = provider.listQuotes(symbols)
            store.updateCache { it.withQuotes(fetched.map { f -> f.quote }).withSeries(fetched.map { f -> f.series }) }
            status.onSuccess(clock(), provider.lastListSource)
            "${fetched.size}/${symbols.size} quotes via ${provider.lastListSource}"
        }
    }

    private suspend fun guarded(
        what: String,
        onFailure: suspend (reason: String) -> Unit = {},
        block: suspend () -> String,
    ): Outcome {
        val now = clock()
        if (status.isRateLimited(now)) {
            Log.i(TAG, "$what: skipped, rate limited until ${status.rateLimitedUntil}")
            onFailure("Paused after a Yahoo rate limit")
            return Outcome.RATE_LIMITED
        }
        return try {
            Log.i(TAG, "$what: ${block()}")
            Outcome.UPDATED
        } catch (e: CancellationException) {
            throw e
        } catch (e: RateLimitedException) {
            status.onRateLimited(clock(), e.retryAfterSec)
            Log.w(TAG, "$what: HTTP 429, backing off")
            onFailure("Yahoo rate limit (HTTP 429)")
            Outcome.RATE_LIMITED
        } catch (e: IOException) {
            val reason = YahooQuoteProvider.describe(e)
            status.onError(clock(), reason)
            Log.w(TAG, "$what: $reason")
            onFailure(reason)
            Outcome.NETWORK_ERROR
        } catch (e: Exception) {
            val reason = YahooQuoteProvider.describe(e)
            status.onError(clock(), reason)
            Log.w(TAG, "$what: $reason")
            onFailure(reason)
            Outcome.FAILED
        }
    }

    companion object {
        const val TAG = "MarketData"

        /** Cache age under which a tap does not refetch. Daily bars change slowly. */
        fun freshForMs(range: ChartRange): Long = when (range) {
            ChartRange.D1 -> 60_000
            ChartRange.D5 -> 5 * 60_000
            ChartRange.M1, ChartRange.Y1 -> 30 * 60_000
        }

        internal fun isStale(fetchedAt: Long?, range: ChartRange, now: Long) =
            fetchedAt == null || now - fetchedAt >= freshForMs(range)

        /** Debug builds record raw responses while `files/http-log` exists (see [RecordingHttp]). */
        fun httpLogDir(context: Context) = File(context.filesDir, "http-log")

        private fun httpFor(context: Context): HttpGet {
            val base = UrlConnectionHttp()
            return if (BuildConfig.DEBUG) RecordingHttp(base, httpLogDir(context)) else base
        }

        @Volatile private var instance: MarketRepository? = null

        fun get(context: Context): MarketRepository =
            instance ?: synchronized(this) {
                instance ?: MarketRepository(context.applicationContext).also { instance = it }
            }
    }
}
