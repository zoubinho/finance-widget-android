package dev.marketwidget.widget

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.action.ActionParameters
import dev.marketwidget.model.ChartRange

/** Per-widget UI state, stored with PreferencesGlanceStateDefinition (one file per widget). */
object WidgetKeys {
    val FocusedSymbol = stringPreferencesKey("focused_symbol")
    val Range = stringPreferencesKey("range")
    /** The chart point last tapped, as [ChartProbe.encode]. */
    val Probe = stringPreferencesKey("chart_probe")
}

/** The range picked on this widget's chips, else the app's default range (set in the app). */
fun Preferences.rangeOr(default: ChartRange): ChartRange =
    this[WidgetKeys.Range]?.let(ChartRange::fromKey) ?: default

/** This widget's id, so its edit icon can tell the app screen which widget opened it. */
val LocalAppWidgetId = staticCompositionLocalOf { android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID }

object WidgetParams {
    val Symbol = ActionParameters.Key<String>("symbol")
    val Range = ActionParameters.Key<String>("range")
    val Strip = ActionParameters.Key<Int>("strip")
}

/**
 * A tap on the chart. A widget gets no touch position, so the chart is covered by [STRIPS]
 * invisible tap zones side by side; the tapped zone's centre picks the nearest data point. Tied to
 * the symbol and range it was made on, and forgotten after [LIFETIME_MS] (at the next redraw).
 */
data class ChartProbe(val strip: Int, val symbol: String, val range: ChartRange, val atMillis: Long) {
    /** Centre of the tapped zone, 0..1 across the chart. */
    val x: Double get() = (strip + 0.5) / STRIPS

    fun isFor(symbol: String?, range: ChartRange, nowMillis: Long): Boolean =
        this.symbol == symbol && this.range == range && nowMillis - atMillis in 0 until LIFETIME_MS

    fun encode(): String = "$strip;${range.name};$atMillis;$symbol"

    companion object {
        const val STRIPS = 24
        const val LIFETIME_MS = 5 * 60_000L

        fun decode(value: String?): ChartProbe? {
            val parts = value?.split(';', limit = 4) ?: return null
            if (parts.size != 4) return null
            val strip = parts[0].toIntOrNull()?.takeIf { it in 0 until STRIPS } ?: return null
            val range = ChartRange.entries.firstOrNull { it.name == parts[1] } ?: return null
            val at = parts[2].toLongOrNull() ?: return null
            return ChartProbe(strip, parts[3].ifEmpty { return null }, range, at)
        }

        /** A tap on [strip]: mark that point, or clear the mark if that zone is the one shown. */
        fun afterTap(current: ChartProbe?, strip: Int, symbol: String, range: ChartRange, nowMillis: Long): ChartProbe? {
            val shown = current?.takeIf { it.isFor(symbol, range, nowMillis) }
            return if (shown?.strip == strip) null else ChartProbe(strip, symbol, range, nowMillis)
        }

        /** Change from a past value to the latest one, in percent: "+2.1%" = up 2.1% since then. */
        fun changeToLatest(value: Double, latest: Double): Double? =
            if (value == 0.0) null else (latest - value) / value * 100.0
    }
}
