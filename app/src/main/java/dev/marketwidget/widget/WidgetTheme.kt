package dev.marketwidget.widget

import android.R.color as sys
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.glance.color.ColorProviders
import androidx.glance.color.colorProviders
import androidx.glance.unit.ColorProvider
import dev.marketwidget.data.store.ThemeMode
import androidx.glance.color.ColorProvider as dayNight

/**
 * Widget colours per [ThemeMode].
 *
 * "Follow system" uses Glance's own dynamic theme, which switches with the phone's dark mode.
 * Forced Light and Dark reuse exactly the same Material You roles, but point each one straight at
 * the wallpaper tonal palette tone Glance uses in that mode (`android.R.color.system_*`, which
 * have no night variant). So a forced theme still follows the wallpaper colours; it just ignores
 * the phone's dark mode. Mapping copied from Glance 1.2's values-v31 / values-night-v31.
 */
object WidgetTheme {
    private fun r(id: Int): ColorProvider = ColorProvider(id)
    private fun fixed(argb: Long): ColorProvider = ColorProvider(Color(argb))

    val Light: ColorProviders = colorProviders(
        primary = r(sys.system_accent1_600),
        onPrimary = r(sys.system_accent1_0),
        primaryContainer = r(sys.system_accent1_100),
        onPrimaryContainer = r(sys.system_accent1_900),
        secondary = r(sys.system_accent2_600),
        onSecondary = r(sys.system_accent2_0),
        secondaryContainer = r(sys.system_accent2_100),
        onSecondaryContainer = r(sys.system_accent2_900),
        tertiary = r(sys.system_accent3_600),
        onTertiary = r(sys.system_accent3_0),
        tertiaryContainer = r(sys.system_accent3_100),
        onTertiaryContainer = r(sys.system_accent3_900),
        error = fixed(0xFFB3261E),
        errorContainer = fixed(0xFFF9DEDC),
        onError = fixed(0xFFFFFFFF),
        onErrorContainer = fixed(0xFF410E0B),
        background = r(sys.system_neutral1_10),
        onBackground = r(sys.system_neutral1_900),
        surface = r(sys.system_neutral1_10),
        onSurface = r(sys.system_neutral1_900),
        surfaceVariant = r(sys.system_neutral2_100),
        onSurfaceVariant = r(sys.system_neutral2_700),
        outline = r(sys.system_neutral2_500),
        inverseOnSurface = r(sys.system_neutral1_50),
        inverseSurface = r(sys.system_neutral1_800),
        inversePrimary = r(sys.system_accent1_200),
        widgetBackground = r(sys.system_accent2_50),
    )

    val Dark: ColorProviders = colorProviders(
        primary = r(sys.system_accent1_200),
        onPrimary = r(sys.system_accent1_800),
        primaryContainer = r(sys.system_accent1_700),
        onPrimaryContainer = r(sys.system_accent1_100),
        secondary = r(sys.system_accent2_200),
        onSecondary = r(sys.system_accent2_800),
        secondaryContainer = r(sys.system_accent2_700),
        onSecondaryContainer = r(sys.system_accent2_100),
        tertiary = r(sys.system_accent3_200),
        onTertiary = r(sys.system_accent3_800),
        tertiaryContainer = r(sys.system_accent3_700),
        onTertiaryContainer = r(sys.system_accent3_100),
        error = fixed(0xFFF2B8B5),
        errorContainer = fixed(0xFF8C1D18),
        onError = fixed(0xFF601410),
        onErrorContainer = fixed(0xFFF2B8B5),
        background = r(sys.system_neutral1_900),
        onBackground = r(sys.system_neutral1_100),
        surface = r(sys.system_neutral1_900),
        onSurface = r(sys.system_neutral1_100),
        surfaceVariant = r(sys.system_neutral2_700),
        onSurfaceVariant = r(sys.system_neutral2_200),
        outline = r(sys.system_neutral2_400),
        inverseOnSurface = r(sys.system_neutral1_800),
        inverseSurface = r(sys.system_neutral1_100),
        inversePrimary = r(sys.system_accent1_600),
        widgetBackground = r(sys.system_accent2_800),
    )

    /** Null means Glance's default dynamic theme (follows the phone). */
    fun colorsFor(mode: ThemeMode): ColorProviders? = when (mode) {
        ThemeMode.SYSTEM -> null
        ThemeMode.LIGHT -> Light
        ThemeMode.DARK -> Dark
    }
}

/** Up/down text colours and chart colours, matching the widget theme. */
data class MarketPalette(val up: ColorProvider, val down: ColorProvider, val chart: ChartPalette) {
    companion object {
        private val UpDay = Color(0xFF137333)
        private val UpNight = Color(0xFF81C995)
        private val DownDay = Color(0xFFC5221F)
        private val DownNight = Color(0xFFF28B82)

        fun of(mode: ThemeMode): MarketPalette = when (mode) {
            ThemeMode.SYSTEM -> MarketPalette(dayNight(UpDay, UpNight), dayNight(DownDay, DownNight), ChartPalette.Neutral)
            ThemeMode.LIGHT -> MarketPalette(ColorProvider(UpDay), ColorProvider(DownDay), ChartPalette.Light)
            ThemeMode.DARK -> MarketPalette(ColorProvider(UpNight), ColorProvider(DownNight), ChartPalette.Dark)
        }
    }
}

val LocalMarketPalette = staticCompositionLocalOf { MarketPalette.of(ThemeMode.SYSTEM) }
