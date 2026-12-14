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
    # A row's label is all its texts ("DBS|D05.SI|62.41|+0.47%"); rows are separated by "; ".
    if [[ "$rows" != *"; "* && "|$rows|" == *"|$2|"* ]]; then ok "only $2 row highlighted"; else bad "highlighted rows: '$rows' (want only $2)"; fi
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
screen_wh() { $ADB shell wm size | tr -d '\r' | sed -n 's/.*size: //p' | tail -1 | tr x ' '; }
swipe_v() { # swipe_v FROM_PCT TO_PCT: vertical swipe through the middle of the screen (clear of drag handles)
    local w h; read -r w h <<< "$(screen_wh)"
    $ADB shell input swipe $((w / 2)) $((h * $1 / 100)) $((w / 2)) $((h * $2 / 100)) 700; sleep 1
}
scroll_to() { # scroll_to TEXT [--contains|--id]: scroll the app screen until TEXT is on screen
    has "$@" && return 0
    for _ in $(seq 1 8); do swipe_v 70 35; has "$@" && return 0; done
    for _ in $(seq 1 14); do swipe_v 35 70; has "$@" && return 0; done
    return 1
}
scroll_top() { for _ in 1 2 3 4; do swipe_v 30 85; done; }
scroll_end() { for _ in 1 2 3; do swipe_v 85 25; done; }
app_file() { $ADB exec-out run-as "$PKG" cat "files/datastore/$1" 2>/dev/null; }
on_list() { app_file watchlist.json | grep -q "\"$1\""; }
wait_list() { # wait_list SYMBOL yes|no: wait for the stored watchlist to (not) hold SYMBOL
    for _ in $(seq 1 15); do
        if on_list "$1"; then [ "$2" = yes ] && return 0; else [ "$2" = no ] && return 0; fi
        sleep 1
    done
    return 1
}
search_for() { tap search_field --id || return 1; $ADB shell input text "$1"; sleep "$WAIT"; }
clear_search() { tap "Clear search"; } # also puts the keyboard away
payload() { # payload LABEL: size of the update the widget sends to the launcher (debug receiver)
    # No logcat -c: the error check at the end reads the whole log. Wait for one more line instead.
    local before line=""
    before=$($ADB logcat -d -s WidgetPayload:I 2>/dev/null | grep -c "symbols=")
    $ADB shell am broadcast -n "$PKG/.debug.PayloadReceiver" >/dev/null 2>&1
    for _ in $(seq 1 20); do
        if [ "$($ADB logcat -d -s WidgetPayload:I 2>/dev/null | grep -c "symbols=")" -gt "$before" ]; then
            line=$($ADB logcat -d -s WidgetPayload:I 2>/dev/null | grep "symbols=" | tail -1)
            break
        fi
        sleep 1
    done
    echo "      payload ($1): ${line#*WidgetPayload: }" >&2
    # Prints: symbols, list rows shown per size, total bytes.
    sed -n 's/.*symbols=\([0-9]*\) rows=\([0-9]*\) total=\([0-9]*\) bytes.*/\1 \2 \3/p' <<< "$line"
}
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
shot 01-app
scroll_to "Check Yahoo endpoints" && tap "Check Yahoo endpoints" || bad "endpoint check button"
finished=no
for _ in $(seq 1 20); do
    scroll_end
    if has "Endpoint check finished" --contains; then finished=yes; break; fi
    sleep "$WAIT"
done
[ "$finished" = yes ] && ok "endpoint check finished" || bad "endpoint check did not finish"
dump | python3 -I "$HERE/ui_text.py" --id check_result > "$OUT/endpoint-check.txt"
sed 's/^/      /' "$OUT/endpoint-check.txt"
for name in 'chart 1D AAPL' 'chart 1Y AAPL' 'search "dbs"' 'chart unknown symbol'; do
    grep -q "^$name: OK" "$OUT/endpoint-check.txt" && ok "live $name" || bad "live $name"
