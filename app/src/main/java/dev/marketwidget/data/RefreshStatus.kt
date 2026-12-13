package dev.marketwidget.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Last successful refresh, last error, and the 429 back-off gate. Small and read by the app
 * screen, so plain SharedPreferences.
 */
class RefreshStatus(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("refresh_status", Context.MODE_PRIVATE)

    val lastSuccessMillis: Long get() = prefs.getLong(LAST_SUCCESS, 0)
    val lastError: String? get() = prefs.getString(LAST_ERROR, null)
    val lastErrorMillis: Long get() = prefs.getLong(LAST_ERROR_AT, 0)
    val lastSource: String? get() = prefs.getString(LAST_SOURCE, null)
    val rateLimitedUntil: Long get() = prefs.getLong(LIMITED_UNTIL, 0)

    fun onSuccess(now: Long, source: String? = null) {
        prefs.edit().putLong(LAST_SUCCESS, now).putInt(STRIKES, 0).apply {
            if (source != null) putString(LAST_SOURCE, source)
        }.apply()
    }

    fun onError(now: Long, message: String) {
        prefs.edit().putString(LAST_ERROR, message).putLong(LAST_ERROR_AT, now).apply()
    }

    /**
     * After a 429, stop all requests until the server's Retry-After, or else 1, 2, 4… up to 30
     * minutes on repeated 429s. Cached data keeps showing meanwhile.
     */
    fun onRateLimited(now: Long, retryAfterSec: Long?) {
        val strikes = prefs.getInt(STRIKES, 0)
        val backoffMs = retryAfterSec?.times(1000)?.coerceIn(30_000, MAX_BACKOFF_MS)
            ?: (60_000L shl strikes.coerceAtMost(5)).coerceAtMost(MAX_BACKOFF_MS)
        prefs.edit()
            .putInt(STRIKES, strikes + 1)
            .putLong(LIMITED_UNTIL, now + backoffMs)
            .putString(LAST_ERROR, "Rate limited (HTTP 429), pausing requests")
            .putLong(LAST_ERROR_AT, now)
            .apply()
    }

    fun isRateLimited(now: Long): Boolean = now < rateLimitedUntil

    /** Emits once now and after every change (workers run in this process). */
    fun changes(): Flow<Unit> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        send(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private companion object {
        const val LAST_SUCCESS = "last_success"
        const val LAST_ERROR = "last_error"
        const val LAST_ERROR_AT = "last_error_at"
        const val LAST_SOURCE = "last_source"
        const val LIMITED_UNTIL = "rate_limited_until"
        const val STRIKES = "rate_limit_strikes"
        const val MAX_BACKOFF_MS = 30 * 60_000L
    }
}
