package dev.marketwidget.data

import dev.marketwidget.data.store.AppSettings
import dev.marketwidget.data.store.CacheSnapshot
import dev.marketwidget.data.store.MarketCache
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.data.store.mergeQuote
import dev.marketwidget.data.store.storeJson
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SeriesPoint
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarketCacheTest {
    private val full = Quote(
        symbol = "AAPL", shortName = "Apple Inc.", price = 100.0, previousClose = 99.0, currency = "USD",
        exchangeName = "NasdaqGS", exchangeTimezone = "America/New_York", instrumentType = "EQUITY",
        marketTimeEpochSec = 1_000_000, dayHigh = 101.0, dayLow = 98.0, fiftyTwoWeekHigh = 120.0,
        fiftyTwoWeekLow = 80.0, volume = 5_000, fetchedAtMillis = 1,
    )

    @Test
    fun `a sparse quote keeps names, and day stats only from the same day`() {
        val sparse = Quote(symbol = "AAPL", price = 100.5, previousClose = 99.0, marketTimeEpochSec = 1_000_600, fetchedAtMillis = 2)
        val sameDay = mergeQuote(full, sparse)
        assertEquals(100.5, sameDay.price!!, 0.0)
        assertEquals("Apple Inc.", sameDay.shortName)
        assertEquals(101.0, sameDay.dayHigh!!, 0.0)
        assertEquals(5_000L, sameDay.volume)
        assertEquals(2L, sameDay.fetchedAtMillis)

        val nextDay = mergeQuote(full, sparse.copy(marketTimeEpochSec = 1_000_000 + 86_400))
        assertEquals("Apple Inc.", nextDay.shortName)
        assertEquals(120.0, nextDay.fiftyTwoWeekHigh!!, 0.0)
        assertNull(nextDay.dayHigh)
        assertNull(nextDay.volume)
    }

    @Test
    fun `cache round-trips through JSON and serves the widget`() {
        val series = PriceSeries("AAPL", ChartRange.D1, listOf(SeriesPoint(1, 99.5), SeriesPoint(2, 100.0)), 99.0, 3)
        val cache = MarketCache().withQuotes(listOf(full)).withSeries(listOf(series))
        val json = Json { explicitNulls = false }
        val back = json.decodeFromString(MarketCache.serializer(), json.encodeToString(MarketCache.serializer(), cache))
        assertEquals(cache, back)

        val snap = CacheSnapshot(listOf("AAPL", "MC.PA"), back)
        assertEquals(series, snap.series("AAPL", ChartRange.D1))
        assertNull(snap.series("AAPL", ChartRange.Y1))
        assertNull(snap.quote("MC.PA"))
    }

    @Test
    fun `empty series are not stored and old symbols can be pruned`() {
        val empty = PriceSeries("AAPL", ChartRange.Y1, emptyList(), null, 1)
        assertEquals(MarketCache(), MarketCache().withSeries(listOf(empty)))

        val series = PriceSeries("AAPL", ChartRange.D1, listOf(SeriesPoint(1, 1.0)), null, 1)
        val cache = MarketCache().withQuotes(listOf(full)).withSeries(listOf(series))
        assertEquals(MarketCache(), cache.retainOnly(listOf("MC.PA")))
        assertEquals(cache, cache.retainOnly(listOf("AAPL")))
    }

    @Test
    fun `a failure shows until that series arrives, and is pruned with its symbol`() {
        val cache = MarketCache().withFailure("AAPL", ChartRange.D5, "No connection", 7)
        val snap = CacheSnapshot(listOf("AAPL"), cache)
        assertEquals("No connection", snap.failure("AAPL", ChartRange.D5)?.reason)
        assertNull(snap.failure("AAPL", ChartRange.M1))

        // A 1D series does not clear the 5D failure; the 5D series does.
        val d1 = PriceSeries("AAPL", ChartRange.D1, listOf(SeriesPoint(1, 1.0)), null, 8)
        val d5 = PriceSeries("AAPL", ChartRange.D5, listOf(SeriesPoint(1, 1.0), SeriesPoint(2, 2.0)), null, 9)
        assertEquals(7L, cache.withSeries(listOf(d1)).failures.getValue("AAPL|D5").atMillis)
        assertEquals(emptyMap<String, Any>(), cache.withSeries(listOf(d5)).failures)
        // An empty series is not stored, so it does not clear the failure either.
        val empty = PriceSeries("AAPL", ChartRange.D5, emptyList(), null, 9)
        assertEquals(1, cache.withSeries(listOf(empty)).failures.size)

        assertEquals(MarketCache(), cache.retainOnly(listOf("MC.PA")))
    }

    @Test
    fun `freshness window per range`() {
        assertEquals(true, MarketRepository.isStale(null, ChartRange.D1, 0))
        assertEquals(false, MarketRepository.isStale(0, ChartRange.D1, 59_000))
        assertEquals(true, MarketRepository.isStale(0, ChartRange.D1, 60_000))
        assertEquals(false, MarketRepository.isStale(0, ChartRange.Y1, 29 * 60_000))
    }

    @Test
    fun `older cache files and unknown settings still load`() {
        val old = """{"quotes":{},"series":{"AAPL|D1":{"t":[1,2],"c":[1.0,2.0],"fetchedAtMillis":5}}}"""
        val cache = storeJson.decodeFromString(MarketCache.serializer(), old)
        assertNull(cache.series.getValue("AAPL|D1").s0)
        assertEquals(emptyMap<String, Any>(), cache.failures) // phase 4 caches have no failures
        val settings = storeJson.decodeFromString(AppSettings.serializer(), """{"theme":"SEPIA"}""")
        assertEquals(ThemeMode.SYSTEM, settings.theme)
        assertEquals(ThemeMode.DARK, storeJson.decodeFromString(AppSettings.serializer(), """{"theme":"DARK"}""").theme)
    }
}
