package dev.marketwidget

import dev.marketwidget.data.FakeMarketData
import dev.marketwidget.data.store.CacheSnapshot
import dev.marketwidget.data.store.MarketCache
import dev.marketwidget.data.nextSymbol
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SeriesPoint
import dev.marketwidget.widget.WidgetModel
import dev.marketwidget.widget.isUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataTest {
    private val list = listOf("A", "B", "C")

    @Test
    fun `next symbol wraps and handles unknown`() {
        assertEquals("B", nextSymbol(list, "A"))
        assertEquals("A", nextSymbol(list, "C"))
        assertEquals("A", nextSymbol(list, "ZZZ"))
        assertEquals("A", nextSymbol(list, null))
        assertNull(nextSymbol(emptyList(), "A"))
    }

    @Test
    fun `focus falls back to first when stored symbol left the list`() {
        assertEquals("B", resolveFocus(list, "B"))
        assertEquals("A", resolveFocus(list, "GONE"))
        assertEquals("A", resolveFocus(list, null))
        assertNull(resolveFocus(emptyList(), "A"))
    }

    @Test
    fun `unknown range key falls back to default`() {
        assertEquals(ChartRange.M1, ChartRange.fromKey("M1"))
        assertEquals(ChartRange.D1, ChartRange.fromKey("bogus"))
        assertEquals(ChartRange.D1, ChartRange.fromKey(null))
    }

    @Test
    fun `fake data covers six symbols and every range`() {
        val wl = FakeMarketData.watchlist()
        assertEquals(6, wl.size)
        for (s in wl) {
            val q = requireNotNull(FakeMarketData.quote(s)) { "no quote for $s" }
            for (r in ChartRange.entries) {
                val series = FakeMarketData.series(s, r)!!
                assertTrue("$s $r too short", series.points.size >= 20)
                assertTrue("$s $r non-positive", series.points.all { it.close > 0 })
                assertEquals("$s $r should end at the quote price", q.price!!, series.points.last().close, 1e-6)
            }
            assertNotNull(FakeMarketData.series(s, ChartRange.D1)!!.baseline)
            assertNull(FakeMarketData.series(s, ChartRange.Y1)!!.baseline)
        }
    }

    @Test
    fun `fake series are deterministic per symbol and range`() {
        val a = FakeMarketData.series("AAPL", ChartRange.M1)!!.points
        val b = FakeMarketData.series("AAPL", ChartRange.M1)!!.points
        val c = FakeMarketData.series("AAPL", ChartRange.Y1)!!.points
        assertEquals(a, b)
        assertFalse(a == c)
    }

    @Test
    fun `model resolves focus, range and sparkline`() {
        val m = WidgetModel.build(FakeMarketData, storedFocus = "MC.PA", range = ChartRange.Y1)
        assertEquals("MC.PA", m.focusedSymbol)
        assertEquals(ChartRange.Y1, m.series!!.range)
        assertEquals(ChartRange.D1, m.sparkline!!.range)
        assertEquals(6, m.rows.size)

        val stale = WidgetModel.build(FakeMarketData, storedFocus = "DELISTED", range = ChartRange.D1)
        assertEquals(FakeMarketData.watchlist().first(), stale.focusedSymbol)
    }

    @Test
    fun `widget asks for a chart it shows but has no data for, not after a fresh failure`() {
        val quote = Quote(symbol = "AAPL", price = 1.0, fetchedAtMillis = 0)
        val d1 = PriceSeries("AAPL", ChartRange.D1, listOf(SeriesPoint(1, 1.0), SeriesPoint(2, 2.0)), 1.0, 0)
        val base = MarketCache().withQuotes(listOf(quote)).withSeries(listOf(d1))
        fun model(cache: MarketCache, range: ChartRange) =
            WidgetModel.build(CacheSnapshot(listOf("AAPL"), cache), storedFocus = null, range = range, nowMillis = 0)

        // 1D is cached (from the list refresh); 5D was never fetched: the widget must ask for it.
        assertFalse(model(base, ChartRange.D1).needsFetch(0))
        val d5 = model(base, ChartRange.D5)
        assertNull(d5.series)
        assertTrue(d5.needsFetch(0))

        // After a failure it waits 5 minutes (a chip tap still retries at once), and shows why.
        val failed = model(base.withFailure("AAPL", ChartRange.D5, "No connection", 1_000), ChartRange.D5)
        assertEquals("No connection", failed.seriesFailure?.reason)
        assertFalse(failed.needsFetch(1_000 + WidgetModel.RETRY_AFTER_FAILURE_MS - 1))
        assertTrue(failed.needsFetch(1_000 + WidgetModel.RETRY_AFTER_FAILURE_MS))

        // A missing 1D sparkline counts too; an empty watchlist never asks.
        assertTrue(model(MarketCache().withQuotes(listOf(quote)), ChartRange.D1).needsFetch(0))
        assertFalse(WidgetModel.build(CacheSnapshot(emptyList(), base), null, ChartRange.D5).needsFetch(0))
    }

    @Test
    fun `1D line colour follows the day's change`() {
        // MC.PA is down on the day in the demo data, AAPL is up.
        val down = WidgetModel.build(FakeMarketData, "MC.PA", ChartRange.D1)
        val up = WidgetModel.build(FakeMarketData, "AAPL", ChartRange.D1)
        assertFalse(down.series!!.isUp(down.focused))
        assertTrue(up.series!!.isUp(up.focused))
    }
}
