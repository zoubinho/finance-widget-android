package dev.marketwidget.data

import dev.marketwidget.data.http.HttpResult
import dev.marketwidget.data.yahoo.YahooParser
import dev.marketwidget.data.yahoo.YahooQuoteProvider
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.Format
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZonedDateTime
import java.util.Locale

/** The parser against real Yahoo responses (see `src/test/resources/yahoo/README.md`). */
class YahooFixtureTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/yahoo/$name")) { "missing fixture $name" }.readText()

    @Test
    fun `chart 1d - every quote field the spec lists`() {
        val r = YahooParser.chart(fixture("chart-AAPL-1d.json"), "AAPL", ChartRange.D1, fetchedAtMillis = 7)
        val q = r.quote
        assertEquals("AAPL", q.symbol)
        assertEquals("Apple Inc.", q.shortName)
        assertEquals(338.65, q.price!!, 0.0)
        assertEquals(341.43, q.previousClose!!, 0.0)
        assertEquals("USD", q.currency)
        assertEquals("NasdaqGS", q.exchangeName)
        assertEquals("America/New_York", q.exchangeTimezone)
        assertEquals("EQUITY", q.instrumentType)
        assertEquals(1797022801L, q.marketTimeEpochSec) // Fri 11 Dec 2026, 16:00:01 New York
        assertEquals(342.353, q.dayHigh!!, 0.0)
        assertEquals(338.17, q.dayLow!!, 0.0)
        assertEquals(360.83, q.fiftyTwoWeekHigh!!, 0.0)
        assertEquals(243.42, q.fiftyTwoWeekLow!!, 0.0)
        assertEquals(40734396L, q.volume)
        assertEquals(7L, q.fetchedAtMillis)
        assertEquals(-0.8142, q.changePercent!!, 1e-4)
        assertEquals("−0.81%", Format.percent(q.changePercent, Locale.US))

        assertEquals(79, r.series.points.size)
        assertEquals(1796999400L, r.series.points.first().epochSec)
        assertEquals(338.65, r.series.points.last().close, 1e-4)
        assertEquals(341.43, r.series.baseline!!, 0.0)
        // Session from tradingPeriods: 09:30-16:00 New York.
        assertEquals(1796999400L, r.series.sessionStartSec)
        assertEquals(1797022800L, r.series.sessionEndSec)
    }

    @Test
    fun `chart 1y - window-start close is not taken as the day's previous close`() {
        // This response has chartPreviousClose 278.03 (a year ago) and no previousClose.
        val r = YahooParser.chart(fixture("chart-AAPL-1y.json"), "AAPL", ChartRange.Y1, 0)
        assertNull(r.quote.previousClose)
        assertNull(r.quote.changePercent)
        assertNull(r.series.baseline)
        assertEquals(251, r.series.points.size)
        assertEquals(338.65, r.quote.price!!, 0.0)
        assertEquals(null, r.series.sessionStartSec) // a time axis only for 1D
    }

    @Test
    fun `chart 1d with null closes - they are dropped`() {
        // 97 timestamps, 11 null closes.
        val r = YahooParser.chart(fixture("chart-D05.SI-1d.json"), "D05.SI", ChartRange.D1, 0)
        assertEquals(86, r.series.points.size)
        assertEquals("DBS", r.quote.shortName)
        assertEquals("SGD", r.quote.currency)
        assertEquals("Asia/Singapore", r.quote.exchangeTimezone)
        assertEquals(64.84, r.quote.previousClose!!, 0.0)
        assertEquals(-4.1949, r.quote.changePercent!!, 1e-4)
    }

    @Test
    fun `unknown symbol - 404 body maps to not found`() {
        val body = fixture("chart-NOTAREALSYMBOLX-1d.json")
        try {
            YahooParser.chart(body, "NOTAREALSYMBOLX", ChartRange.D1, 0)
            fail("expected SymbolNotFoundException")
        } catch (e: SymbolNotFoundException) {
            assertEquals("NOTAREALSYMBOLX: No data found, symbol may be delisted", e.message)
        }
        runBlocking {
            try {
                YahooQuoteProvider({ HttpResult(404, body) }).quote("NOTAREALSYMBOLX", ChartRange.D1)
                fail("expected SymbolNotFoundException")
            } catch (_: SymbolNotFoundException) {
            }
        }
    }

    @Test
    fun `spark - list quotes for an index, a SGX stock and crypto`() {
        val quotes = YahooParser.spark(fixture("spark.json"), 0).associateBy { it.quote.symbol }
        assertEquals(setOf("^GSPC", "D05.SI", "BTC-USD"), quotes.keys)

        val spx = quotes.getValue("^GSPC").quote
        assertEquals("S&P 500", spx.shortName)
        assertEquals("INDEX", spx.instrumentType)
        assertEquals(7066.17, spx.price!!, 0.0)
        assertEquals(7046.57, spx.previousClose!!, 0.0)
        assertEquals(79, quotes.getValue("^GSPC").series.points.size)

        val btc = quotes.getValue("BTC-USD").quote
        assertEquals("CRYPTOCURRENCY", btc.instrumentType)
        assertEquals("UTC", btc.exchangeTimezone)
        assertEquals(47667.44, btc.price!!, 0.0)
        assertEquals(145, quotes.getValue("BTC-USD").series.points.size)
        assertEquals(1797120000L, quotes.getValue("BTC-USD").series.sessionStartSec) // 00:00 UTC
        assertEquals(1797206340L, quotes.getValue("BTC-USD").series.sessionEndSec)

        assertEquals(82, quotes.getValue("D05.SI").series.points.size)
    }

    @Test
    fun `search - symbols with display names`() {
        val m = YahooParser.search(fixture("search.json"))
        assertEquals(listOf("D05.SI", "DBSDY", "DBSDF", "WLTG", "DBSDX", "0P0001NV2M.BE", "0P0001NV2K.SI"), m.map { it.symbol })
        assertEquals("DBS Group Holdings Ltd", m[0].name)
        assertEquals("Singapore", m[0].exchange)
        assertEquals("Equity", m[0].type)
        // No shortname on this one: the long name is used.
        assertEquals("Dynamic Alternative Yield Class Series T DSC (308655A4)", m[4].name)
    }

    @Test
    fun `market hours on real metadata - weekend skips equities, not crypto`() {
        val sunday = ZonedDateTime.parse("2026-12-13T12:00Z").toInstant().toEpochMilli()
        val fetchedSaturday = ZonedDateTime.parse("2026-12-12T09:00Z").toInstant().toEpochMilli()
        val aapl = YahooParser.chart(fixture("chart-AAPL-1d.json"), "AAPL", ChartRange.D1, fetchedSaturday).quote
        val spark = YahooParser.spark(fixture("spark.json"), fetchedSaturday).associate { it.quote.symbol to it.quote }
        assertFalse(MarketHours.shouldRefresh("AAPL", aapl, sunday))
        assertFalse(MarketHours.shouldRefresh("D05.SI", spark["D05.SI"], sunday))
        assertTrue(MarketHours.shouldRefresh("BTC-USD", spark["BTC-USD"], sunday))
    }
}
