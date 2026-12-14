package dev.marketwidget

import dev.marketwidget.data.store.CacheSnapshot
import dev.marketwidget.data.store.MarketCache
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.PriceSeries
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SeriesPoint
import dev.marketwidget.widget.ChartGeometry
import dev.marketwidget.widget.ChartProbe
import dev.marketwidget.widget.Format
import dev.marketwidget.widget.WidgetModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class ChartProbeTest {
    @Test
    fun `a tap marks a point, the same zone clears it, another zone moves it`() {
        val first = ChartProbe.afterTap(null, 5, "AAPL", ChartRange.M1, 1_000)!!
        assertEquals(ChartProbe(5, "AAPL", ChartRange.M1, 1_000), first)
        assertNull(ChartProbe.afterTap(first, 5, "AAPL", ChartRange.M1, 2_000))
        assertEquals(9, ChartProbe.afterTap(first, 9, "AAPL", ChartRange.M1, 2_000)!!.strip)
        // A mark left from another range, symbol, or too long ago is not "shown": the tap marks anew.
        assertEquals(5, ChartProbe.afterTap(first, 5, "AAPL", ChartRange.Y1, 2_000)!!.strip)
        assertEquals(5, ChartProbe.afterTap(first, 5, "MSFT", ChartRange.M1, 2_000)!!.strip)
        assertEquals(5, ChartProbe.afterTap(first, 5, "AAPL", ChartRange.M1, 1_000 + ChartProbe.LIFETIME_MS)!!.strip)
    }

    @Test
    fun `probe state survives the round trip and rejects junk`() {
        val p = ChartProbe(ChartProbe.STRIPS - 1, "^GSPC", ChartRange.D5, 42)
        assertEquals(p, ChartProbe.decode(p.encode()))
        assertEquals(ChartProbe(0, "USDSGD=X", ChartRange.D1, 7), ChartProbe.decode("0;D1;7;USDSGD=X"))
        for (junk in listOf(null, "", "x", "16;D1;7;AAPL", "-1;D1;7;AAPL", "3;D2;7;AAPL", "3;D1;x;AAPL", "3;D1;7;")) {
            assertNull(junk, ChartProbe.decode(junk))
        }
    }

    @Test
    fun `zone centres span the chart and pick the nearest point`() {
        assertEquals(0.5 / ChartProbe.STRIPS, ChartProbe(0, "A", ChartRange.D1, 0).x, 1e-9)
        assertEquals(1 - 0.5 / ChartProbe.STRIPS, ChartProbe(ChartProbe.STRIPS - 1, "A", ChartRange.D1, 0).x, 1e-9)

        // By index (5D, 1M, 1Y): 21 points over the width.
        val xs = ChartGeometry.xFractions((0L..20L).toList(), null, null)
        assertEquals(0, ChartGeometry.nearestIndex(xs, 0.02))
        assertEquals(10, ChartGeometry.nearestIndex(xs, 0.49))
        assertEquals(20, ChartGeometry.nearestIndex(xs, 0.99))
        // 1D at 11:00: the line stops part-way, so a tap further right picks the latest point.
        val session = ChartGeometry.xFractions(listOf(0L, 300L, 600L), 0L, 3_000L)
        assertEquals(2, ChartGeometry.nearestIndex(session, 0.9))
        assertEquals(1, ChartGeometry.nearestIndex(session, 0.1))
    }

    @Test
    fun `change is from the tapped point to the latest one`() {
        assertEquals(10.0, ChartProbe.changeToLatest(100.0, 110.0)!!, 1e-9)
        assertEquals(-50.0, ChartProbe.changeToLatest(200.0, 100.0)!!, 1e-9)
        assertNull(ChartProbe.changeToLatest(0.0, 1.0))
    }

    @Test
    fun `point time reads per range`() {
        val utc = ZoneId.of("UTC")
        val t = 1_765_380_900L // Wed 10 Dec 2025 15:35 UTC
        assertEquals("15:35", Format.probeTime(t, ChartRange.D1, utc, Locale.UK))
        assertEquals("Wed 15:35", Format.probeTime(t, ChartRange.D5, utc, Locale.UK))
        assertEquals("Wed 10 Dec", Format.probeTime(t, ChartRange.M1, utc, Locale.UK))
        assertEquals("10 Dec 2025", Format.probeTime(t, ChartRange.Y1, utc, Locale.UK))
    }

    @Test
    fun `the model keeps a mark only for its symbol and range, while fresh`() {
        val quote = Quote(symbol = "AAPL", price = 1.0, fetchedAtMillis = 0)
        val s = PriceSeries("AAPL", ChartRange.M1, listOf(SeriesPoint(1, 1.0), SeriesPoint(2, 2.0)), null, 0)
        val snap = CacheSnapshot(listOf("AAPL", "MSFT"), MarketCache().withQuotes(listOf(quote)).withSeries(listOf(s)))
        val mark = ChartProbe(3, "AAPL", ChartRange.M1, 1_000)
        fun model(focus: String, range: ChartRange, now: Long) =
            WidgetModel.build(snap, focus, range, nowMillis = now, storedProbe = mark)
        assertEquals(mark, model("AAPL", ChartRange.M1, 2_000).probe)
        assertNull(model("AAPL", ChartRange.Y1, 2_000).probe)
        assertNull(model("MSFT", ChartRange.M1, 2_000).probe)
        assertNull(model("AAPL", ChartRange.M1, 1_000 + ChartProbe.LIFETIME_MS).probe)
        assertTrue(mark.isFor("AAPL", ChartRange.M1, 1_000))
        assertFalse(mark.isFor("AAPL", ChartRange.M1, 999)) // clock went back: drop it
    }
}
