package dev.marketwidget.data

import dev.marketwidget.data.yahoo.YahooParser
import dev.marketwidget.model.ChartRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Edge cases on small synthetic bodies (shapes as documented in the spec). Parsing of real
 * responses is covered by [YahooFixtureTest].
 */
class YahooParserTest {
    private fun chartBody(meta: String, timestamps: String, closes: String) =
        """{"chart":{"result":[{"meta":{$meta},"timestamp":[$timestamps],
           "indicators":{"quote":[{"close":[$closes]}]}}],"error":null}}"""

    @Test
    fun `null closes are dropped and the 1D baseline is the previous close`() {
        val body = chartBody(
            """"currency":"USD","symbol":"AAPL","exchangeTimezoneName":"America/New_York",
               "regularMarketPrice":101.5,"chartPreviousClose":100.0,"regularMarketTime":1700000300""",
            "1700000000,1700000100,1700000200,1700000300",
            "100.5,null,101.0,101.5",
        )
        val r = YahooParser.chart(body, "AAPL", ChartRange.D1, fetchedAtMillis = 42)
        assertEquals(listOf(1700000000L, 1700000200L, 1700000300L), r.series.points.map { it.epochSec })
        assertEquals(100.0, r.quote.previousClose!!, 0.0)
        assertEquals(100.0, r.series.baseline!!, 0.0)
        assertEquals(1.5, r.quote.change!!, 1e-9)
        assertEquals(1700000300L, r.quote.marketTimeEpochSec)
        assertEquals(42L, r.quote.fetchedAtMillis)
    }

    @Test
    fun `missing and oddly typed fields become null instead of failing`() {
        val body = chartBody(""""regularMarketPrice":"n/a","currency":7""", "", "")
        val r = YahooParser.chart(body, "X", ChartRange.D1, 0)
        assertNull(r.quote.price)
        assertNull(r.quote.currency)
        assertNull(r.quote.shortName)
        assertNull(r.quote.dayHigh)
        assertTrue(r.series.points.isEmpty())
    }

    @Test
    fun `longer ranges do not take chartPreviousClose as the day's previous close`() {
        val body = chartBody(""""regularMarketPrice":101.5,"chartPreviousClose":80.0""", "1,2", "90,101.5")
        val r = YahooParser.chart(body, "AAPL", ChartRange.Y1, 0)
        assertNull(r.quote.previousClose)
        assertNull(r.series.baseline)
        assertEquals(2, r.series.points.size)
    }

    @Test
    fun `requested symbol is the key even if Yahoo normalises it`() {
        val body = chartBody(""""symbol":"D05.SI","regularMarketPrice":1""", "", "")
        assertEquals("d05.si", YahooParser.chart(body, "d05.si", ChartRange.D1, 0).quote.symbol)
    }

    @Test(expected = SymbolNotFoundException::class)
    fun `chart error object means the symbol was not found`() {
        YahooParser.chart(
            """{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found, symbol may be delisted"}}}""",
            "ZZZZ", ChartRange.D1, 0,
        )
    }

    @Test(expected = BadResponseException::class)
    fun `non JSON body is a bad response`() {
        YahooParser.chart("Too Many Requests", "AAPL", ChartRange.D1, 0)
    }

    @Test
    fun `spark results reuse the chart shape`() {
        val inner = """{"meta":{"regularMarketPrice":5.0,"chartPreviousClose":4.0},"timestamp":[1,2],"indicators":{"quote":[{"close":[4.5,5.0]}]}}"""
        val body = """{"spark":{"result":[{"symbol":"A","response":[$inner]},{"symbol":"B","response":[]}],"error":null}}"""
        val quotes = YahooParser.spark(body, 0)
        assertEquals(listOf("A"), quotes.map { it.quote.symbol })
        assertEquals(25.0, quotes.single().quote.changePercent!!, 1e-9)
    }

    @Test
    fun `search keeps entries with a symbol and prefers display names`() {
        val body = """{"quotes":[
            {"symbol":"D05.SI","shortname":"DBS GROUP","longname":"DBS Group Holdings Ltd","exchDisp":"Singapore","typeDisp":"Equity"},
            {"shortname":"Private Co"},
            {"symbol":"DBSDY","shortname":"DBS ADR","exchange":"PNK","quoteType":"EQUITY"}],"news":[]}"""
        val m = YahooParser.search(body)
        assertEquals(listOf("D05.SI", "DBSDY"), m.map { it.symbol })
        assertEquals("DBS Group Holdings Ltd", m[0].name)
        assertEquals("Singapore", m[0].exchange)
        assertEquals("PNK", m[1].exchange)
        assertEquals("EQUITY", m[1].type)
    }
}
