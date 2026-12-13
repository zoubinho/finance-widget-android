package dev.marketwidget

import dev.marketwidget.data.yahoo.YahooParser
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.ChartGeometry
import dev.marketwidget.widget.ChartGeometry.BaselineMark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartGeometryTest {
    private fun fixture(name: String) = javaClass.getResource("/yahoo/$name")!!.readText()

    @Test
    fun `a far previous close no longer squashes the day's line`() {
        // D05.SI on Fri 11 Dec: closed at 62.12 after 64.84 the day before, day range ~62.1-63.8.
        val s = YahooParser.chart(fixture("chart-D05.SI-1d.json"), "D05.SI", ChartRange.D1, 0).series
        val values = s.points.map { it.close }
        val r = ChartGeometry.yRange(values, s.baseline)
        assertEquals(BaselineMark.ABOVE, r.baseline)
        assertEquals(values.min(), r.lo, 1e-9)
        assertEquals(values.max(), r.hi, 1e-9) // the line uses the full height
    }

    @Test
    fun `a previous close inside the day's range is drawn as a line`() {
        // AAPL: previous close 341.43 sits inside the day's 338-342 range.
        val s = YahooParser.chart(fixture("chart-AAPL-1d.json"), "AAPL", ChartRange.D1, 0).series
        val r = ChartGeometry.yRange(s.points.map { it.close }, s.baseline)
        assertEquals(BaselineMark.LINE, r.baseline)
        assertTrue(r.lo <= 341.43 && 341.43 <= r.hi)
    }

    @Test
    fun `a previous close just outside the range stretches it a little`() {
        val r = ChartGeometry.yRange(listOf(100.0, 104.0), 104.8) // 0.8 beyond a 4.0 range: 20%
        assertEquals(BaselineMark.LINE, r.baseline)
        assertEquals(104.8, r.hi, 1e-9)
        val far = ChartGeometry.yRange(listOf(100.0, 104.0), 95.0)  // 5.0 below: 125%
        assertEquals(BaselineMark.BELOW, far.baseline)
        assertEquals(100.0, far.lo, 1e-9)
    }

    @Test
    fun `flat line and no baseline still give a usable range`() {
        val r = ChartGeometry.yRange(listOf(1.2967, 1.2967), null)
        assertEquals(BaselineMark.NONE, r.baseline)
        assertTrue(r.hi > r.lo)
    }

    @Test
    fun `1D runs across the whole session`() {
        val aapl = YahooParser.chart(fixture("chart-AAPL-1d.json"), "AAPL", ChartRange.D1, 0).series
        val xs = ChartGeometry.xFractions(aapl.points.map { it.epochSec }, aapl.sessionStartSec, aapl.sessionEndSec)
        assertEquals(0.0, xs.first(), 1e-9)  // 09:30
        assertEquals(1.0, xs.last(), 1e-9)   // 16:00 closing print

        // BTC's day is 00:00-24:00 UTC; at ~11:57 UTC the line stops about half-way.
        val btc = YahooParser.spark(fixture("spark.json"), 0).single { it.quote.symbol == "BTC-USD" }.series
        val bx = ChartGeometry.xFractions(btc.points.map { it.epochSec }, btc.sessionStartSec, btc.sessionEndSec)
        assertEquals(0.498, bx.last(), 0.001)
    }

    @Test
    fun `other ranges are spaced by index`() {
        assertEquals(listOf(0.0, 0.5, 1.0), ChartGeometry.xFractions(listOf(10L, 500L, 501L), null, null))
    }
}
