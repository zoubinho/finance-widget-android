package dev.marketwidget.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.marketwidget.data.MarketHours
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.MarketRepository.Outcome
import dev.marketwidget.data.resolveFocus
import dev.marketwidget.model.ChartRange
import dev.marketwidget.widget.MarketWidget
import dev.marketwidget.widget.WidgetKeys
import dev.marketwidget.widget.rangeOr

/**
 * The periodic refresh (and its one-off "now" variant): list quotes for symbols whose market is
 * open or just closed, then the focused series of every widget instance.
 */
class ListRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val force = inputData.getBoolean(KEY_FORCE, false)
        // The periodic run has no network constraint, so it also runs offline: then it only
        // re-renders, which is what greys out data that has gone stale.
        if (!isOnline()) {
            MarketWidget().updateAll(applicationContext)
            return Result.success()
        }
        val repo = MarketRepository.get(applicationContext)
        repo.pruneCache() // symbols removed from the watchlist
        val snapshot = repo.snapshot()
        val now = System.currentTimeMillis()
        val watchlist = snapshot.watchlist()
        val due = if (force) watchlist else watchlist.filter { symbol ->
            val cached = snapshot.quote(symbol)
            // Placing a widget starts this and the first periodic run together: fetch once.
            val justFetched = cached != null && now - cached.fetchedAtMillis < MarketRepository.freshForMs(ChartRange.D1)
            !justFetched && MarketHours.shouldRefresh(symbol, cached, now)
        }

        val outcomes = mutableListOf(repo.refreshList(due))
        for ((symbol, range) in focusedPairs(watchlist, repo.settings().defaultRange)) {
            if (Outcome.RATE_LIMITED in outcomes) break
            // Closed markets keep their cached chart unless it was never fetched.
            if (force || symbol in due || snapshot.series(symbol, range) == null) {
                outcomes += repo.refreshFocus(symbol, range, force = force)
            }
        }
        // Always re-render: even without new data, staleness and "as of" may have changed.
        MarketWidget().updateAll(applicationContext)
        return Result.success()
    }

    private fun isOnline(): Boolean {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** (focused symbol, range) of every placed widget, deduplicated. */
    private suspend fun focusedPairs(watchlist: List<String>, defaultRange: ChartRange): Set<Pair<String, ChartRange>> {
        val ids = GlanceAppWidgetManager(applicationContext).getGlanceIds(MarketWidget::class.java)
        return ids.mapNotNull { id ->
            val prefs = MarketWidget().getAppWidgetState<Preferences>(applicationContext, id)
            val symbol = resolveFocus(watchlist, prefs[WidgetKeys.FocusedSymbol]) ?: return@mapNotNull null
            symbol to prefs.rangeOr(defaultRange)
        }.toSet()
    }

    companion object {
        const val KEY_FORCE = "force"
    }
}
