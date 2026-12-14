package dev.marketwidget.work

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.marketwidget.data.Connectivity
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.MarketRepository.Outcome
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.MarketWidget

/**
 * Fetches one (symbol, range) after a tap, writes the cache, and re-renders every widget. It has
 * no network constraint: it runs at once and, when it cannot fetch, records why, so the widget
 * says "No connection" instead of waiting silently for Android to report a network.
 */
class RefreshFocusWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val symbol = inputData.getString(KEY_SYMBOL) ?: return Result.failure()
        val range = ChartRange.fromKey(inputData.getString(KEY_RANGE))
        val repo = MarketRepository.get(applicationContext)
        val outcome = if (Connectivity.isOnline(applicationContext)) {
            repo.refreshFocus(symbol, range)
        } else {
            repo.recordFailure(symbol, listOf(range), "No connection")
            Outcome.NETWORK_ERROR
        }
        if (outcome == Outcome.NETWORK_ERROR) {
            Connectivity.dataSaverHint(applicationContext)?.let { repo.recordFailure(symbol, listOf(range), it) }
        }
        // Re-render on failure too, so the chart area shows the reason.
        if (outcome != Outcome.FRESH) MarketWidget().updateAll(applicationContext)
        return when (outcome) {
            // Offline or a dropped connection: a few quick retries (see RefreshScheduler); not a 429.
            Outcome.NETWORK_ERROR -> if (runAttemptCount < 3) Result.retry() else Result.success()
            else -> Result.success()
        }
    }

    companion object {
        const val KEY_SYMBOL = "symbol"
        const val KEY_RANGE = "range"
    }
}
