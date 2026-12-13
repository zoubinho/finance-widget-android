@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)

package dev.marketwidget.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.marketwidget.BuildConfig
import dev.marketwidget.R
import dev.marketwidget.data.Symbols
import dev.marketwidget.data.store.ThemeMode
import dev.marketwidget.model.ChartRange
import dev.marketwidget.model.SymbolMatch
import dev.marketwidget.widget.Format
import kotlinx.coroutines.flow.collectLatest

/**
 * The app screen, also the widget configuration activity: edit the shared watchlist (search,
 * add, remove, drag to reorder), widget settings, and data status. One column, at most 640 dp
 * wide, so it reads the same on the cover screen and unfolded.
 */
@Composable
fun ConfigScreen(vm: ConfigViewModel, showDone: Boolean, onDone: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        // A newer message replaces the one on screen.
        vm.messages.collectLatest { m ->
            val result = snackbar.showSnackbar(
                m.text,
                actionLabel = m.action,
                duration = if (m.action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) m.onAction?.invoke()
        }
    }
    val focus = LocalFocusManager.current
    // Leaving the search returns to the watchlist with the keyboard out of the way.
    val clearSearch = {
        vm.onQueryChange("")
        focus.clearFocus()
    }
    BackHandler(enabled = vm.query.isNotEmpty()) { clearSearch() }

    Scaffold(
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        topBar = {
            TopAppBar(
                title = { Text("Market Widget") },
                actions = {
                    if (showDone) TextButton(onClick = onDone) { Text("Done") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.imePadding()) },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                SearchField(vm, clearSearch)
                if (vm.query.isBlank()) MainList(vm) else SearchResults(vm)
            }
        }
    }
}

