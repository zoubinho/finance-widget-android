# Market Widget (Android, Jetpack Glance)

A personal home-screen widget for a Pixel Fold: a watchlist with one instrument in focus.
Tapping a list row switches the focus **inside the widget**, without opening the app.

The build spec is in [`docs/market-widget-spec.md`](docs/market-widget-spec.md). Work goes in phases,
with an on-device check after each one.

| Phase | Scope | Status |
|---|---|---|
| 1 | Interaction spike with fake data: tap-to-focus, range chips, responsive layouts | Done |
| 2 | `QuoteProvider` + Yahoo, parser fixtures and tests, cache, workers | Done |
| 3 | Chart scaling and session axis, stats, staleness, widget theme (light / dark / system) | Done |
| 4 | Config screen: search, add/remove/reorder, default range, settings | **Ready for device check** |
| 5 | Hardening: 429/backoff, offline, reboot, empty/invalid symbols, battery | Not started |

## Build and install

Requirements: JDK 17 or newer, Android SDK Platform 37, and a recent Android Studio that supports
AGP 9.5 (or just the command line).

```bash
./gradlew assembleDebug
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then long-press the home screen → Widgets → **Market Widget**, or open the app and tap
**Add widget to home screen**.

Debug builds are signed with the debug key of the machine that built them. If you switch between an
APK built elsewhere and one built in your own Android Studio, uninstall first: Android refuses an
update signed with a different key.

```bash
./gradlew testDebugUnitTest
```

## Emulator smoke test (CI)

Every push to a `claude/**` branch that touches the app runs
[`.github/workflows/emulator-smoke.yml`](.github/workflows/emulator-smoke.yml) on a KVM-enabled
GitHub runner. It boots a Pixel Fold emulator (Android 17), installs the debug APK and runs
[`tools/widget_smoke_test.sh`](tools/widget_smoke_test.sh): pin the widget, tap a row, tap a range
chip, fold and unfold, check logcat. Screenshots, UI dumps and `summary.txt` for the latest run are
force-pushed to the `smoke-results` branch and attached to the run as an artifact.

The script only needs `adb`, so it also runs against your own phone or emulator:

```bash
tools/widget_smoke_test.sh build/smoke
```

Covered: live Yahoo data (the app's own endpoint check, prices filling the widget, charts fetched
on tap), pinning, in-place focus and range switching (including which row and chip are drawn
highlighted), cover and inner screens, focus surviving fold/unfold, Glance errors and app crashes.
Also: the Dark widget theme, and "Follow system" switching with the phone's dark mode.
App screen: search and add, an unknown typed symbol refused, a typed symbol added, drag to reorder
(checked in the widget), remove and Undo, default range saved, the widget's edit icon opening the
screen and Done returning home, the screen on the cover display and in dark mode.
Not covered yet: the 2×2 tap-to-cycle layout, two widgets side by side, reboot, offline, staleness.

The debug build records the last raw response per Yahoo endpoint while `files/http-log` exists in
its data folder; the smoke test turns that on and saves the responses under `http-log/` in the
results. That is where the parser fixtures in `app/src/test/resources/yahoo/` come from: real
responses, fetched by the app itself.

The emulator image runs the Pixel Launcher, but its grid, density and touch handling are not your
phone's, so it does not replace the device check below.

## Phase 4.2: names first, tap the chart for a point

- [ ] Rows and the focus header show the name in bold, the ticker smaller under it (the header adds
      the currency: "D05.SI · SGD"). Until the first quote arrives, the ticker stands in for the name.
- [ ] Tap anywhere on the chart (unfolded or cover-screen 4x4): a dotted line marks the nearest data
      point, with its price, its time (1D "14:35", 5D "Tue 14:35", 1M "Tue 10 Dec", 1Y "10 Dec 2025")
      and the change from it to the latest point ("+2.10%": up 2.1% since then).
- [ ] Tap another spot: the mark moves. Tap the same spot: it goes. Changing symbol or range clears
      it; it also clears itself at the next redraw after 5 minutes.

A widget is told only which view was tapped, never where, and cannot follow a drag. So the chart is
covered by 16 invisible tap zones side by side: each picks the data point nearest its centre. On a
1Y chart that is one point per ~15 trading days; on 1D, one per ~25 minutes.

### Widget update size (found while testing this)

Android refuses a widget update above roughly 500 KB, and the launcher then stops applying the
widget's updates: it looks frozen (taps do nothing, prices stop moving). The emulator run showed
the earlier builds were already close: 456 KB with 10 symbols, 516 KB (frozen) with 12, because
`SizeMode.Responsive` sends a layout for all 8 tuned sizes in every update, each carrying every
list row (~4 KB per row per layout).

The widget now composes only the sizes the launcher reports it can be shown at (`SizeMode.Exact`)
and draws the chart at that real size. Each real size still gets the layout of the tuned size
Android would have picked for it, so the buckets are the same as before. But the Fold's launcher
reports 4 to 5 sizes for one widget (cover and inner screen, portrait and landscape), and every
update must carry all of them. A list row costs ~4 KB in each, so with a 340 KB budget per update
the widget lists **at most 11 rows on the Fold**; a longer watchlist ends the list with "+N more
in the app" instead of freezing. A phone reporting two sizes lists all 30. The smoke test measures
the update and fails above 340 KB.

- [ ] With more than 11 symbols, the widget list ends with "+N more in the app"; nothing freezes.
- [ ] Resize the widget: it lays out again for the new size within a second or so of letting go.
- [ ] Fold and unfold: the cover and inner layouts appear at once, as before.

## Phase 4.1: ranges other than 1D (fix)

Reported on the Fold: 1D showed a chart, 5D / 1M / 1Y showed "No chart data". 1D is filled by the
15-minute list refresh; the other ranges only by the fetch a tap starts, and that job was the only
one with a network constraint, which Android can hold back on a phone (Data Saver, VPNs, background
network rules) while it runs at once on the emulator. Now:

- Taps and "Refresh now" run without a network constraint; the worker checks the network itself.
- The widget asks for any chart it shows but has no data for (new widget, default range changed,
  job held back), and says what is happening: "Loading 5D chart…", or "5D chart did not load" with
  the reason (No connection, rate limit, HTTP error, Data Saver…). A failure is retried after 5 min,
  or at once by tapping the chip.

- [ ] Tap 5D, 1M, 1Y on two or three symbols: each chart appears within a few seconds.
- [ ] If one does not: note the text in the chart area, and the "Last error" line in the app.

## Phase 4 device checklist

Open the app (or tap ✎ on the widget):

- [ ] Search "dbs" or "toyota": results within a second or so; + adds a symbol, ✓ marks ones already on the list.
- [ ] Type a symbol in full (e.g. `7974.T`): "Add as typed" checks it with Yahoo first; a typo
      (e.g. `D05.SX`) is refused with a hint about suffixes instead of landing on the widget.
- [ ] Drag ☰ to reorder; the widget list follows the new order. On the cover screen, dragging to
      the top or bottom edge scrolls the list.
- [ ] ✕ removes a symbol; Undo in the bar at the bottom puts it back in place.
- [ ] Default chart range: a new widget (or one whose chips you never tapped) opens on it.
- [ ] From the widget's ✎, **Done** goes back to the home screen. Long-press the widget → its
      settings open the same screen. Placing a widget does not open it.
- [ ] Data: "Refresh now" shows Refreshing…, then a new "Last refresh" time.

## Phase 3 device checklist

- [ ] 1D chart uses the full height. The previous close is a dashed line when it sits near the day's
      range, else a "▲ prev 64.84" / "▼ prev …" label at the edge.
- [ ] 1D runs across the whole session: during trading hours the line stops part-way; a dot marks the last price.
- [ ] Unfolded 4x4: stats row (Day / 52W / Vol) under the chart, and a sharp (not stretched) chart.
- [ ] Cover screen 4x4: a taller chart than in phase 2, with two or three list rows still visible.
- [ ] Airplane mode during market hours for 30+ min: price, change, chart and "as of" turn grey.
      (The re-render happens on the next 15-min tick, or at once on any tap.)
- [ ] App → Widget theme: **Dark** makes the widget dark whatever the phone uses; **Light** the reverse;
      **Follow system** switches with the phone's dark mode. Colours still follow your wallpaper.

## Phase 2 device checklist

Live data from Yahoo Finance's unofficial endpoints (personal use only). The first-run watchlist has
one symbol of each convention in the spec: `^GSPC ^STI AAPL D05.SI 0700.HK 7203.T MC.PA USDSGD=X
BTC-USD GC=F`. Editing it comes in phase 4.

- [ ] Open the app, tap **Check Yahoo endpoints**: every line says OK (spark may fail; that is handled).
- [ ] Place the widget: prices fill in within a few seconds.
- [ ] Tap a row: focus switches at once from the cache, then fresh data and chart within a few seconds.
- [ ] Tap 1D / 5D / 1M / 1Y: the chart switches; a range not cached yet loads within a few seconds.
- [ ] "as of" is the exchange time of the price, in phone time; a weekday prefix ("Fri 16:00") means an earlier session.
- [ ] Airplane mode, then tap rows: cached values stay, no crash, no blank widget.
- [ ] Leave it for an hour: open markets keep updating (every 15 min at best: Android's limit); closed ones don't.
- [ ] The app screen shows the last refresh, how list quotes were fetched (spark or per-symbol), and the last error.

Phase 1 checks still apply: in-place focus, highlights, 2×2 cycling, two widgets, fold/unfold, only ✎ opens the app.

## How data flows

- **Widget** renders only from the local cache (`CacheSnapshot`); it never touches the network.
  While a widget session is alive it re-renders by itself when the cache changes.
- **Taps** write per-widget state (Glance `PreferencesGlanceStateDefinition`), re-render from cache,
  then enqueue an expedited `RefreshFocusWorker` for that symbol and range. It has no network
  constraint: it checks the network itself, records why a fetch failed (shown in the chart area)
  and retries 10, 20, 30 s later. A widget that shows a chart with no data and no recent failure
  enqueues the same job itself, so every path to an uncached range ends in a fetch.
- **`ListRefreshWorker`** runs every 15 min (and once on placement, boot, and "Refresh now"): list
  quotes for symbols whose exchange is open or has just closed (FX, crypto and futures always), then
  the focused series of every widget, then a re-render. It has no network constraint, so offline it
  just re-renders: that is what greys out stale data.
- **Theme**: `settings.json` holds Follow system / Light / Dark. Forced themes map each Material role
  to the same wallpaper tonal-palette tone Glance uses in that mode. Chart bitmaps are baked, so
  "Follow system" uses mid-tone chart colours that read in both modes.
- **Yahoo** (`YahooQuoteProvider`): v8 chart for quotes and series, v7 spark for the list with a
  fallback to per-symbol chart calls (max 4 in parallel), v1 search. Browser User-Agent. On HTTP
  429 all requests pause (Retry-After, else 1, 2, 4… up to 30 min) and cached data keeps showing.
- **App screen** (`app/`, Compose Material 3): edits the shared watchlist and settings; every change
  redraws all widgets at once. Search is Yahoo's, debounced 350 ms. A symbol typed by hand is
  fetched once before it is added, so a typo never reaches the widget. The watchlist holds up to
  30 symbols. Writes run in an app-wide scope, so closing the screen right after a tap loses nothing.
- **Default range**: a widget uses the range picked on its chips, else the app's default range.
- **Storage**: typed DataStore files (`watchlist.json`, `market_cache.json`, `settings.json`) encoded with
  kotlinx.serialization. Room would need the KSP annotation processor, which the spec does not list.

## Layout

```
app/src/main/java/dev/marketwidget/
  model/        ChartRange, Quote, PriceSeries, SymbolMatch
  data/         QuoteProvider (network seam), WidgetDataSource (local reads), MarketRepository,
                MarketHours, RefreshStatus, EndpointCheck
  data/yahoo/   YahooQuoteProvider, YahooParser
  data/http/    HttpGet over HttpURLConnection, RecordingHttp (debug fixtures)
  data/store/   MarketStore (DataStore), MarketCache, CacheSnapshot
  work/         RefreshFocusWorker, ListRefreshWorker, RefreshScheduler
  widget/       MarketWidget + receiver, actions, layouts, chart renderer, formatting
  app/          MainActivity (also the widget configuration activity), ConfigScreen (Compose),
                ConfigViewModel, ReorderState (drag to reorder, no library)
```

## Toolchain

AGP 9.5.3 (Kotlin built in), Kotlin 2.5.0 with the Compose compiler plugin, Gradle 9.9.4,
Glance 1.2.0, WorkManager 2.12.0, kotlinx.serialization 1.13.0, Compose BOM 2026.12.00 (Material 3
1.5.0) with activity-compose 1.13.0 for the app screen. compileSdk 37.2 (Compose 1.13 needs ≥ 37.1),
targetSdk 37, minSdk 31. JUnit 4 for unit tests. No foreground service: WorkManager's is removed from the manifest.
