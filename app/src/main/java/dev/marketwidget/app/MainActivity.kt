package dev.marketwidget.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import dev.marketwidget.BuildConfig
import dev.marketwidget.R
import dev.marketwidget.data.EndpointCheck
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.widget.Format
import dev.marketwidget.widget.MarketWidgetReceiver
import dev.marketwidget.work.RefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Placeholder screen until Phase 4 replaces it with the Compose watchlist editor (which will also
 * be the widget configuration activity). For now: pin the widget, see refresh status, refresh,
 * and check the Yahoo endpoints from this phone's network.
 */
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var checkJob: Job? = null
    private val repo by lazy { MarketRepository.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<TextView>(R.id.body).text = """
            Phase 2: live data from Yahoo Finance, cached on the phone, refreshed by WorkManager.

            Check on the device:
            • Prices fill in within a few seconds of placing the widget.
            • Tap a row: focus switches at once (cached), then fresh data within a few seconds.
            • Tap 1D / 5D / 1M / 1Y: the chart switches, fetching if not cached.
            • "as of" shows the exchange time of the price; a weekday means an earlier session.
            • Airplane mode: last values stay, no crash.
        """.trimIndent()

        val manager = getSystemService(AppWidgetManager::class.java)
        findViewById<Button>(R.id.pin_widget).apply {
            isEnabled = manager.isRequestPinAppWidgetSupported
            setOnClickListener {
                manager.requestPinAppWidget(ComponentName(this@MainActivity, MarketWidgetReceiver::class.java), null, null)
            }
        }
        findViewById<Button>(R.id.refresh_now).setOnClickListener {
            RefreshScheduler.refreshAll(this, force = true)
        }
        findViewById<Button>(R.id.check_endpoints).setOnClickListener { runEndpointCheck() }

        val info = packageManager.getPackageInfo(packageName, 0)
        findViewById<TextView>(R.id.version).text = "Version ${info.versionName}"

        RefreshScheduler.ensurePeriodic(this)
    }

    override fun onStart() {
        super.onStart()
        // Refresh the status line while visible; cheap local reads.
        scope.launch {
            while (isActive) {
                showStatus()
                delay(2_000)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        scope.coroutineContext[Job]?.children?.filter { it != checkJob }?.forEach { it.cancel() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun showStatus() {
        val s = repo.status
        val snap = withContext(Dispatchers.IO) { repo.snapshot() }
        val priced = snap.symbols.count { snap.quote(it)?.price != null }
        val now = System.currentTimeMillis()
        findViewById<TextView>(R.id.status).text = buildString {
            append("Quotes cached: $priced/${snap.symbols.size}\n")
            append("Last refresh: ${s.lastSuccessMillis.takeIf { it > 0 }?.let { Format.asOf(it) } ?: "never"}")
            s.lastSource?.let { append(" via $it") }
            s.lastError?.let { append("\nLast error (${Format.asOf(s.lastErrorMillis)}): $it") }
            if (s.isRateLimited(now)) append("\nPaused after HTTP 429 until ${Format.time(s.rateLimitedUntil)}")
        }
    }

    private fun runEndpointCheck() {
        if (checkJob?.isActive == true) return
        val out = findViewById<TextView>(R.id.check_result)
        out.text = "Checking…\n"
        checkJob = scope.launch {
            withContext(Dispatchers.IO) {
                if (BuildConfig.DEBUG) MarketRepository.httpLogDir(this@MainActivity).mkdirs()
            }
            val lines = mutableListOf<String>()
            withContext(Dispatchers.Default) {
                EndpointCheck.run(repo.provider) { line ->
                    runOnUiThread {
                        lines += line
                        out.text = lines.joinToString("\n")
                    }
                }
            }
        }
    }
}
