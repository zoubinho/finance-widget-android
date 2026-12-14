package dev.marketwidget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.marketwidget.data.Symbols
import dev.marketwidget.widget.LayoutBucket
import dev.marketwidget.widget.WidgetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLayoutTest {

    @Test
    fun `each declared size maps to its intended bucket`() {
        assertEquals(LayoutBucket.SMALL, WidgetLayout.bucketFor(WidgetLayout.Small))
        assertEquals(LayoutBucket.TALL, WidgetLayout.bucketFor(WidgetLayout.Tall))
        assertEquals(LayoutBucket.TALL, WidgetLayout.bucketFor(WidgetLayout.TallMid))
        assertEquals(LayoutBucket.TALL, WidgetLayout.bucketFor(WidgetLayout.TallLarge))
        assertEquals(LayoutBucket.WIDE, WidgetLayout.bucketFor(WidgetLayout.Square))
        assertEquals(LayoutBucket.WIDE, WidgetLayout.bucketFor(WidgetLayout.Wide))
        assertEquals(LayoutBucket.WIDE, WidgetLayout.bucketFor(WidgetLayout.WideLarge))
        assertEquals(LayoutBucket.WIDE, WidgetLayout.bucketFor(WidgetLayout.WideXL))
    }

    /** The tuned size a real size falls on, as Android 12+ picks among declared sizes. */
    private fun hostPick(actual: DpSize): DpSize = WidgetLayout.designFor(actual)

    private fun bucketOnHost(w: Int, h: Int) = WidgetLayout.bucketFor(hostPick(DpSize(w.dp, h.dp)))

    @Test
    fun `typical Pixel Fold placements land in the intended bucket`() {
        // Approximate sizes; real values depend on the launcher grid.
        assertEquals(LayoutBucket.SMALL, bucketOnHost(185, 200))  // 2x2 cover
        assertEquals(LayoutBucket.TALL, bucketOnHost(280, 370))   // 3x3 cover
        assertEquals(LayoutBucket.TALL, bucketOnHost(380, 500))   // 4x4 cover
        assertEquals(LayoutBucket.TALL, bucketOnHost(420, 480))   // 3x4 inner
        assertEquals(LayoutBucket.WIDE, bucketOnHost(380, 240))   // 4x2 cover
        assertEquals(LayoutBucket.WIDE, bucketOnHost(840, 480))   // 6x4 inner
        assertEquals(LayoutBucket.WIDE, bucketOnHost(700, 600))   // 5x5 inner
    }

    @Test
    fun `measured emulator placements get a layout close to their real size`() {
        // Pixel Fold emulator, 420 dpi, Pixel Launcher, 4x4 widget (see smoke results).
        assertEquals(WidgetLayout.Square, hostPick(DpSize(390.dp, 380.dp)))     // inner screen
        assertEquals(WidgetLayout.TallLarge, hostPick(DpSize(373.dp, 419.dp)))  // cover screen
        assertEquals(WidgetLayout.TallMid, hostPick(DpSize(280.dp, 370.dp)))    // 3x3 cover
        // The inner 4x4 is tall enough for the stats row (shown from 260dp in the wide layout).
        assertTrue(WidgetLayout.Square.height >= 260.dp)
    }

    @Test
    fun `design size follows the platform rule, with its 1dp rounding tolerance`() {
        assertEquals(WidgetLayout.Tall, hostPick(DpSize(179.5.dp, 279.5.dp)))
        assertEquals(WidgetLayout.Small, hostPick(DpSize(178.dp, 400.dp)))  // too narrow for Tall
        assertEquals(WidgetLayout.Small, hostPick(DpSize(60.dp, 60.dp)))    // nothing fits: smallest
        assertEquals(WidgetLayout.WideXL, hostPick(DpSize(900.dp, 500.dp)))
    }

    @Test
    fun `row cap keeps the rows of one update within budget`() {
        // Sizes the Fold emulator's launcher reported for one 4x4 widget.
        val fold = listOf(
            DpSize(373.dp, 419.dp), DpSize(373.dp, 414.dp), DpSize(324.dp, 459.dp),
            DpSize(684.dp, 274.dp), DpSize(390.dp, 381.dp),
        )
        val phone = listOf(DpSize(373.dp, 419.dp), DpSize(684.dp, 274.dp))
        val small = DpSize(150.dp, 160.dp)
        assertEquals(11, WidgetLayout.rowCap(fold))
        assertEquals(15, WidgetLayout.rowCap(fold.take(4)))
        // Portrait and landscape only: the whole watchlist fits.
        assertTrue(WidgetLayout.rowCap(phone) >= Symbols.MAX_WATCHLIST)
        // A 2x2 shows no list, so it costs little and takes no share of the rows.
        assertTrue(WidgetLayout.rowCap(phone + small) >= Symbols.MAX_WATCHLIST)
        assertTrue(WidgetLayout.rowCap(listOf(small)) >= Symbols.MAX_WATCHLIST)
        assertTrue(WidgetLayout.rowCap(emptyList()) >= Symbols.MAX_WATCHLIST)
        // Ever more sizes: fewer rows each, never below 6.
        assertEquals(6, WidgetLayout.rowCap(List(12) { DpSize((400 + it).dp, 420.dp) }))
    }

    @Test
    fun `rows shown stop at the cap, the last one counting the rest`() {
        assertEquals(10, WidgetLayout.rowsShown(10, 11))
        assertEquals(11, WidgetLayout.rowsShown(11, 11))
        assertEquals(11, WidgetLayout.rowsShown(30, 11))
    }
}
