package dev.marketwidget.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

enum class LayoutBucket { SMALL, TALL, WIDE }

/**
 * Sizes declared to `SizeMode.Responsive`. The launcher picks, for the widget's real size, the
 * declared size that fits with the smallest squared distance, and the widget lays out (and sizes
 * its chart bitmap) for that declared size, not the real one. So sizes sit just under the common
 * Pixel Fold placements (measured on the emulator at 420 dpi):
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

    fun bucketFor(size: DpSize): LayoutBucket = when {
        size.width < 170.dp || size.height < 170.dp -> LayoutBucket.SMALL
        size.width >= size.height * 1.1f -> LayoutBucket.WIDE
        else -> LayoutBucket.TALL
    }
}
