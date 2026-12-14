package dev.marketwidget.debug

import android.appwidget.AppWidgetManager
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
 * total and per size the launcher reported (exact mode composes one layout per reported size).
 * The system drops an update over roughly 500 KB (binder limit for one-way calls; it showed as
 * TransactionTooLargeException and a frozen widget), so the smoke test checks these numbers.
 * Bitmaps travel in shared memory and barely count.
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
                val glance = GlanceAppWidgetManager(context)
                for (id in glance.getGlanceIds(MarketWidget::class.java)) {
                    // Pass the bound widget's options: with an empty bundle Glance composes only
                    // the minimum size.
                    val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(glance.getAppWidgetId(id))
                    val reported = WidgetLayout.reportedSizes(options)
                    val parts = mutableListOf<String>()
                    for (s in reported) {
                        val kb = bytes(widget.compose(context, id, size = s)) / 1024
                        val design = WidgetLayout.designFor(s)
                        parts += "${s.width.value.toInt()}x${s.height.value.toInt()}" +
                            "(${WidgetLayout.bucketFor(design).name.lowercase()} " +
                            "${design.width.value.toInt()}x${design.height.value.toInt()})=${kb}K"
                    }
                    val sizes = parts.joinToString(" ")
                    val total = bytes(widget.compose(context, id, options = options))
                    val cap = WidgetLayout.rowCap(reported)
                    Log.i(
                        TAG,
                        "symbols=$symbols rows=${WidgetLayout.rowsShown(symbols, cap)} total=$total bytes " +
                            "(${total / 1024} KB) rowCap=$cap sizes=${reported.size} per size: $sizes",
                    )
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
