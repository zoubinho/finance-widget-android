package dev.marketwidget.data

import dev.marketwidget.data.http.HttpGet
import dev.marketwidget.data.http.HttpResult
import dev.marketwidget.data.http.RecordingHttp
import dev.marketwidget.data.yahoo.YahooQuoteProvider
import dev.marketwidget.model.ChartRange
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class YahooQuoteProviderTest {
    private fun chart(price: Double) =
        """{"chart":{"result":[{"meta":{"regularMarketPrice":$price,"chartPreviousClose":1.0},"timestamp":[1,2],"indicators":{"quote":[{"close":[1.0,$price]}]}}],"error":null}}"""

    private fun sparkItem(symbol: String) =
        """{"symbol":"$symbol","response":[{"meta":{"regularMarketPrice":2.0},"timestamp":[1],"indicators":{"quote":[{"close":[2.0]}]}}]}"""

    /** Fake HTTP: records URLs, tracks concurrency, answers via [route]. */
    private class FakeHttp(val route: (String) -> HttpResult) : HttpGet {
        val urls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()
        override suspend fun get(url: String): HttpResult {
            urls += url
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
            try {
                delay(20)
                return route(url)
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private val ten = listOf("^GSPC", "^STI", "AAPL", "D05.SI", "0700.HK", "7203.T", "MC.PA", "USDSGD=X", "BTC-USD", "GC=F")

    @Test
    fun `spark that needs a crumb falls back to chart calls, four at a time`() = runBlocking {
        val http = FakeHttp { url ->
            if ("/spark" in url) HttpResult(401, """{"finance":{"error":{"code":"Unauthorized","description":"Invalid Crumb"}}}""")
            else HttpResult(200, chart(3.0))
        }
        val provider = YahooQuoteProvider(http)
        val quotes = provider.quotes(ten)
        assertEquals(ten, quotes.map { it.symbol })
        assertTrue("max in flight ${http.maxInFlight.get()}", http.maxInFlight.get() <= 4)
        assertEquals(11, http.urls.size) // 1 spark + 10 chart
        assertTrue(provider.lastListSource, provider.lastListSource.startsWith("spark failed"))

        // Spark stays off for a while: the next refresh goes straight to chart calls.
        http.urls.clear()
        provider.quotes(listOf("AAPL"))
        assertEquals(1, http.urls.size)
        assertTrue("/v8/finance/chart/AAPL" in http.urls.single())
    }

    @Test
    fun `symbols missing from spark are fetched with chart calls`() = runBlocking {
        val http = FakeHttp { url ->
            if ("/spark" in url) HttpResult(200, """{"spark":{"result":[${sparkItem("AAPL")}],"error":null}}""")
            else HttpResult(200, chart(7.0))
        }
        val quotes = YahooQuoteProvider(http).quotes(listOf("AAPL", "MC.PA"))
        assertEquals(listOf(2.0, 7.0), quotes.map { it.price })
        assertEquals(2, http.urls.size)
        assertTrue("/v8/finance/chart/MC.PA" in http.urls[1])
    }

    @Test
    fun `429 on spark is not answered with more requests`() = runBlocking {
        val http = FakeHttp { HttpResult(429, "Too Many Requests", retryAfterSec = 60) }
        try {
            YahooQuoteProvider(http).quotes(ten)
            fail("expected RateLimitedException")
        } catch (e: RateLimitedException) {
            assertEquals(60L, e.retryAfterSec)
        }
        assertEquals(1, http.urls.size)
    }

    @Test
    fun `429 during the chart fallback stops further calls`() = runBlocking {
        val http = FakeHttp { url ->
            if ("/spark" in url) HttpResult(500, "") else HttpResult(429, "Too Many Requests")
        }
        try {
            YahooQuoteProvider(http).quotes(ten)
            fail("expected RateLimitedException")
        } catch (_: RateLimitedException) {
        }
        // Spark plus at most the first wave of four.
        assertTrue("calls ${http.urls.size}", http.urls.size <= 5)
    }

    @Test
    fun `one bad symbol does not sink the list`() = runBlocking {
        val http = FakeHttp { url ->
            when {
                "/spark" in url -> HttpResult(404, "")
                "ZZZZ" in url -> HttpResult(404, """{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found"}}}""")
                else -> HttpResult(200, chart(1.5))
            }
        }
        assertEquals(listOf("AAPL"), YahooQuoteProvider(http).quotes(listOf("ZZZZ", "AAPL")).map { it.symbol })
    }

    @Test(expected = SymbolNotFoundException::class)
    fun `unknown symbol on the chart endpoint is reported as not found`() {
        runBlocking {
            val http = FakeHttp {
                HttpResult(404, """{"chart":{"result":null,"error":{"code":"Not Found","description":"No data found, symbol may be delisted"}}}""")
            }
            YahooQuoteProvider(http).quote("ZZZZ", ChartRange.D1)
        }
    }

    @Test
    fun `urls follow the spec and encode symbols`() = runBlocking {
        val http = FakeHttp { url -> if ("/search" in url) HttpResult(200, """{"quotes":[]}""") else HttpResult(200, chart(1.0)) }
        val p = YahooQuoteProvider(http)
        p.quote("^GSPC", ChartRange.D5)
        p.quote("USDSGD=X", ChartRange.Y1)
        p.search("dbs group")
        assertEquals(
            listOf(
                "https://query1.finance.yahoo.com/v8/finance/chart/%5EGSPC?range=5d&interval=15m&includePrePost=false",
                "https://query1.finance.yahoo.com/v8/finance/chart/USDSGD%3DX?range=1y&interval=1d&includePrePost=false",
                "https://query2.finance.yahoo.com/v1/finance/search?q=dbs+group&quotesCount=10&newsCount=0",
            ),
            http.urls,
        )
    }

    @Test
    fun `recorded responses get stable file names`() {
        assertEquals("chart-^GSPC-1d", RecordingHttp.recordName("https://query1.finance.yahoo.com/v8/finance/chart/%5EGSPC?range=1d&interval=5m"))
        assertEquals("chart-USDSGD=X-1y", RecordingHttp.recordName("https://query1.finance.yahoo.com/v8/finance/chart/USDSGD%3DX?range=1y&interval=1d"))
        assertEquals("spark", RecordingHttp.recordName("https://query1.finance.yahoo.com/v7/finance/spark?symbols=A,B&range=1d"))
        assertEquals("search", RecordingHttp.recordName("https://query2.finance.yahoo.com/v1/finance/search?q=dbs"))
    }
}