@Composable
private fun SearchField(vm: ConfigViewModel, clearSearch: () -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = vm.query,
        onValueChange = vm::onQueryChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("search_field"),
        placeholder = { Text("Search or type a symbol", maxLines = 1) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (vm.query.isNotEmpty()) {
                IconButton(onClick = clearSearch) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear search")
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

// ---- search mode ----

@Composable
private fun SearchResults(vm: ConfigViewModel) {
    val search by vm.search.collectAsState()
    val adding by vm.adding.collectAsState()
    val notFound by vm.notFound.collectAsState()
    val rows by vm.rows.collectAsState()
    val onList = rows.orEmpty().map { it.symbol }.toSet()
    val typed = search.typed?.takeIf { t -> search.matches.none { it.symbol == t } }
    // "7974.t" is a ticker: offer it first. "apple" is more likely a name: results first.
    val typedFirst = typed != null && (search.matches.isEmpty() || typed.any { it.isDigit() || it in ".^=-" })

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item("progress") {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp)) {
                if (search.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (typed != null && typedFirst) {
            item("typed") {
                val error = notFound[typed]
                ResultRow(
                    headline = AnnotatedString("Add “$typed” as typed"),
                    supporting = error ?: if (typed in onList) "Already on the watchlist" else "Checked with Yahoo before it is added",
                    supportingIsError = error != null,
                    state = rowState(typed, onList, adding),
                    addLabel = "Add $typed as typed",
                    onAdd = { vm.addTyped(typed) },
                )
            }
        }
        search.error?.let { message ->
            item("error") {
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        items(search.matches, key = { "match:" + it.symbol }) { match ->
            MatchRow(match, rowState(match.symbol, onList, adding)) { vm.addMatch(match) }
        }
        if (typed != null && !typedFirst) {
            item("typed") {
                val error = notFound[typed]
                ResultRow(
                    headline = AnnotatedString("Add “$typed” as typed"),
                    supporting = error ?: if (typed in onList) "Already on the watchlist" else "Checked with Yahoo before it is added",
                    supportingIsError = error != null,
                    state = rowState(typed, onList, adding),
                    addLabel = "Add $typed as typed",
                    onAdd = { vm.addTyped(typed) },
                )
            }
        }
        if (!search.loading && search.error == null && search.matches.isEmpty()) {
            item("none") {
                Text(
                    "No matches for “${search.query}”.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        item("help") {
            Text(
                Symbols.SUFFIX_HELP,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

private enum class AddState { CAN_ADD, ADDING, ON_LIST }

private fun rowState(symbol: String, onList: Set<String>, adding: Set<String>) = when {
    symbol in adding -> AddState.ADDING
    symbol in onList -> AddState.ON_LIST
    else -> AddState.CAN_ADD
}

@Composable
private fun MatchRow(match: SymbolMatch, state: AddState, onAdd: () -> Unit) {
    ResultRow(
        headline = buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(match.symbol) }
            match.name?.let { append("  "); append(it) }
        },
        supporting = listOfNotNull(match.exchange, match.type).joinToString(" · ").ifEmpty { null },
        supportingIsError = false,
        state = state,
        addLabel = "Add ${match.symbol}",
        onAdd = onAdd,
    )
}

@Composable
private fun ResultRow(
    headline: AnnotatedString,
    supporting: String?,
    supportingIsError: Boolean,
    state: AddState,
    addLabel: String,
    onAdd: () -> Unit,
) {
    ListItem(
        supportingContent = supporting?.let {
            { Text(it, color = if (supportingIsError) MaterialTheme.colorScheme.error else Color.Unspecified) }
        },
        trailingContent = {
            when (state) {
                AddState.ADDING -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                AddState.ON_LIST -> Icon(
                    painterResource(R.drawable.ic_check),
                    contentDescription = "On the watchlist",
                    tint = MaterialTheme.colorScheme.primary,
                )
                AddState.CAN_ADD -> IconButton(onClick = onAdd) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = addLabel)
                }
            }
        },
    ) {
        Text(headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- watchlist, settings, status ----

@Composable
private fun MainList(vm: ConfigViewModel) {
    val rows by vm.rows.collectAsState()
    val settings by vm.settings.collectAsState()
    val status by vm.status.collectAsState()
    val checkLines by vm.checkLines.collectAsState()
    val widgetCount by vm.widgetCount.collectAsState()

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val edgePx = with(LocalDensity.current) { 56.dp.toPx() }
    val reorder = remember(listState) { ReorderState(listState, scope, edgePx, vm::dragOver) }

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 32.dp)) {
        val list = rows ?: return@LazyColumn
        item("h-watchlist") {
            SectionHeader("Watchlist", "${list.size}/${Symbols.MAX_WATCHLIST}")
        }
        if (list.isEmpty()) {
            item("empty") {
                Text(
                    "The watchlist is empty. Search above to add symbols; the widget shows them in this order.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        items(list, key = { ReorderState.rowKey(it.symbol) }) { row ->
            val dragged = reorder.dragging == row.symbol
            WatchRow(
                row = row,
                dragged = dragged,
                modifier = if (dragged) {
                    Modifier.zIndex(1f).graphicsLayer {
                        translationY = reorder.offset
                        shadowElevation = 6.dp.toPx()
                    }
                } else {
                    Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                },
                handle = Modifier.pointerInput(row.symbol) {
                    detectDragGestures(
                        onDragStart = { vm.startDrag(); reorder.start(row.symbol) },
                        onDragEnd = { reorder.stop(); vm.endDrag() },
                        onDragCancel = { reorder.stop(); vm.endDrag() },
                        onDrag = { change, amount ->
                            change.consume()
                            reorder.drag(amount.y)
                        },
                    )
                },
                onMove = { delta -> vm.moveBy(row.symbol, delta) },
                onRemove = { vm.remove(row.symbol) },
            )
        }
        if (list.size > 1) {
            item("reorder-hint") {
                Hint("Drag a row by its handle to reorder. The widget lists symbols in this order.")
            }
        }

        settings?.let { s -> widgetSection(s.defaultRange, s.theme, vm, widgetCount) }
        dataSection(status, checkLines, vm)
    }
}

@Composable
private fun WatchRow(
    row: EditRow,
    dragged: Boolean,
    modifier: Modifier,
    handle: Modifier,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val q = row.quote
    val change = q?.change
    val dark = isSystemInDarkTheme()
    // Same greens and reds as the widget.
    val changeColor = when {
        change == null -> MaterialTheme.colorScheme.onSurfaceVariant
        change >= 0 -> if (dark) Color(0xFF81C995) else Color(0xFF137333)
        else -> if (dark) Color(0xFFF28B82) else Color(0xFFC5221F)
    }
    ListItem(
        modifier = modifier.semantics {
            customActions = listOf(
                CustomAccessibilityAction("Move up") { onMove(-1); true },
                CustomAccessibilityAction("Move down") { onMove(1); true },
            )
        },
        colors = if (dragged) ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) else ListItemDefaults.colors(),
        leadingContent = {
            Icon(
                painterResource(R.drawable.ic_drag_handle),
                contentDescription = "Reorder ${row.symbol}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(48.dp).then(handle).padding(12.dp),
            )
        },
        supportingContent = {
            Text(q?.shortName ?: Format.MISSING, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(Format.price(row.symbol, q?.price), style = MaterialTheme.typography.bodyMedium)
                    Text(Format.percent(q?.changePercent), style = MaterialTheme.typography.bodySmall, color = changeColor)
                }
                IconButton(onClick = onRemove) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove ${row.symbol}")
                }
            }
        },
    ) {
        Text(row.symbol, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun LazyListScope.widgetSection(range: ChartRange, theme: ThemeMode, vm: ConfigViewModel, widgetCount: Int) {
    item("h-widget") { SectionHeader("Widget") }
    item("range") {
        Setting("Default chart range", "For widgets whose range chips you have not tapped.") {
            Segmented(ChartRange.entries, range, { it.label }, { "default_range_${it.label}" }, vm::setDefaultRange)
        }
    }
    item("theme") {
        Setting("Widget theme", "System follows the phone's dark mode. Light and Dark keep your wallpaper colours.") {
            Segmented(
                ThemeMode.entries,
                theme,
                { when (it) { ThemeMode.SYSTEM -> "System"; ThemeMode.LIGHT -> "Light"; ThemeMode.DARK -> "Dark" } },
                { "theme_${it.name.lowercase()}" },
                vm::setTheme,
            )
        }
    }
    if (vm.canPinWidget) {
        item("pin") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = vm::pinWidget) { Text("Add widget to home screen") }
                Spacer(Modifier.width(12.dp))
                Text(
                    when (widgetCount) { 0 -> "None placed yet"; 1 -> "1 on your home screen"; else -> "$widgetCount on your home screen" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LazyListScope.dataSection(status: StatusUi, checkLines: List<String>, vm: ConfigViewModel) {
    item("h-data") { SectionHeader("Data") }
    item("status") {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(statusText(status), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("status"))
            status.lastError?.let { error ->
                val current = status.lastErrorMillis > status.lastSuccessMillis
                Text(
                    "Last error ${Format.asOf(status.lastErrorMillis)}: $error",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (current) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = vm::refreshNow, enabled = !status.refreshing) { Text("Refresh now") }
                if (status.refreshing) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Refreshing…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    item("check") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            TextButton(onClick = vm::runEndpointCheck, contentPadding = PaddingValues(0.dp)) { Text("Check Yahoo endpoints") }
            if (checkLines.isNotEmpty()) {
                Text(
                    checkLines.joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.testTag("check_result"),
                )
            }
        }
    }
    item("version") {
        Column {
            HorizontalDivider(Modifier.padding(top = 16.dp))
            Text(
                "Version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

private fun statusText(s: StatusUi): String = buildString {
    append("Prices for ${s.priced} of ${s.total} symbols. ")
    if (s.lastSuccessMillis > 0) {
        append("Last refresh ${Format.asOf(s.lastSuccessMillis)}")
        s.source?.let { append(" via $it") }
        append('.')
    } else {
        append("Not refreshed yet.")
    }
    s.pausedUntil?.let { append("\nPaused after a Yahoo rate limit until ${Format.time(it)}; cached prices stay on the widget.") }
}

// ---- small pieces ----

@Composable
private fun SectionHeader(title: String, trailing: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun Setting(title: String, help: String, control: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        control()
        Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, tag: (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { if (option != selected) onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.testTag(tag(option)),
                label = { Text(label(option), maxLines = 1) },
            )
        }
    }
}
