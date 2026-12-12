# Market Watch Widget: build spec for Claude Code

Personal Android home-screen widget for a Pixel Fold. One watchlist, one instrument "in focus" with a chart and stats, the rest of the list below or beside it. Tapping a list row swaps the focus **inside the widget**. No activity launch, no redirect.

## Kickoff prompt

Paste this into Claude Code from an empty folder that contains this file:

> Read market-widget-spec.md. Build the app in the phases listed, stopping after each phase so I can install it on my Pixel Fold and check it. Phase 1 must prove in-widget tap-to-focus with fake data before any networking. Ask me before adding any dependency not listed in the spec.

## Decisions already made

| Topic | Decision |
|---|---|
| Platform | Native Android, Kotlin, Jetpack Glance (`androidx.glance:glance-appwidget`, latest stable), Material 3 `GlanceTheme` with dynamic colour |
| Min SDK | 31 (Android 12). Target the latest stable SDK |
| Distribution | Sideloaded (Android Studio or `adb install`). No Play Store |
| Markets | US, Asian (SGX, HK, Japan), European equities, plus FX, crypto, indices, commodities |
| Data source v1 | Yahoo Finance public JSON endpoints, behind a `QuoteProvider` interface so a paid provider can replace it later |
| Freshness | Background refresh every 15 min (WorkManager) + fresh fetch of the focused instrument on every tap |
| Focus panel | Price, change, % change, chart, range toggle (1D / 5D / 1M / 1Y), key stats (day range, 52-week range, volume) |
| Out of scope v1 | IBKR integration, positions / P&L, alerts, news, lock-screen widget |

## Data layer

### Provider interface

```kotlin
interface QuoteProvider {
    suspend fun quote(symbol: String, range: ChartRange): QuoteWithSeries
    suspend fun quotes(symbols: List<String>): List<Quote>     // list rows, no series needed
    suspend fun search(query: String): List<SymbolMatch>
}
```

### Yahoo implementation

- Chart + quote meta: `GET https://query1.finance.yahoo.com/v8/finance/chart/{symbol}?range={r}&interval={i}&includePrePost=false`
  - 1D: `range=1d&interval=5m`; 5D: `5d` / `15m`; 1M: `1mo` / `1d`; 1Y: `1y` / `1d`
  - Read from `chart.result[0].meta`: `regularMarketPrice`, `chartPreviousClose` (or `previousClose`), `currency`, `exchangeName`, `exchangeTimezoneName`, `regularMarketTime`, and where present `regularMarketDayHigh`, `regularMarketDayLow`, `fiftyTwoWeekHigh`, `fiftyTwoWeekLow`, `regularMarketVolume`, `shortName`. Any missing field renders as "—", never crashes.
  - Series: `timestamp[]` + `indicators.quote[0].close[]`. Drop null closes.
- List rows: try the multi-symbol spark endpoint first (`/v7/finance/spark?symbols=A,B,C&range=1d&interval=5m`). If it fails or needs a cookie/crumb, fall back to per-symbol v8 chart calls, max 4 in parallel.
- Search (config screen only): `GET https://query2.finance.yahoo.com/v1/finance/search?q={q}&quotesCount=10&newsCount=0`
- Send a normal browser User-Agent header. Handle 429 with backoff and keep showing cached data.
- Verify every endpoint against a live response before writing the parser, and save one real response per endpoint as a test fixture.

Symbol conventions to support in the add-symbol flow (search returns them, but manual entry should accept them too): `AAPL`, `D05.SI`, `0700.HK`, `7203.T`, `MC.PA`, `^GSPC`, `^STI`, `USDSGD=X`, `BTC-USD`, `GC=F`.

### Storage

- Watchlist (ordered symbols): app-level, Room or Proto DataStore. Shared by all widget instances.
- Cache: last `Quote` per symbol + last series per (symbol, range), with fetch timestamp. Room is fine.
- Per-widget UI state (`focusedSymbol`, `range`): Glance state via `PreferencesGlanceStateDefinition`, so two widgets can focus different instruments.

## Widget behaviour

### Interaction (the core requirement)

