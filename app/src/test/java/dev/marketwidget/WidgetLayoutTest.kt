package dev.marketwidget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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

    /**
     * Mirrors how Android 12+ picks among responsive layouts: the declared size that fits inside
     * the widget with the smallest squared distance, else the smallest declared size.
     */
    private fun hostPick(actual: DpSize): DpSize {
        val fitting = WidgetLayout.sizes.filter { it.width <= actual.width && it.height <= actual.height }
        if (fitting.isEmpty()) return WidgetLayout.sizes.minBy { it.width.value * it.height.value }
        return fitting.minBy {
            val dw = actual.width.value - it.width.value
            val dh = actual.height.value - it.height.value
            dw * dw + dh * dh
        }
    }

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
}
