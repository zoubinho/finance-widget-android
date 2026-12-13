#!/usr/bin/env bash
# On-emulator smoke test for the widget. Uses only adb and tools built into Android
# (uiautomator dump, input, screencap), so the app needs no test dependencies.
#
# Usage: tools/widget_smoke_test.sh [OUT_DIR] [APK]
# Needs a booted device or emulator on adb. Works best on a foldable AVD (-d pixel_fold).
# Writes numbered screenshots plus the matching UI dump (*.xml) for each step into OUT_DIR.
set -uo pipefail

ADB=${ADB:-adb}
OUT=${1:-build/smoke}
APK=${2:-app/build/outputs/apk/debug/app-debug.apk}
PKG=dev.marketwidget
WAIT=${WAIT:-3}            # seconds after each action; raise on slow emulators
TARGET=D05.SI              # row to tap: fourth on the default watchlist, so visible in every layout
HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT"

pass=0; fail=0
ok()   { echo "PASS  $*"; pass=$((pass + 1)); }
bad()  { echo "FAIL  $*"; fail=$((fail + 1)); }
dump() { $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $ADB shell cat /sdcard/ui.xml; }
shot() {
    # On multi-display devices (foldables) screencap prints a warning before the PNG; drop it.
    $ADB exec-out screencap -p | python3 -I -c 'import sys; b = sys.stdin.buffer.read(); sys.stdout.buffer.write(b[max(b.find(b"\x89PNG"), 0):])' > "$OUT/$1.png"
    dump > "$OUT/$1.xml"
    echo "      screenshot $1.png"
}
find_xy() { dump | python3 -I "$HERE/ui_find.py" "$@"; }
texts()  { dump | python3 -I "$HERE/ui_text.py" --all; }
has()  { find_xy "$@" >/dev/null; }
tap()  {
    local xy; xy=$(find_xy "$@") || { echo "      cannot find '$1' on screen"; return 1; }
    # shellcheck disable=SC2086
    $ADB shell input tap $xy; sleep "$WAIT"
}
resumed() { $ADB shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r' | sed 's/^ *//'; }
wait_for() { # wait_for TEXT [--contains]: poll the screen for up to ~20 x WAIT seconds
    for _ in $(seq 1 20); do has "$@" && return 0; sleep "$WAIT"; done; return 1
}
highlights() { # highlights SHOT EXPECTED_ROW EXPECTED_CHIP: exactly one row and one chip lit
    local got rows chips
    got=$(python3 -I "$HERE/ui_highlights.py" "$OUT/$1.png" "$OUT/$1.xml" 2>&1) || { bad "highlight check failed: $got"; return; }
    rows=$(sed -n 's/^rows: *//p' <<< "$got"); chips=$(sed -n 's/^chips: *//p' <<< "$got")
    [ "$rows" = "$2" ] && ok "only $2 row highlighted" || bad "highlighted rows: '$rows' (want '$2')"
    [ "$chips" = "$3" ] && ok "only $3 chip highlighted" || bad "highlighted chips: '$chips' (want '$3')"
}
unlock_home() { # folding shows the lock screen, as on a real Fold
    $ADB shell input keyevent KEYCODE_WAKEUP
    $ADB shell wm dismiss-keyguard 2>/dev/null
    sleep "$WAIT"
    $ADB shell input keyevent KEYCODE_HOME
    sleep "$WAIT"
}
goto_widget() { # swipe through home-screen pages until the widget's list is visible
    local size w h
    size=$($ADB shell wm size | tr -d '\r' | sed -n 's/.*size: //p' | tail -1)
    w=${size%x*}; h=${size#*x}
    for _ in 1 2 3 4 5; do
        has "^GSPC" && return 0
        # Swipe right-to-left in the upper third, clear of other widgets and the dock.
        $ADB shell input swipe $((w * 85 / 100)) $((h / 3)) $((w * 15 / 100)) $((h / 3)) 250
        sleep "$WAIT"
    done
    has "^GSPC"
}
bg_luma() { # bg_luma SHOT: brightness (0-255) of the widget background
    python3 -I "$HERE/ui_highlights.py" "$OUT/$1.png" "$OUT/$1.xml" 2>/dev/null | sed -n 's/^background: .*luma=//p'
}
widget_dp() { # widget_dp SHOT: the widget's size in dp, for tuning the responsive sizes
    local px density
    px=$(python3 -I "$HERE/ui_highlights.py" "$OUT/$1.png" "$OUT/$1.xml" 2>/dev/null | sed -n 's/^widget: //p')
    density=$($ADB shell wm density | tr -d '\r' | sed -n 's/.*density: //p' | tail -1)
    [ -n "$px" ] && [ -n "$density" ] && echo "$(( ${px%x*} * 160 / density ))x$(( ${px#*x} * 160 / density )) dp (${px} px, ${density} dpi)"
}
open_app() { $ADB shell am start -W -n "$PKG/.app.MainActivity" >/dev/null; sleep "$WAIT"; }
emu() { # emulator console command; succeeds only if the console answers OK
    $ADB emu "$@" 2>&1 | tr -d '\r' | grep -qx OK
}

echo "== device"
if ! timeout 120 $ADB wait-for-device; then bad "no device on adb"; exit 1; fi
echo "      Android $($ADB shell getprop ro.build.version.release | tr -d '\r') (SDK $($ADB shell getprop ro.build.version.sdk | tr -d '\r')), $($ADB shell getprop ro.product.model | tr -d '\r')"
echo "      $($ADB shell wm size | tr -d '\r' | tr '\n' ' ')"
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
    $ADB shell settings put global "$s" 0
done
$ADB shell input keyevent KEYCODE_WAKEUP; $ADB shell wm dismiss-keyguard 2>/dev/null
$ADB logcat -c 2>/dev/null
$ADB install -r "$APK" >/dev/null && ok "install" || { bad "install"; exit 1; }
# Debug builds keep the last raw response per Yahoo endpoint while this folder exists.
$ADB shell run-as "$PKG" mkdir -p files/http-log && ok "response recording on" || bad "cannot enable response recording"

echo "== live data: check every Yahoo endpoint from the app"
$ADB shell am start -W -n "$PKG/.app.MainActivity" >/dev/null; sleep "$WAIT"
tap "Check Yahoo endpoints" || bad "endpoint check button"
if wait_for "Endpoint check finished" --contains; then ok "endpoint check finished"; else bad "endpoint check did not finish"; fi
dump | python3 -I "$HERE/ui_text.py" --id "$PKG:id/check_result" > "$OUT/endpoint-check.txt"
sed 's/^/      /' "$OUT/endpoint-check.txt"
for name in 'chart 1D AAPL' 'chart 1Y AAPL' 'search "dbs"' 'chart unknown symbol'; do
    grep -q "^$name: OK" "$OUT/endpoint-check.txt" && ok "live $name" || bad "live $name"
done
# Spark may need a cookie/crumb; the app then falls back to per-symbol chart calls by design.
grep -q '^spark .*: OK' "$OUT/endpoint-check.txt" && echo "INFO  spark endpoint works" \
    || echo "INFO  spark endpoint unavailable: list rows use per-symbol chart calls"
shot 01-app

echo "== pin the widget from the app"
tap "Add widget to home screen" || bad "pin button"
# Pixel Launcher / Launcher3 pin sheet; wording differs between versions. Its button appears only
# once the widget preview has loaded, which can take a while on a busy emulator: poll for it.
pin_button() { texts | grep -m1 -xE 'Add to home screen|ADD TO HOME SCREEN|Add automatically|ADD AUTOMATICALLY'; }
btn=""
for _ in $(seq 1 15); do btn=$(pin_button) && break; sleep 2; done
shot 02-pin-dialog
if [ -n "$btn" ] && tap "$btn"; then
    ok "pin dialog accepted"
else
    bad "pin dialog button not found after 30 s"
fi
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"

if wait_for "^GSPC"; then ok "widget rendered (list visible)"; else bad "widget did not render"; fi
# Prices replace the dashes once the first background refresh lands.
priced=0
for _ in $(seq 1 30); do
    priced=$(texts | grep -cE '^[0-9][0-9,]*\.[0-9]{2,4}$')
    [ "$priced" -ge 4 ] && break
    sleep "$WAIT"
done
[ "$priced" -ge 4 ] && ok "live prices in the widget ($priced shown)" || bad "live prices missing ($priced shown)"
if has "as of" --contains; then ok "'as of' time shown"; else bad "'as of' time missing"; fi
# Glance's error layout ("Can't show content" / "Glance App Widget Error").
if has "show content" --contains || has "Glance App Widget Error" --contains; then bad "Glance error layout shown"; else ok "no Glance error layout"; fi
shot 03-home
echo "      widget size: $(widget_dp 03-home)"
highlights 03-home "^GSPC" "1D"

echo "== tap a list row: focus changes in place"
launcher_before=$(resumed)
echo "      foreground: $launcher_before"
tap "$TARGET" || bad "row $TARGET not tappable"
# The chart appears only once the focus worker has fetched it, so this also checks live data.
if wait_for "$TARGET 1D chart"; then ok "chart shows $TARGET 1D"; else bad "chart did not switch to $TARGET"; fi
n=$(texts | grep -cxF "$TARGET")
[ "$n" -ge 2 ] && ok "focus header switched to $TARGET" || bad "focus header did not switch ($TARGET shown $n times)"
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on row tap" || bad "an activity opened: $(resumed)"
shot 04-focus-row
highlights 04-focus-row "$TARGET" "1D"

echo "== range chip: chart changes in place"
tap "1Y" || bad "1Y chip not tappable"
if wait_for "$TARGET 1Y chart"; then ok "chart switched to 1Y"; else bad "chart did not switch to 1Y"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on chip tap" || bad "an activity opened: $(resumed)"
shot 05-range-1y
highlights 05-range-1y "$TARGET" "1Y"

echo "== fold / unfold"
if emu fold; then
    sleep $((WAIT * 2))
    unlock_home
    echo "      folded: $($ADB shell wm size | tr -d '\r' | tr '\n' ' ')"
    # Folding returns the launcher to its default page; the widget may be on another one.
    if goto_widget; then ok "widget present on cover screen"; else bad "widget missing when folded"; fi
    # The chart's description names the focused symbol; the small layout always shows 1D.
    has "$TARGET 1" --contains && ok "focus kept when folded" || bad "focus lost when folded"
    shot 06-folded
    echo "      widget size: $(widget_dp 06-folded)"
    emu unfold || bad "unfold command"
    sleep $((WAIT * 2))
    unlock_home
    goto_widget || bad "widget missing after unfold"
    if has "$TARGET 1Y chart"; then ok "widget back with $TARGET 1Y after unfold"; else bad "focus or range lost after unfold"; fi
    shot 07-unfolded
    highlights 07-unfolded "$TARGET" "1Y"
else
    echo "SKIP  fold/unfold (emulator console has no fold command or this is not a foldable AVD)"
fi

# Errors from Glance or the widget host, plus any crash of the app itself. (System services
# also mention the package name, e.g. during install, so a plain package grep is too noisy.)
{
    timeout 60 $ADB logcat -d '*:E' 2>/dev/null | grep -E " E (GlanceAppWidget|AppWidgetHostView|RemoteViews)[^:]*:"
    timeout 60 $ADB logcat -d -b crash 2>/dev/null | grep -A3 "Process: $PKG"
} > "$OUT/logcat-errors.txt"
if [ -s "$OUT/logcat-errors.txt" ]; then
    bad "errors in logcat (logcat-errors.txt):"
    head -20 "$OUT/logcat-errors.txt" | sed 's/^/      /'
else
    ok "no widget errors in logcat"
fi

echo "== widget theme"
open_app
tap "Dark" || bad "Dark theme option"
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"
goto_widget || bad "widget missing after theme change"
tap "1D" || bad "1D chip"
wait_for "$TARGET 1D chart" || bad "1D chart missing in dark theme"
shot 08-dark-1d
luma=$(bg_luma 08-dark-1d)
[ "${luma:-255}" -lt 90 ] && ok "Dark theme: dark widget (background luma $luma)" || bad "Dark theme not applied (background luma ${luma:-?})"
highlights 08-dark-1d "$TARGET" "1D"

# Follow system: the widget follows the phone's dark mode without being redrawn.
open_app
tap "Follow system" || bad "Follow system option"
$ADB shell cmd uimode night yes >/dev/null; sleep $((WAIT * 2))
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"
goto_widget || bad "widget missing in night mode"
shot 09-system-night
luma=$(bg_luma 09-system-night)
[ "${luma:-255}" -lt 90 ] && ok "Follow system + phone dark: dark widget (luma $luma)" || bad "widget not dark in night mode (luma ${luma:-?})"
$ADB shell cmd uimode night no >/dev/null; sleep $((WAIT * 2))
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"
goto_widget || bad "widget missing in day mode"
shot 10-system-day
luma=$(bg_luma 10-system-day)
[ "${luma:-0}" -gt 160 ] && ok "Follow system + phone light: light widget (luma $luma)" || bad "widget not light in day mode (luma ${luma:-?})"

echo "== recorded responses, cache and refresh log"
mkdir -p "$OUT/http-log"
for f in $($ADB shell run-as "$PKG" ls files/http-log 2>/dev/null | tr -d '\r'); do
    $ADB exec-out run-as "$PKG" cat "files/http-log/$f" > "$OUT/http-log/$f"
done
$ADB exec-out run-as "$PKG" cat files/datastore/market_cache.json > "$OUT/market_cache.json" 2>/dev/null
echo "      $(find "$OUT/http-log" -name '*.json' | wc -l) responses saved in http-log/"
cat "$OUT"/http-log/*.txt 2>/dev/null | grep '^HTTP' | sort | uniq -c | sed 's/^ */      /'
timeout 60 $ADB logcat -d -s MarketData:V > "$OUT/refresh-log.txt" 2>/dev/null
grep -E ' [IW] MarketData' "$OUT/refresh-log.txt" | tail -12 | sed 's/^/      /'

echo "== $pass passed, $fail failed"
[ "$fail" -eq 0 ]
