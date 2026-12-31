<p align="center">
  <img src="docs/readme/sticker.png" width="560" alt="HomeTint">
</p>

<p align="center">
  <b>English</b> · <a href="README.zh-Hans.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://shiomi.moe/hometint/">Website</a> · <a href="https://icons.shiomi.moe/">Community libraries</a> · <a href="https://github.com/ShiomiMio/HomeTint/releases">Download</a>
</p>

HomeTint is an icon theme store for Pixel and other AOSP-based Android. An icon library, from the online community or
made by you, holds Monet icons and colour icons; HomeTint turns it into an icon pack on the phone. In launchers that
use icon packs, every app gets an icon in the wallpaper's colours without root (ColorOS / OxygenOS's launcher also
takes icon packs, but shows one icon per app everywhere). With root, the LSPosed edition also works in Pixel Launcher
and AOSP Launcher3, and on ColorOS / OxygenOS shows Monet icons on the home screen and keeps colour icons everywhere
else.

<p align="center">
  <img src="docs/readme/en/home.png" width="24%" alt="Home screen with HomeTint's icons">
  <img src="docs/readme/en/libraries.png" width="24%" alt="Icon libraries and a library's menu">
  <img src="docs/readme/en/pack.png" width="24%" alt="The page of an icon pack made by HomeTint">
  <img src="docs/readme/en/icons.png" width="24%" alt="The icon pack's icons">
</p>
<p align="center"><sub>Pixel Launcher on Android 17 · icon libraries · an icon pack made by HomeTint · its icons</sub></p>

## A theme store for AOSP-based Android

- **Browse and apply**: download a library from the community and apply it as an icon pack in Lawnchair, Nova,
  Kvaesitso or any other launcher that uses icon packs. With root, the LSPosed edition applies it in Pixel Launcher and
  AOSP Launcher3 directly.
- **Any icon pack in the system launcher** (LSPosed edition): Icon look › Launcher icon pack applies an installed
  icon pack in Pixel Launcher and AOSP Launcher3 with all of its format: calendars showing today's date, clocks whose
  hands turn, icons for the default browser, phone and other apps the pack names by role, and its back plate, mask
  and scale for apps it has no icon for. One UI Home shows the pack chosen there too. On ColorOS / OxygenOS and OriginOS,
  which apply the pack themselves, HomeTint adds the calendars, clocks and role icons they leave out.
- **Stay up to date**: a new version of a library updates the installed one in place, and icon packs rebuild when your
  icons or apps change.
- **Every app covered**: apps without a themed icon get one from a library, from the system's redrawn icons or
  generated from the app icon.

## Icon libraries: Monet and colour icons

An icon library is a zip that holds both kinds of icons, matched to apps by package name:

- **Monet icons**: white shapes tinted in the wallpaper's colours (themed-icon style).
- **Colour icons**: full-colour icons, shown as designed or cut to the system shape.

Libraries come from the community, from installed themed-icon packs (Lawnicons, Arcticons and others), from any library
zip or Huawei / Honor theme (.hwt or .hnt; Monet icons can be generated from its icons), or from an icon pack converted for
personal use, installed or as an APK file. HomeTint bundles no third-party icons. A library can also be saved as a
Huawei / Honor theme, anywhere or in the folder the Themes app reads. In that folder HomeTint marks themes that are
behind their library and updates them, and can replace the icons of any other theme with a library's icons, leaving
the rest of the theme unchanged. An icon pack's APK file converts to a theme, and a theme to an icon pack APK, without
installing either. Icon packs and themes made of a library carry the library too, so converting them back gives
the same library (unless Settings › Make › Conversion says only what takes effect). The themes page shows on EMUI, HarmonyOS and MagicOS, and elsewhere once switched on in Settings
(not yet tested on a Huawei or Honor phone).

