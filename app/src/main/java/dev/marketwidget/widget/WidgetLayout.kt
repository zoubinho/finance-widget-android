package dev.marketwidget.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

enum class LayoutBucket { SMALL, TALL, WIDE }

/**
 * Sizes declared to `SizeMode.Responsive`. The launcher picks, for the widget's real size, the
 * declared size that fits with the smallest squared distance, so these are spread to land each
 * common Pixel Fold placement in the intended bucket:
 *
 *  - 2x2 anywhere                    -> Small
 *  - 3x3 / 3x4 / 4x4 on cover screen -> Tall or TallLarge
 *  - 4x2 / 5x2                       -> Wide
 *  - 6x4+ on the inner screen        -> WideLarge or WideXL
 */
object WidgetLayout {
    val Small = DpSize(110.dp, 110.dp)
    val Tall = DpSize(180.dp, 280.dp)
    val TallLarge = DpSize(300.dp, 400.dp)
    val Wide = DpSize(360.dp, 220.dp)
    val WideLarge = DpSize(560.dp, 300.dp)
    val WideXL = DpSize(760.dp, 420.dp)

    val sizes: Set<DpSize> = setOf(Small, Tall, TallLarge, Wide, WideLarge, WideXL)

    fun bucketFor(size: DpSize): LayoutBucket = when {
        size.width < 170.dp || size.height < 170.dp -> LayoutBucket.SMALL
        size.width >= size.height * 1.2f -> LayoutBucket.WIDE
        else -> LayoutBucket.TALL
    }
}
