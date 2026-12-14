package dev.marketwidget.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Parcel
import android.util.Log
import android.widget.RemoteViews
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.widget.MarketWidget
import dev.marketwidget.widget.WidgetLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Debug builds only. Logs the size of the update each placed widget sends to the launcher, in
 * total and per responsive size. The system drops an update over roughly 500 KB (binder limit
 * for one-way calls; it showed as TransactionTooLargeException and a frozen widget), so the smoke
 * test checks these numbers. Bitmaps travel in shared memory and barely count.
 *
 *   adb shell am broadcast -n dev.marketwidget/.debug.PayloadReceiver
 *   adb logcat -d -s WidgetPayload
 */
class PayloadReceiver : BroadcastReceiver() {
    @OptIn(ExperimentalGlanceApi::class)
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val symbols = MarketRepository.get(context).watchlist().size
                val widget = MarketWidget()
                for (id in GlanceAppWidgetManager(context).getGlanceIds(MarketWidget::class.java)) {
                    val parts = mutableListOf<String>()
                    for (s in WidgetLayout.sizes) {
                        val kb = bytes(widget.compose(context, id, size = s)) / 1024
                        parts += "${s.width.value.toInt()}x${s.height.value.toInt()}=${kb}K"
                    }
                    val sizes = parts.joinToString(" ")
                    val total = bytes(widget.compose(context, id))
                    Log.i(TAG, "symbols=$symbols total=$total bytes (${total / 1024} KB) per size: $sizes")
                }
            } catch (e: Exception) {
                Log.e(TAG, "measure failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private fun bytes(views: RemoteViews): Int {
        val p = Parcel.obtain()
        return try {
            views.writeToParcel(p, 0)
            p.dataSize()
        } finally {
            p.recycle()
        }
    }

    private companion object {
        const val TAG = "WidgetPayload"
    }
}
