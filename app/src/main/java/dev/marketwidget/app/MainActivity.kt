package dev.marketwidget.app

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels

/**
 * The app screen: watchlist editor and settings. Opened from the launcher, from the widget's edit
 * icon, and as the widget configuration activity (reconfigure from the home screen). Placing a
 * widget does not open it: configuration is optional, the shared watchlist is ready as it is.
 */
class MainActivity : ComponentActivity() {
    private val vm: ConfigViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE && widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            // OK from the start: backing out must not remove the widget.
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        }
        val forWidget = widgetId != AppWidgetManager.INVALID_APPWIDGET_ID
        setContent {
            AppTheme {
                ConfigScreen(vm, showDone = forWidget, onDone = {
                    vm.finishEditing()
                    finish()
                })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    companion object {
        /** From a widget's edit icon: the screen shows Done, which returns to the home screen. */
        fun intentFor(context: Context, appWidgetId: Int): Intent =
            Intent(context, MainActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
