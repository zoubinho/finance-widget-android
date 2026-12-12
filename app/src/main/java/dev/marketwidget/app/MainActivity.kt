package dev.marketwidget.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import dev.marketwidget.R
import dev.marketwidget.widget.MarketWidgetReceiver

/**
 * Phase 1 placeholder. Phase 4 replaces it with the Compose watchlist editor, which will also be
 * registered as the widget configuration activity.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<TextView>(R.id.body).text = """
            Phase 1: interaction spike with demo data (invented prices, not market data).

            Check on the device:
            • Tap a list row: focus switches inside the widget, no app opens.
            • Tap 1D / 5D / 1M / 1Y: the chart changes in place.
            • Resize to 2x2: tap cycles to the next symbol.
            • Place a second widget: each keeps its own focus and range.
            • Check folded (cover screen) and unfolded.
        """.trimIndent()

        val manager = getSystemService(AppWidgetManager::class.java)
        findViewById<Button>(R.id.pin_widget).apply {
            isEnabled = manager.isRequestPinAppWidgetSupported
            setOnClickListener {
                manager.requestPinAppWidget(ComponentName(this@MainActivity, MarketWidgetReceiver::class.java), null, null)
            }
        }

        val info = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.version).text = "Version ${info.versionName}"
    }
}
