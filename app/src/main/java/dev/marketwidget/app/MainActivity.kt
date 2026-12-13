package dev.marketwidget.app

import android.app.Activity
import android.app.UiModeManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.widget.Button
import android.widget.RadioGroup
import androidx.glance.appwidget.updateAll
import android.widget.TextView
import dev.marketwidget.BuildConfig
import dev.marketwidget.R
import dev.marketwidget.data.EndpointCheck
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.widget.Format
import dev.marketwidget.widget.MarketWidget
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
            Phase 3: chart and stats, staleness, widget theme.

            Check on the device:
            • 1D chart: the line fills the height; the previous close is a dashed line, or a
              "▲/▼ prev" label at the edge when it is far from today's range.
            • 1D runs across the whole session: during trading the line stops part-way.
            • Unfolded 4x4: stats row (Day / 52W / Vol) under the chart.
            • Cover screen 4x4: a taller chart, with a couple of list rows still visible.
            • Data older than 30 min while its market trades turns grey (try airplane mode).
            • Widget theme below: Follow system, Light or Dark.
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
        setUpThemePicker()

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

    private val themeButtons = mapOf(
        ThemeMode.SYSTEM to R.id.theme_system,
        ThemeMode.LIGHT to R.id.theme_light,
        ThemeMode.DARK to R.id.theme_dark,
    )

    private fun setUpThemePicker() {
        val group = findViewById<RadioGroup>(R.id.theme)
        scope.launch {
            val current = repo.settings().theme
            group.check(themeButtons.getValue(current))
            group.setOnCheckedChangeListener { _, id ->
                val mode = themeButtons.entries.first { it.value == id }.key
                scope.launch {
                    repo.setTheme(mode)
                    MarketWidget().updateAll(applicationContext)
                    // The same choice for this screen; the system keeps it per app.
                    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                        when (mode) {
                            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
                        },
                    )
                }
            }
        }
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
