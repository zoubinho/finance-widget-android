package dev.marketwidget.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.marketwidget.model.ChartRange
import java.util.concurrent.TimeUnit

/** All WorkManager scheduling in one place. WorkManager owns refresh; the widget XML has updatePeriodMillis=0. */
object RefreshScheduler {
    private const val PERIODIC = "periodic-refresh"
    private const val REFRESH_ALL = "refresh-all"

    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** After a tap: fetch the focused symbol and range now (expedited; no foreground service on API 31+). */
    fun refreshFocus(context: Context, symbol: String, range: ChartRange) {
        val request = OneTimeWorkRequestBuilder<RefreshFocusWorker>()
            .setInputData(workDataOf(RefreshFocusWorker.KEY_SYMBOL to symbol, RefreshFocusWorker.KEY_RANGE to range.name))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // KEEP: repeated taps on the same symbol and range share one fetch.
        WorkManager.getInstance(context)
            .enqueueUniqueWork("focus:$symbol:${range.name}", ExistingWorkPolicy.KEEP, request)
    }

    /** One list refresh now: on widget placement, boot, app start, or "Refresh now" ([force]). */
    fun refreshAll(context: Context, force: Boolean) {
        val request = OneTimeWorkRequestBuilder<ListRefreshWorker>()
            .setInputData(workDataOf(ListRefreshWorker.KEY_FORCE to force))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            REFRESH_ALL,
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /** Every 15 minutes (Android's minimum) while a network is connected. Idempotent. */
    fun ensurePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<ListRefreshWorker>(15, TimeUnit.MINUTES)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Last widget removed: stop background work. */
    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(REFRESH_ALL)
        }
    }
}