done
# Spark may need a cookie/crumb; the app then falls back to per-symbol chart calls by design.
grep -q '^spark .*: OK' "$OUT/endpoint-check.txt" && echo "INFO  spark endpoint works" \
    || echo "INFO  spark endpoint unavailable: list rows use per-symbol chart calls"
shot 01-endpoints

echo "== default chart range: a new widget follows it"
scroll_to default_range_5D --id && tap default_range_5D --id || bad "default range 5D control"

echo "== pin the widget from the app"
scroll_to "Add widget to home screen" && tap "Add widget to home screen" || bad "pin button"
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
# The app's default range was set to 5D before pinning; no chip has been tapped on this widget.
if wait_for "^GSPC 5D chart"; then ok "new widget opens on the default range (5D) with data"; else bad "new widget has no 5D chart"; fi
shot 03-default-5d
highlights 03-default-5d "^GSPC" "5D"
# Changing the default while the widget is placed: the widget must fetch the new range itself.
open_app
scroll_to default_range_1M --id && tap default_range_1M --id || bad "default range 1M control"
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"
goto_widget || bad "widget missing after changing the default range"
if wait_for "^GSPC 1M chart"; then ok "placed widget follows a new default range (1M) with data"; else bad "placed widget has no 1M chart after the default changed"; fi
shot 03-default-1m
tap "1D" || bad "1D chip not tappable"
wait_for "^GSPC 1D chart" || bad "1D chart not shown after tapping 1D"
shot 03-home
echo "      widget size: $(widget_dp 03-home)"
payload "after placing" >/dev/null
highlights 03-home "^GSPC" "1D"

echo "== tap a list row: focus changes in place"
launcher_before=$(resumed)
echo "      foreground: $launcher_before"
tap "$TARGET" || bad "row $TARGET not tappable"
# The chart appears only once the focus worker has fetched it, so this also checks live data.
if wait_for "$TARGET 1D chart"; then ok "chart shows $TARGET 1D"; else bad "chart did not switch to $TARGET"; fi
# The ticker is on the row and under the name in the focus header ("D05.SI · SGD").
n=$(texts | grep -cF "$TARGET")
[ "$n" -ge 2 ] && ok "focus header switched to $TARGET" || bad "focus header did not switch ($TARGET shown $n times)"
header=$(texts | grep -m1 -F "$TARGET · ")
if [ -n "$header" ]; then ok "header: name in bold, then '$header'"; else bad "header has no '$TARGET · …' line under the name"; fi
# In each row the name comes first, then the ticker: the text just before "D05.SI" is its name.
name=$(texts | grep -B1 -xF "$TARGET" | head -1)
if [ -n "$name" ] && [ "$name" != "$TARGET" ]; then ok "row shows the name ('$name') above $TARGET"; else bad "row name missing above $TARGET"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on row tap" || bad "an activity opened: $(resumed)"
shot 04-focus-row
highlights 04-focus-row "$TARGET" "1D"

echo "== range chip: chart changes in place"
tap "1Y" || bad "1Y chip not tappable"
if wait_for "$TARGET 1Y chart"; then ok "chart switched to 1Y"; else bad "chart did not switch to 1Y"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on chip tap" || bad "an activity opened: $(resumed)"
shot 05-range-1y
highlights 05-range-1y "$TARGET" "1Y"

echo "== the other ranges, with the app process stopped first (as on a phone left idle)"
$ADB shell am kill "$PKG"; sleep 1
[ -z "$($ADB shell pidof "$PKG" | tr -d '\r')" ] && echo "      app process stopped" || echo "      app process still running"
tap "5D" || bad "5D chip not tappable"
if wait_for "$TARGET 5D chart"; then ok "chart switched to 5D with data"; else bad "no 5D chart"; fi
shot 05-range-5d
highlights 05-range-5d "$TARGET" "5D"
tap "1M" || bad "1M chip not tappable"
if wait_for "$TARGET 1M chart"; then ok "chart switched to 1M with data"; else bad "no 1M chart"; fi
shot 05-range-1m
tap "1Y" || bad "1Y chip not tappable"
if wait_for "$TARGET 1Y chart"; then ok "back on 1Y"; else bad "1Y chart missing on the way back"; fi

