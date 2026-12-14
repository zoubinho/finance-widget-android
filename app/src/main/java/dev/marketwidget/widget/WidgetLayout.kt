package dev.marketwidget.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.util.SizeF
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

enum class LayoutBucket { SMALL, TALL, WIDE }

/**
 * How the widget picks its layout.
 *
 * The widget runs in `SizeMode.Exact`: it composes once per size the launcher reports it can be
 * shown at (on the Pixel Fold: the cover and the inner screen) and sizes everything, the chart
 * bitmap included, to that real size. `SizeMode.Responsive` sent a layout for every declared size
 * in each update, each with its own copy of the list rows; at 12 symbols that went past the
 * ~500 KB Android accepts for one widget update and the launcher froze the widget.
 *
 * The tuned sizes below still decide the layout: a real size gets the bucket and the fixed
 * choices (stats row, price size) of the tuned size Android 12+ would have picked for it, which
 * is the declared size that fits with the smallest squared distance. Measured on the Pixel Fold
 * emulator at 420 dpi:
 *
 *  - 2x2 anywhere                         -> Small
 *  - 3x3 cover (~280x370)                 -> TallMid
 *  - 4x4 cover (373x419), 3x4 inner       -> TallLarge
 *  - 4x4 inner (390x380)                  -> Square (wide layout with stats)
 *  - 4x2 / 5x2                            -> Wide
 *  - 6x4+ inner                           -> WideLarge or WideXL
 */
object WidgetLayout {
    val Small = DpSize(110.dp, 110.dp)
    val Tall = DpSize(180.dp, 280.dp)
    val TallMid = DpSize(260.dp, 340.dp)
    val TallLarge = DpSize(340.dp, 400.dp)
    val Square = DpSize(380.dp, 340.dp)
    val Wide = DpSize(360.dp, 220.dp)
    val WideLarge = DpSize(560.dp, 300.dp)
    val WideXL = DpSize(760.dp, 420.dp)

    val sizes: Set<DpSize> = setOf(Small, Tall, TallMid, TallLarge, Square, Wide, WideLarge, WideXL)

    /**
     * Budget for one update. Android refuses one above ~500 KB (seen at 545 KB: the launcher then
     * froze the widget), and updates of several widgets can be in flight to the launcher at once.
     */
    const val UPDATE_BUDGET_BYTES = 340 * 1024

    // Measured on the Pixel Fold emulator (Glance 1.2, API 37): a list row costs about 4 KB in
    // each size that shows the list, a list size without rows about 19 KB, a 2x2 about 4 KB.
    private const val ROW_BYTES = 4_200
    private const val LIST_SIZE_BYTES = 20_000
    private const val SMALL_SIZE_BYTES = 6_000
    private const val MIN_ROWS = 6

    fun bucketFor(size: DpSize): LayoutBucket = when {
        size.width < 170.dp || size.height < 170.dp -> LayoutBucket.SMALL
        size.width >= size.height * 1.1f -> LayoutBucket.WIDE
        else -> LayoutBucket.TALL
    }

    /** The tuned size that Android 12+ would show at [actual] (as `RemoteViews` picks it). */
    fun designFor(actual: DpSize): DpSize {
        val fitting = sizes.filter { fitsIn(it, actual) }
        if (fitting.isEmpty()) return sizes.minBy { it.width.value * it.height.value }
        return fitting.minBy {
            val dw = actual.width.value - it.width.value
            val dh = actual.height.value - it.height.value
            dw * dw + dh * dh
        }
    }

    // As in Glance and RemoteViews: a 1dp tolerance for rounding.
    private fun fitsIn(layout: DpSize, widget: DpSize) =
        ceil(widget.width.value) + 1 > layout.width.value && ceil(widget.height.value) + 1 > layout.height.value

    /**
     * The sizes Glance composes in exact mode: those the launcher reported in the widget's
     * options, or, without them, the portrait and landscape sizes from the min/max bounds.
     */
    @Suppress("DEPRECATION")
    fun reportedSizes(options: Bundle): List<DpSize> {
        val reported = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        if (!reported.isNullOrEmpty()) return reported.map { DpSize(it.width.dp, it.height.dp) }.distinct()
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        if (minW == 0 || maxW == 0 || minH == 0 || maxH == 0) return emptyList()
        return listOf(DpSize(minW.dp, maxH.dp), DpSize(maxW.dp, minH.dp)).distinct()
    }

    /**
     * How many list rows each size may show, given all the sizes composed in one update. The Fold
     * launcher reports 4 to 5 sizes (cover and inner screen, portrait and landscape), which leaves
     * room for about 11 rows; a phone reporting 2 gets 36, more than the watchlist holds.
     */
    fun rowCap(composed: List<DpSize>): Int {
        val withList = composed.count { bucketFor(designFor(it)) != LayoutBucket.SMALL }
        // Nothing reported: Glance composes a single size.
        val lists = withList.coerceAtLeast(1)
        val spare = UPDATE_BUDGET_BYTES - (composed.size - withList) * SMALL_SIZE_BYTES - lists * LIST_SIZE_BYTES
        return (spare / (lists * ROW_BYTES)).coerceAtLeast(MIN_ROWS)
    }

    /** Rows a list shows for [symbols] under [rowCap]: the last one says how many are left out. */
    fun rowsShown(symbols: Int, rowCap: Int): Int = minOf(symbols, rowCap)
}
