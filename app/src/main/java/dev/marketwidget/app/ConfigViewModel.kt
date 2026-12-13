package dev.marketwidget.app

import android.app.Application
import android.app.UiModeManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.marketwidget.BuildConfig
import dev.marketwidget.data.AddResult
import dev.marketwidget.data.EndpointCheck
import dev.marketwidget.data.MarketRepository
import dev.marketwidget.data.MarketRepository.LookUp
import dev.marketwidget.data.RateLimitedException
import dev.marketwidget.data.Symbols
import dev.marketwidget.data.WatchlistEdits
import dev.marketwidget.data.store.AppSettings
import dev.marketwidget.data.store.CacheSnapshot
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.data.yahoo.YahooQuoteProvider
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.Quote
import dev.marketwidget.model.SymbolMatch
import dev.marketwidget.widget.Format
import dev.marketwidget.widget.MarketWidget
import dev.marketwidget.widget.MarketWidgetReceiver
import dev.marketwidget.work.RefreshScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** Writes that must finish even if the screen closes right after a tap (add, remove, reorder…). */
internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

data class EditRow(val symbol: String, val quote: Quote?)

data class SearchUi(
    val query: String = "",
    val matches: List<SymbolMatch> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    /** The query as a symbol, if it looks like one: offered as "Add as typed". */
    val typed: String? = null,
)

data class StatusUi(
    val lastSuccessMillis: Long = 0,
    val source: String? = null,
    val lastError: String? = null,
    val lastErrorMillis: Long = 0,
    val pausedUntil: Long? = null,
    val priced: Int = 0,
    val total: Int = 0,
    val refreshing: Boolean = false,
)

class UiMessage(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null)

class ConfigViewModel(app: Application) : AndroidViewModel(app) {
    private val context get() = getApplication<Application>()
    private val repo = MarketRepository.get(app)

    private val snapshot: StateFlow<CacheSnapshot?> =
        repo.snapshots.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** While a row is dragged: the order on screen. Stored once, on drop. */
    private val dragOrder = MutableStateFlow<List<String>?>(null)

    /** Null until the watchlist has loaded. */
    val rows: StateFlow<List<EditRow>?> = combine(snapshot, dragOrder) { snap, drag ->
        snap?.let { s -> (drag ?: s.symbols).map { EditRow(it, s.quote(it)) } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val settings: StateFlow<AppSettings?> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    private fun say(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
        _messages.trySend(UiMessage(text, action, onAction))
    }

    private fun updateWidgets() = appScope.launch { MarketWidget().updateAll(context) }

    // ---- search and add ----

    var query by mutableStateOf("")
        private set

    private val _search = MutableStateFlow(SearchUi())
    val search: StateFlow<SearchUi> = _search
    private var searchJob: Job? = null

    /** Symbols being added right now (typed ones are checked with Yahoo first). */
    private val _adding = MutableStateFlow<Set<String>>(emptySet())
    val adding: StateFlow<Set<String>> = _adding

    /** Typed symbols Yahoo does not know, with the message to show under "Add as typed". */
    private val _notFound = MutableStateFlow<Map<String, String>>(emptyMap())
    val notFound: StateFlow<Map<String, String>> = _notFound

    fun onQueryChange(text: String) {
        query = text
        searchJob?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            _search.value = SearchUi()
            return
        }
        val typed = Symbols.normalize(q)
        // Keep the previous matches on screen while the next search runs: no flicker while typing.
        _search.update { SearchUi(query = q, matches = it.matches, loading = true, typed = typed) }
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val next = try {
                // Distinct: the list keys on the symbol.
                SearchUi(q, repo.search(q).distinctBy { it.symbol }, loading = false, typed = typed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SearchUi(q, emptyList(), loading = false, error = searchError(e), typed = typed)
            }
            _search.value = next
        }
    }

    private fun searchError(e: Exception): String = when (e) {
        is RateLimitedException ->
            "Yahoo is rate-limiting this phone, so search is paused for a few minutes. You can still add a full symbol."
        is IOException -> "No connection. You can still add a full symbol; its price loads once you are online."
        else -> "Search failed (${YahooQuoteProvider.describe(e)}). You can still add a full symbol."
    }

    fun addMatch(match: SymbolMatch) = add(match.symbol, check = false)

    /** A symbol typed by hand: ask Yahoo first, so a typo never reaches the widget. */
    fun addTyped(symbol: String) = add(symbol, check = true)

    private fun add(symbol: String, check: Boolean) {
        if (symbol in _adding.value) return
        _adding.update { it + symbol }
        _notFound.update { it - symbol }
        appScope.launch {
            try {
                var note = ""
                var cached = false
                if (check) {
                    when (val r = repo.lookUp(symbol)) {
                        is LookUp.NotFound -> {
                            _notFound.update { it + (symbol to "Yahoo has no data for $symbol. Check the suffix below.") }
                            return@launch
                        }
                        is LookUp.Unverified -> note = " (not checked: ${r.reason})"
                        is LookUp.Found -> cached = true
                    }
                }
                when (repo.addSymbol(symbol)) {
                    AddResult.ADDED -> {
                        say("Added $symbol$note")
                        if (!cached) RefreshScheduler.refreshFocus(context, symbol, ChartRange.D1)
                        MarketWidget().updateAll(context)
                    }
                    AddResult.ALREADY_THERE -> say("$symbol is already on the watchlist")
                    AddResult.FULL -> say("The watchlist holds up to ${Symbols.MAX_WATCHLIST} symbols. Remove one first.")
                    AddResult.INVALID -> say("“$symbol” is not a Yahoo symbol")
                }
            } finally {
                _adding.update { it - symbol }
            }
        }
    }

    // ---- remove and reorder ----

    fun remove(symbol: String) {
        appScope.launch {
            val index = repo.removeSymbol(symbol)
            if (index < 0) return@launch
            MarketWidget().updateAll(context)
            say("Removed $symbol", action = "Undo") {
                appScope.launch {
                    repo.restoreSymbol(symbol, index)
                    RefreshScheduler.refreshFocus(context, symbol, ChartRange.D1)
                    MarketWidget().updateAll(context)
                }
            }
        }
    }

    /** Counts drags, so a drop still being saved never clears the order of a newer drag. */
    @Volatile private var dragId = 0

    fun startDrag() {
        dragId++
        dragOrder.value = rows.value?.map { it.symbol }
    }

    /** The dragged row passed over [target]: take its place on screen. */
    fun dragOver(symbol: String, target: String) {
        dragOrder.update { order -> (order ?: snapshot.value?.symbols)?.let { WatchlistEdits.move(it, symbol, target) } }
    }

    fun endDrag() {
        val wanted = dragOrder.value ?: return
        val id = dragId
        if (wanted == snapshot.value?.symbols) {
            dragOrder.value = null // dropped where it started
            return
        }
        appScope.launch {
            val stored = repo.reorder(wanted)
            // Drop the on-screen order only once the store shows the new one: no jump back.
            withTimeoutOrNull(2_000) { snapshot.first { it?.symbols == stored } }
            if (dragId == id) dragOrder.value = null
            if (stored == wanted) {
                MarketWidget().updateAll(context)
            } else {
                say("The watchlist changed meanwhile; order not saved")
            }
        }
    }

    /** "Move up" / "Move down" accessibility actions. */
    fun moveBy(symbol: String, delta: Int) {
        val list = rows.value?.map { it.symbol } ?: return
        val target = list.getOrNull(list.indexOf(symbol) + delta) ?: return
        appScope.launch {
            repo.reorder(WatchlistEdits.move(list, symbol, target))
            MarketWidget().updateAll(context)
        }
    }

    // ---- widget settings ----

    fun setDefaultRange(range: ChartRange) {
        appScope.launch {
            repo.setDefaultRange(range)
            MarketWidget().updateAll(context)
            // Fetches the new range's chart for widgets that follow the default.
            RefreshScheduler.refreshAll(context, force = false)
        }
    }

    fun setTheme(mode: ThemeMode) {
        appScope.launch {
            repo.setTheme(mode)
            MarketWidget().updateAll(context)
            // This screen follows the same choice; the system keeps it per app.
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                when (mode) {
                    ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
                },
            )
        }
    }

