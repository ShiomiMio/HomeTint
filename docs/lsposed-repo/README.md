# HomeTint

Monet and colour icons for every app, from icon libraries. The LSPosed edition puts them into the system launcher
itself:

- **ColorOS / OxygenOS** (System Launcher): Monet icons on the home screen, in home-screen folders and in the dock; the
  app drawer, search and recents get the library's colour icons in the ART+ shape. App open and close animations use
  the themed icon too. Optionally, colour icons in Settings, the share sheet and other system screens.
- **Pixel Launcher** and **AOSP Launcher3** (Android 13–17): Monet icons wherever the launcher shows themed icons, the
  library's colour icons everywhere else.
- **One UI Home** and **OriginOS' launcher**: the library's colour icons, or Monet icons on the home screen only or
  everywhere, with clocks and calendars that move with the time.
- **HyperOS** (root; experimental): the library's icons in the applied theme, for the home screen, Settings and every
  other app.

Changes apply in place, without restarting the launcher. If the launcher keeps crashing, the module turns itself off.

## Icon libraries

A library is a zip with Monet icons and colour icons, matched to apps by package name. Get libraries from the
community, move over Lawnicons, Arcticons and other themed-icon packs, import any library zip or Huawei / Honor theme
(.hwt), convert an icon pack for personal use (installed, or straight from its APK file), or pick icons app by app and
make your own. HomeTint bundles no third-party icons. A library can also be exported as a Huawei / Honor theme.

Apps the library doesn't cover get the system's redrawn icon or one generated from the app icon. Per app, pick the
source (app's own, system redraw, four ways of generating, icon library, an icon-pack icon, an image, another app's
layer, original) and the size (30–150 %).

## Icon packs made on your phone

Pick a library and tap "Install as icon pack": HomeTint builds an icon pack app for launchers that use icon packs. Set
your own package name, version and signing key, and add ways to support you and icon requests by e-mail. Export it as
an APK, or as an Android project to build an app bundle for stores. Every pack is checked before it is installed or
shared: HomeTint's template and your icons only, no permissions.

## Community

[icons.shiomi.moe](https://icons.shiomi.moe/), on the web and in the app: search and sort libraries, like and bookmark
them, follow authors and support them; recommend a library or not and write a review; wish for an icon or tell the
author about a problem with one; sign in with GitHub to upload libraries, or link a repository of your own so that every
release with a library zip becomes a new version. The community can be switched off in Settings.

## The app

Material 3 Expressive in your wallpaper's colours, two panes on tablets and unfolded foldables, 16 languages. Backup of
all settings and custom icons in one zip; log export.

## Setup

Requires LSPosed or Vector with libxposed API 102 or newer.

1. Enable HomeTint with your launcher in scope: System Launcher (`com.android.launcher`), Pixel Launcher
   (`com.google.android.apps.nexuslauncher`), Launcher3 (`com.android.launcher3`), One UI Home
   (`com.sec.android.app.launcher`) or OriginOS' launcher (`com.bbk.launcher2`). On HyperOS select System Framework
   instead.
2. On ColorOS / OxygenOS, keep the system icon style on ART+.
3. Tap "Restart launcher" on HomeTint's start page, or reboot (on HyperOS, reboot).

To uninstall, turn off "Use colour icons in system screens" first if it is on, uninstall the app, then restart the
launcher or reboot.

Source code, changelog, the no-root edition and issues: https://github.com/ShiomiMio/HomeTint

---

# HomeTint

用图标库给每个应用配上莫奈图标和彩色图标。LSPosed 版直接改系统桌面：

- **ColorOS / OxygenOS**（系统桌面）：主屏幕、主屏幕文件夹和底栏用莫奈图标；应用抽屉、搜索和最近任务换用图标库的彩色图标，保持
  ART+ 形状。打开、关闭应用的动画也用主题图标。可选：设置、分享菜单等系统界面也用彩色图标。
- **Pixel Launcher** 和 **AOSP Launcher3**（Android 13–17）：桌面显示主题图标的地方用莫奈图标，其他地方用图标库的
  彩色图标。
- **One UI 桌面**和 **OriginOS 桌面**：使用图标库的彩色图标，或莫奈图标（可选仅主屏幕或所有位置）；时钟和日历会随时间变化。
- **HyperOS**（需 root；实验性）：把图标库的图标写入正在使用的主题，桌面、设置和其他应用都会显示。

更改即时生效，不用重启桌面；桌面连续崩溃时，模块会自动停用。

## 图标库

图标库是一个 zip，同时放莫奈图标和彩色图标，按包名匹配应用。可以从社区下载，从 Lawnicons、Arcticons 等主题图标包迁移，导入任意图标库
zip，也可以逐个应用挑图标，做成自己的图标库。HomeTint 不附带任何第三方图标。

图标库里没有的应用，用系统重绘的图标，或按应用图标自动生成。每个应用都能单独选来源（应用自带、系统重绘、四种生成方式、图标库、图标包、
图片、借用其他应用的图层、原图标）和大小（30%–150%）。

## 手机上做图标包

挑一个图标库，点「安装为图标包」，HomeTint 就生成一个图标包应用，供支持图标包的桌面使用。包名、版本号和签名密钥都可以用你自己的，还能加
打赏方式和图标申请邮箱。可以导出 APK，也可以导出 Android 工程，构建 AAB 上架商店。每次安装或分享前都会检查：只含 HomeTint 模板和你的
图标，不申请任何权限。

## 社区

[icons.shiomi.moe](https://icons.shiomi.moe/)，网页和应用里都能用：搜索、排序，点赞、收藏，关注作者并打赏；推荐或不推荐，写评价；为想要的图标许愿，向作者反馈图标的问题；用
GitHub 账号登录上传图标库，或者连上自己的公开仓库，之后每个附图标库 zip 的 Release 都会自动变成新版本。设置里可以关闭社区。

## 应用本身

Material 3 Expressive 界面，跟随壁纸取色；平板和展开的折叠屏双栏显示；16 种语言。设置和自定义图标可备份成一个 zip；可导出日志。

## 安装

需要支持 libxposed API 102 及以上的 LSPosed 或 Vector。

1. 启用 HomeTint，作用域勾选正在用的桌面：系统桌面（`com.android.launcher`）、Pixel Launcher
   （`com.google.android.apps.nexuslauncher`）、Launcher3（`com.android.launcher3`）、One UI 桌面
   （`com.sec.android.app.launcher`）或 OriginOS 桌面（`com.bbk.launcher2`）；HyperOS 上改为勾选「系统框架」。
2. ColorOS / OxygenOS 上，系统图标风格保持 ART+。
3. 在 HomeTint 首页点「重启桌面」，或重启手机（HyperOS 上需重启手机）。

卸载前，如果开着「在系统界面使用彩色图标」，先关掉它；卸载后重启桌面或手机。

源代码、更新日志、免 root 版和问题反馈：https://github.com/ShiomiMio/HomeTint
