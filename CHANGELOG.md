# Changelog

## 1.0.2 (2026-12-06)

- Converting an icon pack: an app whose entry point the pack names differently (system apps differ between phones)
  now gets the pack's icon for its package. With colour icons, apps the pack has no icon for can take their own icon
  with the pack's back plate and mask, as launchers draw them.
- A library converted from an icon pack keeps the pack's back plate and mask, its calendars' icons for each day and
  the entry points it names. Icon packs made in HomeTint now also cover apps that aren't on the phone they are made
  on, under every entry point known for them; colour icon packs carry the back plate and mask, and calendar icons
  show the date.
- Library zips carry these too ([library format](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_FORMAT.md)
  §2.4, §2.5); earlier versions ignore them. hometint-libtools checks, packs and unpacks them.
- Huawei/Honor themes page: importing a theme whose folder access was taken back shows "Couldn't read this file"
  instead of closing HomeTint.

## 1.0.1 (2026-12-05)

- Huawei / Honor themes (.hwt): import one as an icon library (its icons as colour icons, as the source of Monet icons,
  or both), and export a library as a theme, saved anywhere or installed in the folder the Themes app reads. Not yet
  tried on a Huawei or Honor phone.
- Icon pack APK files and themes convert into each other, without installing either.
- An icon library can be made from an icon pack's APK file without installing the pack: from Import, or from the pack
  choice when converting an icon pack.
- A library converted from an icon pack no longer makes the pack's author the default author of your next library.
- A file opened from another app that gives HomeTint no access to it now shows "Couldn't read this file" instead of
  closing HomeTint.
- Huawei/Honor themes page: the themes in the Themes app's folder. HomeTint's own can be updated when their library or
  the wallpaper colours change; any theme's icons can be replaced with a library's, keeping the rest of the theme;
  themes can be added, or deleted with Undo. Shown on EMUI, HarmonyOS and MagicOS; elsewhere it can be switched on in
  Settings.
- LSPosed edition: HomeTint's icons in Pixel Launcher and AOSP Launcher3 on Android 13, 14 and 15. On Android 16,
  changes now apply without restarting the launcher.

## 1.0.0 (2026-12-05)

Initial release.

- Icon libraries with Monet icons, which take your wallpaper's colours, and colour icons. Get them from the community,
  move them over from Lawnicons or Arcticons, or import a library zip.
- Icon packs made on your phone for Lawnchair, Nova, Kvaesitso and other launchers that use icon packs, no root
  needed. Packs can be shared or sold.
- Online community at [icons.shiomi.moe](https://icons.shiomi.moe/): search, likes, following authors, tips, ratings
  and reviews.
- LSPosed edition: Monet icons in Pixel Launcher and AOSP Launcher3, and on the ColorOS / OxygenOS home screen.
- Two editions that can be installed together: no-root (Android 12 or newer) and LSPosed (root, and LSPosed or Vector
  API 102 or newer).
- New versions from GitHub, checked in the app.
- 16 languages; Material 3 Expressive; two panes on tablets and foldables.
