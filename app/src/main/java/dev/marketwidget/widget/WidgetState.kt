package dev.marketwidget.widget

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.action.ActionParameters

/** Per-widget UI state, stored with PreferencesGlanceStateDefinition (one file per widget). */
object WidgetKeys {
    val FocusedSymbol = stringPreferencesKey("focused_symbol")
    val Range = stringPreferencesKey("range")
}

object WidgetParams {
    val Symbol = ActionParameters.Key<String>("symbol")
    val Range = ActionParameters.Key<String>("range")
}