- Each list row: `GlanceModifier.clickable(actionRunCallback<SelectSymbolAction>(actionParametersOf(symbolKey to symbol)))`.
- `SelectSymbolAction.onAction`:
  1. `updateAppWidgetState` → set `focusedSymbol`.
  2. `MarketWidget().update(context, glanceId)` immediately, rendering from cache, so the switch feels instant.
  3. Enqueue an expedited `OneTimeWorkRequest` (`RefreshFocusWorker`) for that symbol and current range. The worker fetches, writes the cache, and calls `update` again.
  - Do not do network calls inside the callback or inside `provideGlance`: both have short time budgets.
- Range chips (1D / 5D / 1M / 1Y): same pattern via `SetRangeAction`.
- The only things allowed to launch an activity: a small settings/edit icon in the widget header, and the widget configuration activity. Nothing else.

### Refresh

- `PeriodicWorkRequest` every 15 min, network-connected constraint, refreshes list quotes plus the focused series of every widget instance.
- Skip symbols whose exchange is closed (use `exchangeTimezoneName` and a simple weekday/hours table); FX and crypto always refresh.
- Set `updatePeriodMillis="0"` in the widget provider XML; WorkManager owns refresh.
- Show "as of HH:mm" (device local time) in the focus panel so stale data is obvious. Grey it out if older than 30 min during market hours.

### Layout (`SizeMode.Responsive`)

Design three size buckets and check all of them folded and unfolded:

1. **Small** (around 2×2): focus panel only: symbol, price, % change, 1D sparkline. Tap cycles to next symbol.
2. **Tall** (narrow and tall, e.g. cover screen 4×4): focus panel on top (≈45% height) with chart, range chips and stats; scrollable `LazyColumn` list below.
3. **Wide** (unfolded, e.g. 6×4+): focus panel on the left (≈60% width), list on the right.

List row: symbol, short name (ellipsized), last price, % change coloured green/red. The focused row is highlighted.

### Chart rendering

- Glance cannot draw a canvas, so render the chart to a `Bitmap` with `android.graphics.Canvas` + `Path`, sized from `LocalSize.current` × density, and show it with `Image(ImageProvider(bitmap))`.
- 1D: line plus dashed previous-close baseline; line colour follows sign of change. Other ranges: line from first point.
- Keep bitmaps at the widget's pixel size. RemoteViews caps total bitmap memory, so never pass oversized images.
- Light and dark variants follow `GlanceTheme`.

## App (configuration) screen

Compose activity, also registered as the widget configuration activity:

- Search and add symbols (debounced Yahoo search), remove, drag to reorder.
- Pick default range.
- "Refresh now" button and a line showing the last successful refresh and the last error, if any.

## Phases

1. **Interaction spike.** Glance widget with hard-coded fake data for 6 symbols. Tap row → focus changes in place. Range chips switch a fake chart. Responsive layouts for the three buckets. *Stop for on-device check.*
2. **Data.** `QuoteProvider` + Yahoo implementation, parser with fixtures and unit tests, Room cache, `RefreshFocusWorker`, periodic worker. *Stop.*
3. **Chart and stats.** Bitmap renderer, previous-close baseline, stats row, staleness indicator. *Stop.*
4. **Config screen.** Search, add/remove/reorder, settings. *Stop.*
5. **Hardening.** 429/backoff, offline, reboot (workers re-scheduled), empty watchlist state, delisted/invalid symbols, battery check (no foreground service, no wakelocks).

## Acceptance criteria

- Tapping any list row changes the focused instrument without opening any app or activity, and the panel shows cached data within about 1 s, then fresh data within a few seconds on a normal connection.
- Range chips change the chart in place.
- Works and looks right on the cover screen and the unfolded inner screen.
- Two instances of the widget can focus different symbols at the same time.
- Survives reboot and app update without losing the watchlist or per-widget focus.
- Airplane mode: widget shows last cached values with the "as of" time; no crash, no blank widget.
- No foreground service, no notification, no wakelock.

## Known limits (accept them)

- Yahoo's endpoints are unofficial and break occasionally. The provider interface is the escape hatch. Personal use only.
- Many non-US exchanges come through delayed, so "fresh on tap" means freshest available, not necessarily real time.
- Android will not refresh a widget more often than every 15 min in the background; taps are the way to force fresh data.