    val canPinWidget: Boolean =
        context.getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported == true

    fun pinWidget() {
        context.getSystemService(AppWidgetManager::class.java)
            ?.requestPinAppWidget(ComponentName(context, MarketWidgetReceiver::class.java), null, null)
    }

    private val _widgetCount = MutableStateFlow(0)
    val widgetCount: StateFlow<Int> = _widgetCount

    fun onResume() {
        viewModelScope.launch {
            val count = GlanceAppWidgetManager(context).getGlanceIds(MarketWidget::class.java).size
            _widgetCount.value = count
            // Background refresh only while a widget is placed (the receiver cancels it on removal).
            if (count > 0) RefreshScheduler.ensurePeriodic(context)
            // Prices for this screen: only symbols whose market is open or never fetched.
            RefreshScheduler.refreshAll(context, force = false)
        }
    }

    /** Done, from a widget's edit icon or configuration: redraw every widget, then leave. */
    fun finishEditing() {
        updateWidgets()
    }

    // ---- data status ----

    private val refreshingSince = MutableStateFlow<Long?>(null)

    private val ticker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(10_000)
        }
    }

    val status: StateFlow<StatusUi> =
        combine(repo.status.changes(), snapshot, refreshingSince, ticker) { _, snap, since, _ ->
            val s = repo.status
            val now = System.currentTimeMillis()
            val answered = since != null && maxOf(s.lastSuccessMillis, s.lastErrorMillis) >= since
            StatusUi(
                lastSuccessMillis = s.lastSuccessMillis,
                source = s.lastSource,
                lastError = s.lastError,
                lastErrorMillis = s.lastErrorMillis,
                pausedUntil = s.rateLimitedUntil.takeIf { s.isRateLimited(now) },
                priced = snap?.symbols?.count { snap.quote(it)?.price != null } ?: 0,
                total = snap?.symbols?.size ?: 0,
                refreshing = since != null && !answered && now - since < REFRESH_SPINNER_MS,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatusUi())

    fun refreshNow() {
        val now = System.currentTimeMillis()
        if (repo.status.isRateLimited(now)) {
            say("Paused after a Yahoo rate limit until ${Format.time(repo.status.rateLimitedUntil)}. Cached prices stay on the widget.")
            return
        }
        refreshingSince.value = now
        RefreshScheduler.refreshAll(context, force = true)
    }

    // ---- diagnostics ----

    private val _checkLines = MutableStateFlow<List<String>>(emptyList())
    val checkLines: StateFlow<List<String>> = _checkLines
    private var checkJob: Job? = null

    fun runEndpointCheck() {
        if (checkJob?.isActive == true) return
        _checkLines.value = listOf("Checking…")
        checkJob = viewModelScope.launch(Dispatchers.Default) {
            if (BuildConfig.DEBUG) withContext(Dispatchers.IO) { MarketRepository.httpLogDir(context).mkdirs() }
            val lines = mutableListOf<String>()
            EndpointCheck.run(repo.provider) { line ->
                synchronized(lines) {
                    lines += line
                    _checkLines.value = lines.toList()
                }
            }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 350L
        const val REFRESH_SPINNER_MS = 60_000L
    }
}
