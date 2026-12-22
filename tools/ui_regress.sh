#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
#
# Screenshot regression for the settings app on an emulator:
#   tools/ui_regress.sh baseline [serial]   shoot every page, light and dark, as the reference
#   tools/ui_regress.sh check [serial]      shoot again and list the pages that look different
# Pages are opened directly (they aren't exported), which needs adb root: a userdebug emulator image (the
# HomeTint_API37 AVD is one). Shots go to build/ui-regress/<run>/ as raw RGBA (compared row by row below the status
# bar, whose clock changes) and PNG (to look at). Not for a phone: it switches dark mode and opens pages on its own.
set -e
RUN=${1:?baseline or check}
S=${2:-emulator-5558}
PKG=moe.shiomi.hometint
ROOT=$(cd "$(dirname "$0")/.." && pwd)
OUT="$ROOT/build/ui-regress/$RUN"
PAGES="MainActivity MainActivity:LIBRARIES MainActivity:MAKE AppsActivity ChainActivity AddLibraryActivity SettingsActivity AboutActivity"
export MSYS_NO_PATHCONV=1

case "$(adb -s "$S" shell getprop ro.build.type | tr -d '\r')" in
  userdebug|eng) ;;
  *) echo "needs a userdebug or eng image (adb root)" >&2; exit 2 ;;
esac
adb -s "$S" root >/dev/null 2>&1 || true
adb -s "$S" wait-for-device
mkdir -p "$OUT"
night=$(adb -s "$S" shell cmd uimode night | tr -d '\r' | sed 's/.*: //')

for mode in no yes; do
  adb -s "$S" shell cmd uimode night "$mode" >/dev/null
  for p in $PAGES; do
    adb -s "$S" shell am force-stop "$PKG"
    # (Page:TAB: a tab of the start page, opened by its name.)
    page=${p%%:*}
    tab=""
    [ "$page" = "$p" ] || tab="--es moe.shiomi.hometint.extra.OPEN ${p#*:}"
    adb -s "$S" shell am start -W -n "$PKG/.app.ui.$page" $tab >/dev/null
    p=$(echo "$p" | tr ':' '-')
    # (Lists, previews and the status card settle in a few seconds.)
    sleep 4
    adb -s "$S" exec-out screencap > "$OUT/$p-$mode.raw"
    adb -s "$S" exec-out screencap -p > "$OUT/$p-$mode.png"
    echo "$RUN: $p ($mode)"
  done
done
adb -s "$S" shell cmd uimode night "${night:-no}" >/dev/null 2>&1 || true
adb -s "$S" shell am force-stop "$PKG"

if [ "$RUN" = check ]; then
  # (Relative paths: Python on Windows doesn't read Git Bash's /c/... ones.)
  # The status bar (its clock changes) is left out: at most 52 dp at the device's density.
  dpi=$(adb -s "$S" shell wm density | tr -d '' | awk '{print $NF}' | tail -1)
  cd "$ROOT" && python -I tools/ui_diff.py build/ui-regress/baseline "build/ui-regress/$RUN" 0.5 $((52 * dpi / 160))
fi
