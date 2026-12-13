# Market Widget (Android, Jetpack Glance)

A personal home-screen widget for a Pixel Fold: a watchlist with one instrument in focus.
Tapping a list row switches the focus **inside the widget**, without opening the app.

The build spec is in [`docs/market-widget-spec.md`](docs/market-widget-spec.md). Work goes in phases,
with an on-device check after each one.

| Phase | Scope | Status |
|---|---|---|
| 1 | Interaction spike with fake data: tap-to-focus, range chips, responsive layouts | **Ready for device check** |
| 2 | `QuoteProvider` + Yahoo, parser fixtures and tests, Room cache, workers | Not started |
| 3 | Chart polish, stats, staleness indicator | Not started |
| 4 | Config screen: search, add/remove/reorder, settings | Not started |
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

Covered: pinning, in-place focus and range switching (including which row and chip are drawn
highlighted), cover and inner screens, focus surviving fold/unfold, Glance errors and app crashes.
Not covered yet: the 2×2 tap-to-cycle layout, two widgets side by side, reboot, real data.

The emulator image runs the Pixel Launcher, but its grid, density and touch handling are not your
phone's, so it does not replace the device check below.

## Phase 1 device checklist

Data is **invented demo data** (the focus panel says `demo · HH:mm`).

- [ ] Tap a list row: focus changes in place, no app opens.
- [ ] Tap 1D / 5D / 1M / 1Y: the chart changes in place. 1D shows a dashed previous-close line.
- [ ] The focused row is highlighted.
- [ ] Resize to about 2×2: symbol, price, % change and a 1D sparkline; tapping cycles to the next symbol.
- [ ] Narrow and tall (e.g. 4×4 on the cover screen): focus panel on top, scrollable list below.
- [ ] Wide (e.g. 6×4 unfolded): focus panel left, list right.
- [ ] Two widgets keep separate focus and range.
- [ ] Fold and unfold: each screen picks a sensible layout.
- [ ] Only the ✎ icon opens the app.

## Layout

```
app/src/main/java/dev/marketwidget/
  model/     ChartRange, Quote, PriceSeries, SymbolMatch
  data/      QuoteProvider (network seam), WidgetDataSource (local reads), FakeMarketData
  widget/    MarketWidget + receiver, actions, layouts, chart renderer, formatting
  app/       MainActivity (phase 1 placeholder; Compose editor in phase 4)
```

## Toolchain

AGP 9.5.3 (Kotlin built in), Kotlin 2.5.0 with the Compose compiler plugin (Glance needs it),
Gradle 9.9.4, Glance 1.2.0, compileSdk/targetSdk 37, minSdk 31. JUnit 4 for unit tests.
