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
}

/** The range picked on this widget's chips, else the app's default range (set in the app). */
fun Preferences.rangeOr(default: ChartRange): ChartRange =
    this[WidgetKeys.Range]?.let(ChartRange::fromKey) ?: default

/** This widget's id, so its edit icon can tell the app screen which widget opened it. */
val LocalAppWidgetId = staticCompositionLocalOf { android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID }

object WidgetParams {
    val Symbol = ActionParameters.Key<String>("symbol")
    val Range = ActionParameters.Key<String>("range")
}
