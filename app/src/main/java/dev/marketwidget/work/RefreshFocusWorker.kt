package dev.marketwidget.work

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.MarketRepository.Outcome
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.MarketWidget

/** Fetches one (symbol, range) after a tap, writes the cache, and re-renders every widget. */
class RefreshFocusWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val symbol = inputData.getString(KEY_SYMBOL) ?: return Result.failure()
        val range = ChartRange.fromKey(inputData.getString(KEY_RANGE))
        val outcome = MarketRepository.get(applicationContext).refreshFocus(symbol, range)
        if (outcome == Outcome.UPDATED) MarketWidget().updateAll(applicationContext)
        return when (outcome) {
            // A dropped connection is worth a couple of quick retries; a 429 is not.
            Outcome.NETWORK_ERROR -> if (runAttemptCount < 2) Result.retry() else Result.success()
            else -> Result.success()
        }
    }

    companion object {
        const val KEY_SYMBOL = "symbol"
        const val KEY_RANGE = "range"
    }
}
