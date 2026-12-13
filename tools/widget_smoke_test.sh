#!/usr/bin/env bash
# On-emulator smoke test for the widget. Uses only adb and tools built into Android
# (uiautomator dump, input, screencap), so the app needs no test dependencies.
#
# Usage: tools/widget_smoke_test.sh [OUT_DIR] [APK]
# Needs a booted device or emulator on adb. Works best on a foldable AVD (-d pixel_fold).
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
shot() { $ADB exec-out screencap -p > "$OUT/$1.png"; echo "      screenshot $OUT/$1.png"; }
dump() { $ADB shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; $ADB shell cat /sdcard/ui.xml; }
find_xy() { dump | python3 -I "$HERE/ui_find.py" "$@"; }
has()  { find_xy "$@" >/dev/null; }
tap()  {
    local xy; xy=$(find_xy "$@") || { echo "      cannot find '$1' on screen"; return 1; }
    # shellcheck disable=SC2086
    $ADB shell input tap $xy; sleep "$WAIT"
}
resumed() { $ADB shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r'; }
wait_for() { # wait_for TEXT [--contains]: poll the screen up to 20 times
    for _ in $(seq 1 20); do has "$@" && return 0; sleep "$WAIT"; done; return 1
}

echo "== setup"
$ADB wait-for-device
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
    $ADB shell settings put global "$s" 0
done
$ADB install -r "$APK" >/dev/null && ok "install" || { bad "install"; exit 1; }
$ADB shell input keyevent KEYCODE_WAKEUP; $ADB shell wm dismiss-keyguard 2>/dev/null

echo "== pin the widget from the app"
$ADB shell am start -W -n "$PKG/.app.MainActivity" >/dev/null; sleep "$WAIT"
shot 01-app
tap "Add widget to home screen" || bad "pin button"
shot 02-pin-dialog
# Launcher3 / Pixel Launcher pin dialog.
tap "Add to home screen" || tap "ADD TO HOME SCREEN" || tap "Add automatically" || bad "pin dialog button"
$ADB shell input keyevent KEYCODE_HOME; sleep "$WAIT"

if wait_for "^GSPC"; then ok "widget rendered (list visible)"; else bad "widget did not render"; fi
has "failed to load" --contains && bad "Glance error layout shown"
shot 03-home

echo "== tap a list row: focus changes in place"
launcher_before=$(resumed)
tap "MC.PA" || bad "row MC.PA not tappable"
if wait_for "LVMH" --contains; then ok "focus switched to MC.PA"; else bad "focus did not switch"; fi
[ "$(resumed)" = "$launcher_before" ] && ok "no activity opened" || bad "an activity opened: $(resumed)"
shot 04-focus-mcpa

echo "== range chip: chart changes in place"
tap "1Y" || bad "1Y chip"
shot 05-range-1y
python3 -I - "$OUT/04-focus-mcpa.png" "$OUT/05-range-1y.png" <<'EOF' && ok "chart changed after 1Y" || bad "screen unchanged after 1Y"
import sys
from PIL import Image, ImageChops
a, b = (Image.open(p).convert("RGB") for p in sys.argv[1:3])
sys.exit(0 if ImageChops.difference(a, b).getbbox() else 1)
EOF
[ "$(resumed)" = "$launcher_before" ] && ok "still on home screen after chip" || bad "an activity opened: $(resumed)"

echo "== fold / unfold"
if $ADB emu fold >/dev/null 2>&1; then
    sleep $((WAIT * 3))
    if wait_for "MC.PA"; then ok "widget present on cover screen"; else bad "widget missing when folded"; fi
    shot 06-folded
    $ADB emu unfold >/dev/null 2>&1; sleep $((WAIT * 3))
    if wait_for "MC.PA"; then ok "widget present after unfold"; else bad "widget missing after unfold"; fi
    shot 07-unfolded
else
    echo "SKIP  fold (not a foldable AVD)"
fi

$ADB logcat -d -s GlanceAppWidget:E AndroidRuntime:E AppWidgetHostView:E > "$OUT/logcat-errors.txt" 2>/dev/null
grep -qE "FATAL|Exception" "$OUT/logcat-errors.txt" && bad "errors in logcat (see logcat-errors.txt)" || ok "no widget errors in logcat"

echo "== $pass passed, $fail failed"
[ "$fail" -eq 0 ]