Other systems' themes are read the same way, on every phone: HyperOS / MIUI (.mtz), OriginOS (.itz), ColorOS /
OxygenOS (free themes; a paid theme's icons are encrypted) and One UI's theme and icon packages. Each can be imported
as a library or converted into an icon pack APK or a Huawei / Honor theme. "Themes on this device" lists the themes in
folders you choose (the system's own download folder first), One UI's, and with root (LSPosed edition) the theme in
use and those the system comes with. Their theme apps take only their own store's or signed files, so HomeTint makes
no theme for them; on HyperOS, whose launcher reads no icon packs, the LSPosed edition writes its icons into the
applied theme instead (see below).

To make your own, pick icons app by app from the ones your apps show now, or follow
[Creating icon libraries](docs/CREATING_LIBRARIES.md). [`hometint-libtools`](docs/LIBRARY_TOOLS.md) checks a
library and packs it as small as possible.

## Icon packs made on your phone

- **Make an icon pack**: HomeTint builds an icon pack app from your icons on the phone and installs it.
- **A page of its own**: each pack has a Material 3 Expressive page with its icons, how many of the phone's apps it
  covers, author and licence details and how to apply it.
- **Share or sell it**: set your own package name, version and signing key, add ways to support you and icon requests
  by e-mail, or export an Android project to build an app bundle for stores. Before a pack is installed or shared,
  HomeTint checks that it holds only its template and your icons and requests no permissions. See
  [Publishing icon packs](docs/PUBLISHING_PACKS.md).

## Online community

On [icons.shiomi.moe](https://icons.shiomi.moe/) and in the app:

- **Find**: search, and sort by most liked, most downloaded, best rated or popular this week.
- **Follow**: like and bookmark libraries, follow authors, visit their pages and support them directly.
- **Share**: sign in with GitHub to upload your libraries and their new versions.
- **Publish from GitHub**: link a public repository of your own, and every new release with the library's `.zip`
  attached becomes a new version ([how it works](docs/COMMUNITY.md#655-publishing-from-a-github-repository)).
- **Rate**: recommend a library or not and write a review. The overall rating uses Steam's terms (Very Positive,
  Mixed…), and the author can reply to each review.
- **Wish and tell**: wish for the icon of an app a library doesn't have yet, or tell its author about a problem with an
  icon. HomeTint says when a wish came true or a problem was fixed; the author doesn't see who wrote.

<p align="center">
  <img src="docs/readme/en/community.png" width="24%" alt="Community icon libraries">
  <img src="docs/readme/en/library.png" width="24%" alt="A community library's details and Monet icons">
</p>
<p align="center"><sub>the community's icon libraries · a library's details and Monet icons</sub></p>

Anyone can run a community server ([hosting a server](docs/SELF_HOSTING.md)), and the app can use several.
The community can be switched off in Settings. See the [privacy policy](docs/PRIVACY.md) and the
[usage policy](docs/RULES.md).

## Also in HomeTint

- **Per app**: pick the source (app's own, system redraw, four ways of generating, icon library, an icon-pack icon, an
  image, another app's layer, original) and the size (30–150 %).
- **Icon presets**: save the libraries in use, the icons you changed and the icon look together, and switch between them.
- **Colour icons alike**: one shape (the system's, rounded rectangle, circle, square, cookie or arch) and one size for all
  colour icons, in the launcher and in the icon packs you make.
- **ColorOS and OxygenOS** (LSPosed edition): Monet icons on the home screen, in home-screen folders and in the dock
  only; the drawer, search and recents keep the ART+ icons, or show a library's colour icons. App open and close
  animations use the themed icon too. Optionally, colour icons in Settings, the share sheet and other system screens.
  Colour clocks and calendars from icon libraries that keep them move with the time, and so do Monet calendars.
- **One UI Home and OriginOS' launcher** (LSPosed edition): a library's colour icons, or Monet icons on the home screen
  only or everywhere (Icon look), with clocks and calendars that move with the time, and optionally Change icon in the menu shown when
  you touch and hold an app. Tested with the makers' launchers on emulators, not yet on a Samsung or vivo phone.
- **HyperOS** (LSPosed edition, root; experimental): "Use colour icons in system screens" writes HomeTint's icons into the applied
  theme, for the home screen, Settings and every other app; the rest of the theme stays, and turning it off puts the
  previous icons back. The module's System Framework scope keeps HyperOS from putting the default icons back. Icons
  for dark mode are written too. With it on, "Launcher icon pack" applies an installed icon pack the same way. Clocks and calendars
  from icon packs and from icon libraries that keep them move with the time; the theme's own live icons of other apps stay. Not yet tested on a Xiaomi phone.
- **Pixel Launcher and AOSP Launcher3 (Android 13–17)** (LSPosed edition): the system's themed-icon switch decides where
  Monet icons show. Clocks and calendars from icon libraries that keep them, colour and Monet, move with the time.
  Changes apply in place, without restarting the launcher; if the launcher keeps crashing, the module turns itself off.
- **Move over** (LSPosed edition, root): icons set app by app in Lawnchair (and Neo Launcher) and Kvaesitso.
- **The app**: Material 3 Expressive in your wallpaper's colours; two panes on tablets and unfolded foldables;
  keyboard, mouse, drag and drop and TalkBack. Backup of all settings and custom icons in one zip, by hand or after
  each change.
- **Languages**: English (US / UK), 简体中文, 繁體中文 (Taiwan / Hong Kong), 日本語, 한국어, Deutsch, Español, Français,
  Português (Brasil), Русский, Türkçe, العربية, Tiếng Việt, Bahasa Indonesia; icon pack pages in the same languages.

## Download

[GitHub Releases](https://github.com/ShiomiMio/HomeTint/releases). The two editions can be installed side by side.

| | No-root edition | LSPosed edition |
|---|---|---|
| File | `HomeTint-v*-noroot.apk` | `HomeTint-v*.apk` |
| Needs | Android 12 or newer | Root and LSPosed or Vector (API 102 or newer) |
| Icons appear in | Launchers that use icon packs | The system launcher, and launchers that use icon packs |

Settings › Backup and restore › Move settings to … moves settings and icon libraries to the other edition. Icon packs stay with
the edition that made them.

The LSPosed edition is also in the LSPosed module repository (`moe.shiomi.hometint`). Setup:

1. Install LSPosed or Vector (API 102 or newer).
2. Install `HomeTint-v*.apk`.
3. LSPosed → Modules → enable HomeTint with your launcher in scope (ColorOS' System Launcher, Pixel Launcher,
   Launcher3, One UI Home or OriginOS' launcher); on HyperOS select System Framework instead.
4. Tap "Restart launcher" on HomeTint's start page, or reboot (on HyperOS, reboot). On ColorOS / OxygenOS, keep the
   system icon style on ART+.

To uninstall, turn off "Use colour icons in system screens" first if it is on, uninstall the app, then restart the
launcher or reboot.

## For developers

| Document | What it covers |
|---|---|
| [Creating icon libraries](docs/CREATING_LIBRARIES.md) | Making a library by hand, step by step |
| [Library tools](docs/LIBRARY_TOOLS.md) | `hometint-libtools`: check a library, pack it as small as it can be (aliases written for you), unpack it, start a new one; CI example |
| [Library format](docs/LIBRARY_FORMAT.md) | Every rule of the format |
| [Publishing icon packs](docs/PUBLISHING_PACKS.md) | Package names, signing keys, licences, store builds |
| [Community](docs/COMMUNITY.md), [hosting a server](docs/SELF_HOSTING.md) | The community server's API, and running your own |

### Building

JDK 17+ and the Android SDK (compileSdk 37.2: `platforms/android-37.2`).

```bash
./gradlew distApk
```

The APKs go to `dist/`: `HomeTint-v<version>.apk` (LSPosed edition) and `HomeTint-v<version>-noroot.apk` (no-root
edition), built from the same code as the Gradle flavours `lsposed` and `noroot`.
`./gradlew verify` runs the unit tests of all modules and Android Lint, as CI does. Compiler and Lint
warnings fail the build (`-Phometint.allowWarnings` lets them through for a local experiment). `./gradlew :libtools:libtoolsJar` builds the library tools and `./gradlew :server:serverJar` the
community server; add `-Phometint.serverOnly=true` for either where there is no Android SDK.

UI text: one file per language in `tools/i18n/<language>.json` (`en.json` is the source, `NOTES.md` is for translators,
shared terms are in `tools/i18n/GLOSSARY.md`). Edit them and run `python tools/strings_gen.py`: it checks for missing
entries, placeholders and plural forms, then writes the `strings.xml` files (also the icon pack template's and the
community server's page text). `python tools/glossary_check.py` checks the shared terms. CI runs both too. Don't edit
generated files.

Release signing: `keystore.properties` in the project root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`)
or the environment variables `HOMETINT_STORE_FILE`, `HOMETINT_STORE_PASSWORD`, `HOMETINT_KEY_ALIAS`,
`HOMETINT_KEY_PASSWORD`. Without either, the APKs are unsigned
(`HomeTint-v<version>-unsigned.apk`) and can't be installed; to try a build, use `./gradlew :app:assembleNorootDebug` or
`:app:assembleLsposedDebug`, signed with your debug key.

### How it works

- `hook/`: hooks in the launcher process. ColorOS launcher (`Hooks`): they attach a monochrome layer and an ART+-shaped
  plate to the icons the launcher caches, and let the launcher draw its own themed icon only on the home screen, in
  folders and the dock. Launcher3-based launchers (`Launcher3Hooks`): when the launcher asks its icon provider for an
  icon, they hand over HomeTint's monochrome layer or colour icon and write the configuration into the icon cache's
  state, so the icons are rebuilt when it changes.
- `core/`: source resolution and rendering shared by the launcher and the settings app, so previews match.
- `app/`: the settings app. The configuration lives in the app and is published to the launcher through LSPosed
  remote preferences and remote files.
- `format/`: the library format, shared by the app, the community server (`server/`) and the library tools
  (`libtools/`).
- `apk/`: writes icon pack APKs on the phone (binary XML, `resources.arsc`, zip alignment, APK signing), in plain
  Kotlin with no Android imports, so it is tested against `aapt2` and `apksigner`.
- `iconpack/`: the icon packs' own app (Apache-2.0) that `apk/` fills in, and `iconpack/project/`, the Android project
  HomeTint exports for building a pack in Android Studio.
- `server/`: the community server; `libtools/`: the library tools; `third_party/`: material-color-utilities, vendored.
- `tools/`: `strings_gen.py` (interface text), `hook_precheck.py` (hook targets against a launcher APK),
  `ui_regress.sh` and `ui_langs.sh` (screenshots of every page on an emulator).

## Acknowledgements

HomeTint builds on the work and documentation of these projects:

- [LSPosed](https://github.com/LSPosed/LSPosed) and [libxposed](https://github.com/libxposed): the framework the LSPosed edition runs on.
- [material-color-utilities](https://github.com/material-foundation/material-color-utilities): the colours Monet icons are drawn in.
- [ADW Launcher](https://github.com/AnderWeb/android_packages_apps_Launcher), [Nova Launcher](https://novalauncher.com), [Lawnchair](https://github.com/LawnchairLauncher/lawnchair), [Kvaesitso](https://github.com/MM2-0/Kvaesitso) and [CandyBar](https://github.com/zixpo/candybar): the icon pack conventions HomeTint reads and writes.
- [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) and [Arcticons](https://github.com/Arcticons-Team/Arcticons): open icon sets whose licences HomeTint shows when it makes a library from them.
- [HyperIconPack](https://github.com/yungui314/HyperIconPack): how HyperOS checks and reloads the applied theme's icons, which HomeTint's HyperOS support follows.
- [Magic Themer](https://github.com/tzii/magic-themer): its research on Honor MagicOS themes (how the launcher names icons, the description, titles and archive layout the theme app accepts).
- [Huawei-To-Honor-Theme-Converter](https://github.com/buergerr/Huawei-To-Honor-Theme-Converter) and [Huawei_theme_package_utils](https://github.com/yanhuajun/Huawei_theme_package_utils_v9.x): the names Huawei and Honor themes give system apps' icons.

## Support

Ethereum and other EVM chains: `0x065DD4B7409FCFC466373ed2E3b693a6262d0D0E`

## Licence

© 2026 汐見未央 (ShiomiMio). [GPL-3.0-or-later](LICENSE). Third-party components: [NOTICE](NOTICE).

The icon pack template (`iconpack/`: the page and code inside every pack HomeTint makes) is licensed separately under
[Apache-2.0](iconpack/LICENSE), see [iconpack/NOTICE](iconpack/NOTICE). Icon packs made with HomeTint may be shared,
published and sold under the terms their authors choose (see [Publishing icon packs](docs/PUBLISHING_PACKS.md)),
keeping the notice every pack carries (the pack's page › About › Open-source licenses). A pack's icons and texts are
its author's; icons taken from other icon libraries keep those libraries' licences.

The author's profile picture in About (`app/src/main/res/drawable-nodpi/author_avatar.webp`) is an illustration by [あうち](https://www.pixiv.net/users/68895837), © あうち, used with
the artist's permission. It is not covered by the GPL or any other licence of this repository and may not be used
elsewhere without the artist's permission.
