package dev.marketwidget.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.marketwidget.model.ChartRange
import kotlinx.coroutines.flow.first
import java.util.UUID
import java.util.concurrent.TimeUnit

/** All WorkManager scheduling in one place. WorkManager owns refresh; the widget XML has updatePeriodMillis=0. */
object RefreshScheduler {
    private const val PERIODIC = "periodic-refresh"
    // Renamed in 0.4.1, when these jobs lost their network constraint: a job of the old name could
    // still be waiting for that constraint and, with KEEP, would swallow every new request.
    private const val REFRESH_ALL = "refresh-all-2"
    private const val LEGACY_REFRESH_ALL = "refresh-all"
    private const val FOCUS_PREFIX = "fetch:"
    private const val FOCUS_TAG = "focus-fetch-2"

    /**
     * After a tap, or when a widget shows a chart it has no data for: fetch that symbol and range
     * now (expedited; no foreground service on API 31+). No network constraint: Android can hold
     * such a job back indefinitely (Data Saver, some VPNs) and the widget would show nothing, so
     * the worker checks the network itself and records why it could not fetch.
     */
    fun refreshFocus(context: Context, symbol: String, range: ChartRange) {
        val request = OneTimeWorkRequestBuilder<RefreshFocusWorker>()
            .setInputData(workDataOf(RefreshFocusWorker.KEY_SYMBOL to symbol, RefreshFocusWorker.KEY_RANGE to range.name))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            // Offline or a dropped connection: retry 10, 20, 30 s later, so a chart appears soon
            // after the network comes back. Taps in the meantime share this job (KEEP).
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .addTag(FOCUS_TAG)
            .build()
        // KEEP: repeated taps on the same symbol and range share one fetch.
        WorkManager.getInstance(context)
            .enqueueUniqueWork("$FOCUS_PREFIX$symbol:${range.name}", ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Cancel fetch jobs queued by 0.4.0 and earlier (see [REFRESH_ALL]), except [running] (the
     * caller, if it is one of them). Cheap; safe to repeat.
     */
    suspend fun cancelLegacyWork(context: Context, running: UUID? = null) {
        val wm = WorkManager.getInstance(context)
        val legacy = wm.getWorkInfosForUniqueWorkFlow(LEGACY_REFRESH_ALL).first() +
            wm.getWorkInfosByTagFlow(RefreshFocusWorker::class.java.name).first().filter { FOCUS_TAG !in it.tags }
        legacy.filter { !it.state.isFinished && it.id != running }.forEach { wm.cancelWorkById(it.id) }
    }

    /**
     * One list refresh now: on widget placement, boot, app start, or "Refresh now" ([force]).
     * No network constraint, for the same reason as [refreshFocus]: the worker checks itself.
     */
    fun refreshAll(context: Context, force: Boolean) {
        val request = OneTimeWorkRequestBuilder<ListRefreshWorker>()
            .setInputData(workDataOf(ListRefreshWorker.KEY_FORCE to force))
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            REFRESH_ALL,
            if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request,
        )
    }

    /**
     * Every 15 minutes (Android's minimum). No network constraint: offline runs re-render only, so
     * stale data gets greyed out. UPDATE keeps the schedule but applies a changed request to
     * installs that already have one.
     */
    fun ensurePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<ListRefreshWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Last widget removed: stop background work. */
    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC)
            cancelUniqueWork(REFRESH_ALL)
        }
    }
}
