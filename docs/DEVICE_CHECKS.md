# Real-device checklist (ColorOS)

**English** · [简体中文](DEVICE_CHECKS.zh-Hans.md) · [繁體中文](DEVICE_CHECKS.zh-Hant.md) · [日本語](DEVICE_CHECKS.ja.md)

The emulator (Pixel Launcher) cannot test the paths specific to ColorOS. After every change to the hook code and every
update of the phone's launcher, check in the order below. Confirm from the log whatever the log can show, without
operating the phone.

## 0. Preparation

```sh
adb connect <phone address>
python -I tools/hook_precheck.py <OplusLauncher.apk pulled from the phone>   # run before restarting the launcher; see RELEASING.md
```

The module log is in `/data/adb/lspd/log/modules_*.log` (root needed). On ColorOS, HomeTint's log does not go to
logcat.

```sh
adb shell su -c "grep -h 'moe.shiomi.hometint' /data/adb/lspd/log/modules_*.log | grep -v 'Loading\|Loaded' | tail -40"
```

## 1. What the log alone can confirm

| Item | The log should have | It should not have |
|---|---|---|
| All hooks installed | `hooks installed for com.android.launcher, v… (<version>…)` | `install failed`, `skip hook` |
| Started successfully | `launcher started, crash streak cleared` | `crash counted` |
| Monet icons in animations | `themed bitmaps active for animations`, `themed bitmaps: N built in M ms` | `themed bitmap failed` |
| Icon state recorded per app | `icon cache state: per app (…)` | `whole config`, `no config stamp` |
| Colour icons (when an icon library has colour icons) | `colour icons active (…)` | `colour icon failed`, `colour file … missing` |
| Refresh after a settings change | `config changed (stamp …), refreshing icons` | `icon refresh failed` |
| The settings app can reach the module | (no `status bridge unavailable`) | `status bridge unavailable` |

Status card on the start page: `Active` means the status channel works. If it shows "HomeTint couldn't start in the
launcher", "Export logs" on the status card includes the error details.

## 2. What needs a look (a few minutes)

1. Home screen: change one app's Monet icon (App icons › an app) and go back to the launcher; only that app's icon
   changes, and the other icons do not flicker.
2. Drawer and search: colour icons (if a library with colour icons is in use) show in the drawer, search and recents;
   with "Crop to system icon shape", their shape matches the system icons.
3. Colour icons in system screens (Icon look › Use colour icons in system screens, when on): the app list in Settings and
   the share menu show colour icons.
4. App icons › Grid view: switch to "Colour icons"; apps without a colour icon show their original launcher icon (ART+),
   with the same shape as in the launcher.
5. Icon packs: create a new icon pack; on its page, "Use in a launcher" has "System Launcher"; tap it to open the theme
   editor, where the pack can be chosen under Launcher › Icons (preview only; no need to apply it).
6. The status card on the start page changes to "Active" within a few seconds after the launcher restarts.

## 3. When something goes wrong

- Export the logs first (Settings › Troubleshooting › Export logs, or the button on the status card).
- The exception after `install failed` names the hook; run `tools/hook_precheck.py` against the launcher's APK to
  confirm whether the target is missing or an abstract method.
- Do not delete `app_icons.db`; write to `/data/oplus/uxicons` only after confirming, and back it up first.

## 4. HyperOS (system icons as the applied theme)

1. LSPosed: HomeTint's scope has System Framework (turning the switch on asks for it); after a restart, logcat has
   `theme guard: N check(s) in system_server` with N ≥ 1.
2. Icon look › Use colour icons in system screens: the summary line shows no problem; `/data/system/theme/icons` holds
   `META-INF/hometint.properties` and `res/drawable-xxhdpi/<package>.png`; the home screen and Settings show the icons.
3. Wait past the theme check (30 minutes after a start, then every 8 hours): the icons stay.
4. Change the wallpaper: the icons follow within a minute. Switch dark mode: the icons change within
   seconds, once they are written again (HyperOS 4's home screen has no dark icons of its own). With another app open
   they change up to 15 seconds after it is left (after an hour at the latest), and the app is not built anew.
5. With a library or a chosen icon pack that has a clock or a calendar: its icon moves with the time
   (`layer_animating_icons/<package>/` in the icons); an app HomeTint draws no icon for keeps the theme's live icon.
6. A theme whose icons come in layers (`res/drawable-xxhdpi/<package>/0.png`, `1.png`): an app HomeTint draws no icon
   for keeps the theme's icon.
7. Restart the phone and don't open HomeTint: the icons still follow dark mode. On Chinese builds HomeTint's Autostart
   permission is on for as long as the switch is.
8. Turn the switch off: the icons from before come back and `/data/system/theme/.runtime/hometint` is gone.
