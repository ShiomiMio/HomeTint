#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
#
# Every page of the settings app in every language HomeTint has, for a look at the wording and the layout:
#   tools/ui_langs.sh [serial] [languages…]
#   UI_NIGHT=yes tools/ui_langs.sh …          the same in dark mode, into build/ui-langs-night/
# Each page is shot at its top and once scrolled (the title collapsed), per language, into build/ui-langs/<tag>/.
# Single-line text drawn shorter than it is (page titles, chip, button and choice labels; an ellipsis) is logged by the
# app while debug logging is on (Settings › Debug logging) and listed at the end, from cuts.txt. Like ui_regress.sh
# this opens pages directly, which needs adb root (a userdebug emulator image, such as the HomeTint_API37 AVD); not for
# a phone.
set -e
S=${1:-emulator-5558}
[ $# -gt 0 ] && shift
LANGS=${*:-"en en-GB zh-CN zh-TW zh-HK ja ko de es fr pt-BR ru tr ar vi id"}
PKG=moe.shiomi.hometint
ROOT=$(cd "$(dirname "$0")/.." && pwd)
NIGHT=${UI_NIGHT:-no}
if [ "$NIGHT" = yes ]; then OUT="$ROOT/build/ui-langs-night"; else OUT="$ROOT/build/ui-langs"; fi
PAGES="MainActivity MainActivity:LIBRARIES MainActivity:MAKE AppsActivity ChainActivity AddLibraryActivity PackEditActivity SettingsActivity AboutActivity"
export MSYS_NO_PATHCONV=1

case "$(adb -s "$S" shell getprop ro.build.type | tr -d '\r')" in
  userdebug|eng) ;;
  *) echo "needs a userdebug or eng image (adb root)" >&2; exit 2 ;;
esac
adb -s "$S" root >/dev/null 2>&1 || true
adb -s "$S" wait-for-device
if ! adb -s "$S" shell cat "/data/data/$PKG/files/config.json" | grep -Eq '"debug": *true'; then
  echo "turn on Settings › Debug logging first (cut text is only logged then)" >&2
  exit 2
fi
size=$(adb -s "$S" shell wm size | tr -d '\r' | tail -1 | sed 's/.*: //')
w=${size%x*}
h=${size#*x}
mkdir -p "$OUT"
: > "$OUT/cuts.txt"
was=$(adb -s "$S" shell cmd uimode night | tr -d '\r' | sed 's/.*: //')
adb -s "$S" shell cmd uimode night "$NIGHT" >/dev/null
for tag in $LANGS; do
  mkdir -p "$OUT/$tag"
  # (Collected per language: the log buffer doesn't hold a whole run.)
  adb -s "$S" logcat -c
  adb -s "$S" shell cmd locale set-app-locales "$PKG" --user 0 --locales "$tag"
  for p in $PAGES; do
    adb -s "$S" shell am force-stop "$PKG"
    # (Page:TAB: a tab of the start page, opened by its name.)
    page=${p%%:*}
    tab=""
    [ "$page" = "$p" ] || tab="--es moe.shiomi.hometint.extra.OPEN ${p#*:}"
    adb -s "$S" shell am start -W -n "$PKG/.app.ui.$page" $tab >/dev/null
    p=$(echo "$p" | tr ':' '-')
    sleep 3
    adb -s "$S" exec-out screencap -p > "$OUT/$tag/$p.png"
    adb -s "$S" shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300
    sleep 1.5
    adb -s "$S" exec-out screencap -p > "$OUT/$tag/$p-scrolled.png"
  done
  adb -s "$S" logcat -d -s HomeTintUi:W | grep "text cut" | sed 's/.*text cut/text cut/' >> "$OUT/cuts.txt" || true
  echo "ui-langs: $tag"
done
adb -s "$S" shell cmd locale set-app-locales "$PKG" --user 0 --locales ""
adb -s "$S" shell cmd uimode night "${was:-no}" >/dev/null 2>&1 || true
adb -s "$S" shell am force-stop "$PKG"
sort -u -o "$OUT/cuts.txt" "$OUT/cuts.txt"
echo "cut text: $(wc -l < "$OUT/cuts.txt")"
cat "$OUT/cuts.txt"
