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

echo "== pin the widget from the app"
$ADB shell am start -W -n "$PKG/.app.MainActivity" >/dev/null; sleep "$WAIT"
shot 01-app
tap "Add widget to home screen" || bad "pin button"
sleep "$WAIT"
shot 02-pin-dialog
# Pixel Launcher / Launcher3 pin sheet; wording differs between versions.
if tap "Add to home screen" || tap "ADD TO HOME SCREEN" || tap "Add automatically" || tap "ADD AUTOMATICALLY"; then
    ok "pin dialog accepted"
else
    bad "pin dialog button not found"
fi
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"

if wait_for "^GSPC"; then ok "widget rendered (list visible)"; else bad "widget did not render"; fi
# Glance's error layout ("Can't show content" / "Glance App Widget Error").
if has "show content" --contains || has "Glance App Widget Error" --contains; then bad "Glance error layout shown"; else ok "no Glance error layout"; fi
shot 03-home
highlights 03-home "^GSPC" "1D"

echo "== tap a list row: focus changes in place"
launcher_before=$(resumed)
echo "      foreground: $launcher_before"
tap "MC.PA" || bad "row MC.PA not tappable"
if wait_for "LVMH" --contains; then ok "focus header switched to MC.PA"; else bad "focus header did not switch"; fi
if wait_for "MC.PA 1D chart"; then ok "chart shows MC.PA 1D"; else bad "chart did not switch to MC.PA"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on row tap" || bad "an activity opened: $(resumed)"
shot 04-focus-mcpa
highlights 04-focus-mcpa "MC.PA" "1D"

echo "== range chip: chart changes in place"
tap "1Y" || bad "1Y chip not tappable"
if wait_for "MC.PA 1Y chart"; then ok "chart switched to 1Y"; else bad "chart did not switch to 1Y"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened on chip tap" || bad "an activity opened: $(resumed)"
shot 05-range-1y
highlights 05-range-1y "MC.PA" "1Y"

echo "== fold / unfold"
if emu fold; then
    sleep $((WAIT * 2))
    unlock_home
    echo "      folded: $($ADB shell wm size | tr -d '\r' | tr '\n' ' ')"
    # Folding returns the launcher to its default page; the widget may be on another one.
    if goto_widget; then ok "widget present on cover screen"; else bad "widget missing when folded"; fi
    # The chart's description names the focused symbol; the small layout always shows 1D.
    has "MC.PA 1" --contains && ok "focus kept when folded" || bad "focus lost when folded"
    shot 06-folded
    emu unfold || bad "unfold command"
    sleep $((WAIT * 2))
    unlock_home
    goto_widget || bad "widget missing after unfold"
    if has "MC.PA 1Y chart"; then ok "widget back with MC.PA 1Y after unfold"; else bad "focus or range lost after unfold"; fi
    shot 07-unfolded
    highlights 07-unfolded "MC.PA" "1Y"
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

echo "== $pass passed, $fail failed"
[ "$fail" -eq 0 ]
