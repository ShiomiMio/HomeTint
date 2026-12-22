#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
#
# Phone screenshots for the no-root edition's store listing, per listing language, into
# fastlane/metadata/android/<locale>/images/phoneScreenshots/:
#   PACK=<an installed HomeTint pack> tools/store_shots.sh [serial] [locale=app-language …]
# The window is set to 1080 x 2160 (stores take at most 2:1) at 420 dpi and put back afterwards. Pages are opened
# directly, which needs adb root (a userdebug emulator image such as the HomeTint_API37 AVD); not for a phone.
# The icon packs list is the LSPosed edition's (the same page in both editions) when the no-root edition has made none.
# Shoot a set-up with real icons and packs: the apps, rules and packs there are what the listing shows.
set -e
S=${1:-emulator-5558}
[ $# -gt 0 ] && shift
LANGS=${*:-"en-US=en zh-CN=zh-CN zh-TW=zh-TW"}
APP=moe.shiomi.hometint.noroot
LSPOSED=moe.shiomi.hometint
PACK=${PACK:?set PACK to the package of an installed HomeTint pack}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
export MSYS_NO_PATHCONV=1

case "$(adb -s "$S" shell getprop ro.build.type | tr -d '\r')" in
  userdebug|eng) ;;
  *) echo "needs a userdebug or eng image (adb root)" >&2; exit 2 ;;
esac
adb -s "$S" root >/dev/null 2>&1 || true
adb -s "$S" wait-for-device
adb -s "$S" shell wm size 1080x2160
adb -s "$S" shell wm density 420
was=$(adb -s "$S" shell cmd uimode night | tr -d '\r' | sed 's/.*: //')
adb -s "$S" shell cmd uimode night no >/dev/null
# A tidy status bar (System UI demo mode): 12:00, full Wi-Fi and battery, no notifications.
demo() { adb -s "$S" shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
adb -s "$S" shell settings put global sysui_demo_allowed 1
demo enter
demo clock -e hhmm 1200
demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e fully true
demo network -e mobile hide
demo notifications -e visible false

shot() { # <out> <package> <activity> [scroll | tab name]
  adb -s "$S" shell am force-stop "$2"
  # (A top-level page is a tab of the start page: opened by its name.)
  tab=""
  [ -z "$4" ] || [ "$4" = scroll ] || tab="--es moe.shiomi.hometint.extra.OPEN $4"
  adb -s "$S" shell am start -W -n "$2/$3" $tab >/dev/null
  sleep 3
  if [ "$4" = scroll ]; then
    # (Past the pack's rows to its icons.)
    for _ in 1 2; do
      adb -s "$S" shell input swipe 540 1800 540 300 500
      sleep 1
    done
    sleep 0.5
  fi
  adb -s "$S" exec-out screencap -p > "$1"
}

for pair in $LANGS; do
  locale=${pair%%=*}
  tag=${pair#*=}
  out="$ROOT/fastlane/metadata/android/$locale/images/phoneScreenshots"
  mkdir -p "$out"
  for p in "$APP" "$LSPOSED" "$PACK"; do adb -s "$S" shell cmd locale set-app-locales "$p" --user 0 --locales "$tag"; done
  packs=$APP
  [ -n "$(adb -s "$S" shell ls "/data/data/$APP/files/icon_packs.json" 2>/dev/null | tr -d '\r')" ] || packs=$LSPOSED
  shot "$out/1_pack.png" "$PACK" moe.shiomi.hometint.iconpack.PackActivity
  shot "$out/2_pack_icons.png" "$PACK" moe.shiomi.hometint.iconpack.PackActivity scroll
  shot "$out/3_home.png" "$APP" moe.shiomi.hometint.app.ui.MainActivity
  shot "$out/4_apps.png" "$APP" moe.shiomi.hometint.app.ui.AppsActivity
  shot "$out/5_libraries.png" "$APP" moe.shiomi.hometint.app.ui.MainActivity LIBRARIES
  shot "$out/6_packs.png" "$packs" moe.shiomi.hometint.app.ui.MainActivity MAKE
  echo "store shots: $locale"
done
for p in "$APP" "$LSPOSED" "$PACK"; do adb -s "$S" shell cmd locale set-app-locales "$p" --user 0 --locales ""; done
adb -s "$S" shell cmd uimode night "${was:-no}" >/dev/null 2>&1 || true
demo exit
adb -s "$S" shell settings put global sysui_demo_allowed 0
adb -s "$S" shell wm size reset
adb -s "$S" shell wm density reset