echo "== tap the chart: dotted line and the value at that point"
# A widget gets no touch position: the chart is covered by tap zones. Tap left of centre.
read -r left_x cy <<< "$(dump | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    if n.get("content-desc") == sys.argv[1]:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
        print(x1 + (x2 - x1) * 3 // 10, (y1 + y2) // 2)
        break
' "$TARGET 1Y chart")"
[ -n "$left_x" ] || bad "chart not found"
$ADB shell input tap "$left_x" "$cy"; sleep "$WAIT"
if wait_for "to latest" --contains; then
    desc=$(dump | python3 -I -c 'import re, sys; m = re.search(r"content-desc=\"([^\"]*to latest)\"", sys.stdin.read()); print(m.group(1) if m else "")')
    echo "      $desc"
    if [[ "$desc" =~ ^$TARGET\ 1Y\ chart,\ [0-9][0-9.,]*\ at\ [0-9]{1,2}\ [A-Za-z]{3}\ [0-9]{4},\ (\+|−)?[0-9.,]+%\ to\ latest$ ]]; then
        ok "tapped point: value, date and % to latest"
    else
        bad "tapped point label malformed: '$desc'"
    fi
else
    bad "tapping the chart showed no point"
fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on chart tap" || bad "an activity opened: $(resumed)"
shot 05-chart-point
# Same zone again: the mark goes away.
$ADB shell input tap "$left_x" "$cy"; sleep "$WAIT"
if wait_for "$TARGET 1Y chart"; then ok "second tap on the same spot hides it"; else bad "mark still shown after a second tap"; fi

echo "== offline: the chart area says why, then recovers"
net() { # net enable|disable: Wi-Fi and mobile data
    $ADB shell svc wifi "$1" >/dev/null 2>&1
    $ADB shell cmd wifi set-wifi-enabled "${1}d" >/dev/null 2>&1
    $ADB shell svc data "$1" >/dev/null 2>&1
}
net disable; sleep $((WAIT * 2))
tap "0700.HK" || bad "row 0700.HK not tappable"
if wait_for "1Y chart did not load"; then ok "offline: chart area says it did not load"; else bad "offline: no failure message"; fi
has "No connection" && ok "offline: reason shown (No connection)" || bad "offline: reason missing: $(texts | grep -m3 -iE 'load|connection|error' | tr '\n' ' ')"
shot 05-offline
net enable
# The tap's job retries 10, 20, 30 s later, so the chart should appear within a minute.
if wait_for "0700.HK 1Y chart"; then ok "back online: chart loads without another tap"; else bad "chart did not recover after the network came back"; fi
tap "$TARGET" || bad "row $TARGET not tappable"
wait_for "$TARGET 1Y chart" || bad "focus did not return to $TARGET"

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

echo "== widget theme"
open_app
scroll_to "Dark" && tap "Dark" || bad "Dark theme option"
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
scroll_to "System" && tap "System" || bad "System theme option"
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

echo "== app screen: search, add, typed symbols, reorder, remove, default range"
# Measured here and after two symbols are added: same launcher sizes (no fold in between).
read -r p_n1 p_r1 p_b1 <<< "$(payload "before adding symbols")"
open_app
scroll_top
shot 11-app
search_for nvidia || bad "search field"
if wait_for "Add NVDA"; then ok "search finds NVDA"; else bad "search did not find NVDA"; fi
shot 12-search
tap "Add NVDA" || bad "add button for NVDA"
wait_list NVDA yes && ok "NVDA added to the watchlist" || bad "NVDA not added"
clear_search

# A typo must never reach the widget: typed symbols are checked with Yahoo first.
search_for notarealsymbolx
if wait_for "Add NOTAREALSYMBOLX as typed"; then tap "Add NOTAREALSYMBOLX as typed"; else bad "no 'add as typed' row"; fi
if wait_for "Yahoo has no data for NOTAREALSYMBOLX" --contains; then ok "unknown typed symbol refused"; else bad "unknown typed symbol not refused"; fi
on_list NOTAREALSYMBOLX && bad "unknown symbol was added" || ok "unknown symbol kept off the watchlist"
shot 13-typed-unknown
clear_search

search_for 7974.t
wait_for "Add 7974.T" --contains || bad "7974.T not offered"
sleep "$WAIT" # search results replace the typed row when Yahoo returns the same symbol
if has "Add 7974.T as typed"; then tap "Add 7974.T as typed"; else tap "Add 7974.T"; fi
wait_list 7974.T yes && ok "typed 7974.T added" || bad "typed 7974.T not added"
clear_search
sleep "$WAIT" # let the quotes of the new symbols land, so their rows are full size
read -r p_n2 p_r2 p_b2 <<< "$(payload "two symbols added")"
# Android drops a widget update above ~500 KB (it froze the widget at 545 KB); the app aims for
# 340 KB. Past its row cap the widget lists no more rows, so the capped size is the worst case;
# below it, project the measured cost per row out to the 30 symbols the app allows.
budget=$((340 * 1024))
if [ -n "${p_b1:-}" ] && [ -n "${p_b2:-}" ] && [ "${p_n2:-0}" -gt "${p_n1:-0}" ]; then
    echo "      update size: ${p_b1} B with ${p_r1} rows of ${p_n1} symbols, ${p_b2} B with ${p_r2} rows of ${p_n2}"
    [ "$p_b2" -lt "$budget" ] && ok "widget update $((p_b2 / 1024)) KB with $p_n2 symbols (budget 340 KB, limit ~500 KB)" || bad "widget update too large: $((p_b2 / 1024)) KB with $p_n2 symbols"
    if [ "$p_r2" -lt "$p_n2" ]; then
        ok "list capped at $p_r2 rows (the last counts the rest): $((p_b2 / 1024)) KB is the most any watchlist sends"
    elif [ "$p_r2" -gt "$p_r1" ]; then
        per=$(( (p_b2 - p_b1) / (p_r2 - p_r1) ))
        at30=$(( p_b2 + (30 - p_r2) * per ))
        echo "      ${per} B per row across all sizes; ~$((at30 / 1024)) KB at 30 rows"
        [ "$at30" -lt $((420 * 1024)) ] && ok "projected update at 30 symbols ~$((at30 / 1024)) KB" || bad "projected update at 30 symbols ~$((at30 / 1024)) KB: too close to the ~500 KB limit"
    else
        bad "row count did not change between measurements (${p_r1} -> ${p_r2})"
    fi
else
    bad "could not measure the widget update size (${p_n1:-?}/${p_b1:-?}, ${p_n2:-?}/${p_b2:-?})"
fi

# Drag NVDA's handle onto MC.PA (4 rows up): NVDA takes MC.PA's place.
handle_y() { local xy; xy=$(find_xy "Reorder $1") || return 1; echo "${xy#* }"; }
scroll_to "Reorder NVDA" || bad "NVDA row not on screen"
read -r _ sh <<< "$(screen_wh)"
for _ in 1 2 3 4 5 6; do
    y=$(handle_y NVDA) || break
    if [ "$y" -gt $((sh * 75 / 100)) ]; then swipe_v 60 45
    elif ! has "Reorder MC.PA"; then swipe_v 45 60
    else break; fi
done
from=$(find_xy "Reorder NVDA"); to=$(find_xy "Reorder MC.PA")
if [ -n "$from" ] && [ -n "$to" ]; then
    $ADB shell input swipe ${from% *} ${from#* } ${from% *} ${to#* } 2500
    sleep "$WAIT"
    shot 14-reordered
    order=$(app_file watchlist.json)
    if python3 -I -c 'import json, sys; s = json.loads(sys.argv[1])["symbols"]; sys.exit(s.index("NVDA") > s.index("MC.PA"))' "$order"; then
        ok "drag moved NVDA above MC.PA"
    else
        bad "drag did not reorder: $order"
    fi
else
    bad "NVDA and MC.PA rows not both on screen for the drag"
fi

scroll_to "Remove 7974.T" && tap "Remove 7974.T" || bad "remove button for 7974.T"
wait_list 7974.T no && ok "7974.T removed" || bad "7974.T not removed"
if has "Undo"; then
    tap "Undo"
    wait_list 7974.T yes && ok "Undo puts 7974.T back" || bad "Undo did not restore 7974.T"
    scroll_to "Remove 7974.T" && tap "Remove 7974.T"
    wait_list 7974.T no || bad "7974.T not removed the second time"
else
    bad "no Undo after removing"
fi

scroll_to default_range_5D --id && tap default_range_5D --id || bad "default range control"
for _ in $(seq 1 10); do app_file settings.json | grep -q '"defaultRange":"D5"' && break; sleep 1; done
app_file settings.json | grep -q '"defaultRange":"D5"' && ok "default range 5D saved" || bad "default range not saved: $(app_file settings.json)"
shot 15-app-settings
tap default_range_1D --id || bad "default range back to 1D"

echo "== widget after the edits, and its edit icon"
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"
goto_widget || bad "widget missing after edits"
first=$(texts | grep -m1 -xE 'NVDA|MC\.PA')
[ "$first" = NVDA ] && ok "widget list shows NVDA above MC.PA" || bad "widget order not updated (first of NVDA/MC.PA: '${first:-none}')"
texts | grep -qx "7974.T" && bad "removed 7974.T still in the widget" || ok "removed symbol gone from the widget"
shot 16-widget-edited
home_activity=$(resumed)
tap "Edit watchlist" || bad "widget edit icon"
resumed | grep -q "$PKG/.app.MainActivity" && ok "edit icon opens the app screen" || bad "edit icon opened: $(resumed)"
has "Done" && ok "Done shown when opened from the widget" || bad "no Done button"
shot 17-app-from-widget
tap "Done" || bad "Done button"
[ "$(resumed)" = "$home_activity" ] && ok "Done returns to the home screen" || bad "after Done: $(resumed)"

if emu fold; then
    sleep $((WAIT * 2))
    unlock_home
    open_app
    scroll_top
    shot 18-app-folded
    has "Reorder NVDA" && ok "app screen on the cover screen" || bad "app screen missing rows when folded"
    emu unfold
    sleep $((WAIT * 2))
    unlock_home
fi

open_app
scroll_to "Dark" && tap "Dark" || bad "Dark theme option (app)"
scroll_top
shot 19-app-dark
scroll_to "System" && tap "System"
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"

# Errors from Glance or the widget host, plus any crash of the app itself. (System services
# also mention the package name, e.g. during install, so a plain package grep is too noisy.)
{
    timeout 60 $ADB logcat -d '*:E' 2>/dev/null | grep -E " E (GlanceAppWidget|AppWidgetHostView|RemoteViews)[^:]*:"
    # Logged by the system, not the app: an update too large to deliver, after which the
    # launcher stops listening to the widget (seen as a frozen list).
    timeout 60 $ADB logcat -d '*:E' 2>/dev/null | grep -E "AppWidgetServiceImpl: .*(TransactionTooLarge|Widget host dead)|exceeds maximum bitmap"
    timeout 60 $ADB logcat -d -b crash 2>/dev/null | grep -A3 "Process: $PKG"
} > "$OUT/logcat-errors.txt"
if [ -s "$OUT/logcat-errors.txt" ]; then
    bad "errors in logcat (logcat-errors.txt):"
    head -20 "$OUT/logcat-errors.txt" | sed 's/^/      /'
else
    ok "no widget errors in logcat"
fi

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
