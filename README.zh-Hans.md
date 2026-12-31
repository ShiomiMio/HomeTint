<p align="center">
  <img src="docs/readme/sticker.png" width="560" alt="HomeTint">
</p>

<p align="center">
  <a href="README.md">English</a> · <b>简体中文</b> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://shiomi.moe/hometint/">官网</a> · <a href="https://icons.shiomi.moe/">社区图标库</a> · <a href="https://github.com/ShiomiMio/HomeTint/releases">下载</a>
</p>

HomeTint 是类原生 Android（Pixel 及其他基于 AOSP 的系统）的图标主题商店。图标库可以从在线社区获取，也可以自己制作，同时包含莫奈图标和彩色图标；HomeTint 在手机上把图标库做成图标包。在支持图标包的桌面上，每个应用都会得到跟随壁纸配色的图标，无需 root（ColorOS / OxygenOS 桌面也支持图标包，但每个应用在各处只显示同一个图标）。有 root 时，LSPosed 版还可用于 Pixel Launcher 和 AOSP Launcher3；在 ColorOS / OxygenOS 上，主屏幕使用莫奈图标，其他位置保持彩色图标。

<p align="center">
  <img src="docs/readme/zh-Hans/home.png" width="24%" alt="使用 HomeTint 图标的主屏幕">
  <img src="docs/readme/zh-Hans/libraries.png" width="24%" alt="图标库和图标库菜单">
  <img src="docs/readme/zh-Hans/pack.png" width="24%" alt="HomeTint 生成的图标包页面">
  <img src="docs/readme/zh-Hans/icons.png" width="24%" alt="图标包中的图标">
</p>
<p align="center"><sub>Android 17 上的 Pixel Launcher · 图标库 · HomeTint 生成的图标包 · 图标包中的图标</sub></p>

## 类原生系统的图标主题商店

- **浏览并应用**：从社区下载图标库，作为图标包用于 Lawnchair、Nova、Kvaesitso 等支持图标包的桌面。有 root 时，LSPosed 版直接在 Pixel Launcher 和 AOSP Launcher3 中应用。
- **在系统桌面用任意图标包**（LSPosed 版）：图标效果 › 桌面图标包 在 Pixel Launcher 和 AOSP Launcher3 中应用已安装的图标包，格式里的内容全部生效：显示当天日期的日历、指针会走的时钟、按用途指定的图标（默认浏览器、电话等），以及包里没有图标的应用使用的底板、遮罩和缩放。One UI 桌面同样可以使用这里选择的图标包。ColorOS / OxygenOS 和 OriginOS 的桌面自己应用图标包，HomeTint 补上它们不读的日历、走针时钟和按用途指定的图标。
- **保持更新**：图标库的新版本会直接更新已安装的版本；图标或应用变化后，图标包会自动重建。
- **覆盖每个应用**：没有主题图标的应用也会得到图标，来源为图标库、系统重绘的图标或由应用图标自动生成。

## 图标库：莫奈图标和彩色图标

图标库是一个 zip，可以同时包含两种图标，按包名匹配应用：

- **莫奈图标**：白色图形，按壁纸配色着色（主题图标样式）。
- **彩色图标**：全彩图标，按原设计显示或裁成系统形状。

图标库可以从社区获取，从已安装的主题图标包（Lawnicons、Arcticons 等）迁移，导入任意图标库 zip 或华为/荣耀主题（.hwt 或 .hnt，可用其中的图标生成莫奈图标），或由图标包转换（限个人使用；已安装的图标包或其 APK 文件均可）。HomeTint 不附带任何第三方图标。图标库也可以保存为华为/荣耀主题，存到任意位置或安装到主题应用读取的文件夹。在该文件夹中，HomeTint 会标出落后于对应图标库的主题并可更新，也可以把其他主题的图标替换为图标库的图标，主题的其余内容不变。图标包的 APK 文件可转换为主题，主题也可转换为图标包 APK，均无需安装。由图标库生成的图标包和主题都带有该图标库，转换回来得到同一个图标库（设置 › 制作 › 转换内容 选择仅保留生效内容时除外）。主题页面在 EMUI、HarmonyOS 和 MagicOS 上默认显示，其他系统可在设置中开启（尚未在华为或荣耀手机上测试）。

其他系统的主题也能以同样方式读取，任何手机都可以：HyperOS / MIUI（.mtz）、OriginOS（.itz）、ColorOS / OxygenOS（免费主题；付费主题的图标已加密）以及 One UI 的主题包和图标包。每个主题都可以导入为图标库，或转换为图标包 APK 或华为/荣耀主题。「本机主题」列出你选择的文件夹（优先打开系统自己的下载文件夹）、One UI 中的主题，以及（LSPosed 版，需 root）正在使用的主题和系统内置主题。这些系统的主题应用只接受自家商店的或签名的文件，HomeTint 不为它们制作主题；HyperOS 的桌面不读取图标包，LSPosed 版改为把图标写入正在使用的主题（见下文）。

自己制作时，可以逐个应用从其当前显示的图标中挑选，或按[图标库制作指南](docs/CREATING_LIBRARIES.zh-Hans.md)手工制作。[`hometint-libtools`](docs/LIBRARY_TOOLS.zh-Hans.md) 可以检查图标库，并打包成尽可能小的 zip。

## 在手机上制作图标包

- **制作图标包**：HomeTint 在手机上把你的图标生成为一个图标包应用并安装。
- **独立页面**：每个图标包都有自己的 Material 3 Expressive 页面，展示图标、覆盖了本机多少应用、作者与许可信息，以及使用方法。
- **分享或出售**：自定包名、版本号和签名密钥，附上打赏方式和邮件图标请求，也可以导出为 Android 项目，构建上架应用商店用的 App Bundle。安装或分享前，HomeTint 会检查图标包只含 HomeTint 的模板和你的图标，且不申请任何权限。详见[发布图标包](docs/PUBLISHING_PACKS.zh-Hans.md)。

## 在线社区

在 [icons.shiomi.moe](https://icons.shiomi.moe/) 和应用内：

- **发现**：搜索，按点赞最多、下载最多、好评优先或本周热门排序。
- **关注**：点赞、收藏图标库，关注作者，查看作者主页，直接打赏作者。
- **分享**：用 GitHub 账号登录后上传图标库及其新版本。
- **从 GitHub 发布**：连接自己名下的公开仓库，之后每个附有图标库 `.zip` 的新发行版都会成为一个新版本（[说明](docs/COMMUNITY.zh-Hans.md#655-从-github-仓库发布)）。
- **评价**：推荐或不推荐图标库并写评论；总体评价采用 Steam 的用语（特别好评、褒贬不一等），作者可以回复每条评论。
- **许愿和反馈**：图标库还没有某个应用的图标时，可以许愿；图标有问题时，可以向作者反馈。愿望实现或问题修复后，应用内会显示；作者看不到是谁写的。

<p align="center">
  <img src="docs/readme/zh-Hans/community.png" width="24%" alt="社区图标库列表">
  <img src="docs/readme/zh-Hans/library.png" width="24%" alt="社区图标库的详情和莫奈图标">
</p>
<p align="center"><sub>社区图标库 · 图标库详情和莫奈图标</sub></p>

任何人都可以自建社区服务器（见[自建社区服务器](docs/SELF_HOSTING.zh-Hans.md)），应用可以同时使用多个服务器。社区功能可以在设置中关闭。另见[隐私政策](docs/PRIVACY.zh-Hans.md)和[使用政策](docs/RULES.zh-Hans.md)。

## 其他功能

- **逐应用设置**：选择来源（应用自带、系统重绘、四种生成方式、图标库、图标包中的图标、图片、借用其他应用的图层、原图标）和大小（30%–150%）。
- **图标方案**：把正在使用的图标库、单独更换的图标和图标效果保存为方案，随时切换。
- **统一彩色图标**：为所有彩色图标设定同一种形状（跟随系统、圆角矩形、圆形、方形、曲奇、拱形）和大小，在桌面上和制作的图标包中都有效。
- **ColorOS 和 OxygenOS**（LSPosed 版）：莫奈图标只用于主屏幕、主屏幕文件夹和底栏，应用抽屉、搜索和最近任务保留 ART+ 图标，或显示图标库的彩色图标。打开、关闭应用的动画也使用主题图标。可选：设置、分享菜单等系统界面也使用彩色图标。图标库里带有的彩色时钟和日历会随时间变化，莫奈日历也是。
- **One UI 桌面和 OriginOS 桌面**（LSPosed 版）：显示图标库的彩色图标，或莫奈图标（可在「图标效果」中选择仅主屏幕或所有位置）；时钟和日历会随时间变化；可选：在长按应用的菜单中加入「更换图标」。已在模拟器中用厂商的桌面测试，尚未在三星和 vivo 手机上测试。
- **HyperOS**（LSPosed 版，需 root；实验性）：「在系统界面使用彩色图标」会把 HomeTint 的图标写入正在使用的主题，桌面、设置和其他应用都会显示；主题的其余内容不变，关闭后恢复原来的图标。模块作用域中的「系统框架」用于阻止 HyperOS 把图标改回默认。深色模式的图标也一并写入。开启后，「桌面图标包」以同样方式应用已安装的图标包。图标包和图标库中的时钟、日历会随时间走动；其他应用沿用主题自带的动态图标。尚未在小米手机上测试。
- **Pixel Launcher 和 AOSP Launcher3（Android 13–17）**（LSPosed 版）：莫奈图标在哪里显示由系统的主题图标开关决定。图标库里带有的时钟和日历（彩色和莫奈）会随时间变化。更改即时生效，无需重启桌面；桌面连续崩溃时，模块会自动停用。
- **迁移**（LSPosed 版，需 root）：Lawnchair（及 Neo Launcher）和 Kvaesitso 中逐个应用设置的图标可以迁移到 HomeTint。
- **应用本身**：Material 3 Expressive，跟随壁纸配色；平板和展开的折叠屏上分为两栏；支持键盘、鼠标、拖放和 TalkBack。所有设置和自定义图标备份为一个 zip，可以手动备份，也可以在每次更改后自动备份。
- **语言**：English（US / UK）、简体中文、繁體中文（台灣 / 香港）、日本語、한국어、Deutsch、Español、Français、Português (Brasil)、Русский、Türkçe、العربية、Tiếng Việt、Bahasa Indonesia；图标包页面使用相同的语言。

## 下载

[GitHub Releases](https://github.com/ShiomiMio/HomeTint/releases)。两个版本可以同时安装。

| | 免 root 版 | LSPosed 版 |
|---|---|---|
| 文件 | `HomeTint-v*-noroot.apk` | `HomeTint-v*.apk` |
| 要求 | Android 12 或更新 | root，以及 LSPosed 或 Vector（API 102 或更新） |
| 图标显示在 | 支持图标包的桌面 | 系统桌面，以及支持图标包的桌面 |

「设置 › 备份与恢复 › 迁移设置到…」可以把设置和图标库迁移到另一个版本。图标包仍由制作它的版本管理。

LSPosed 版也在 LSPosed 模块仓库中（`moe.shiomi.hometint`）。安装步骤：

1. 安装 LSPosed 或 Vector（API 102 或更新）。
2. 安装 `HomeTint-v*.apk`。
3. LSPosed → 模块 → 启用 HomeTint，作用域勾选正在使用的系统桌面（ColorOS 的「系统桌面」、Pixel Launcher、Launcher3、One UI 桌面或 OriginOS 桌面）；HyperOS 上改为勾选「系统框架」。
4. 在 HomeTint 首页点「重启桌面」，或重启手机（HyperOS 上需重启手机）。在 ColorOS / OxygenOS 上，系统图标风格保持 ART+。

卸载：如果开启过「在系统界面使用彩色图标」，先关闭它，再卸载应用，然后重启桌面或重启手机。

## 开发者

| 文档 | 内容 |
|---|---|
| [图标库制作指南](docs/CREATING_LIBRARIES.zh-Hans.md) | 一步步手工制作图标库 |
| [图标库工具](docs/LIBRARY_TOOLS.zh-Hans.md) | `hometint-libtools`：检查图标库，打包成尽可能小的 zip（自动写别名），解包，新建图标库；附 CI 示例 |
| [图标库格式规范](docs/LIBRARY_FORMAT.zh-Hans.md) | 格式的每一条规则 |
| [发布图标包](docs/PUBLISHING_PACKS.zh-Hans.md) | 包名、签名密钥、许可协议、上架构建 |
| [社区说明](docs/COMMUNITY.zh-Hans.md)、[自建社区服务器](docs/SELF_HOSTING.zh-Hans.md) | 社区服务器的 API，以及如何自建 |

### 构建

需要 JDK 17+ 与 Android SDK（compileSdk 37.2，SDK 里的 `platforms/android-37.2`）。

```bash
./gradlew distApk
```

产物在 `dist/`：`HomeTint-v<版本>.apk`（LSPosed 版）和 `HomeTint-v<版本>-noroot.apk`（免 root 版），由同一份代码分别以 Gradle flavor `lsposed` 和 `noroot` 构建。
`./gradlew verify` 运行所有模块的单元测试和 Android Lint，与 CI 相同。编译器和 Lint 的警告都会使构建失败（本地试验时可加 `-Phometint.allowWarnings` 放行）。`./gradlew :libtools:libtoolsJar` 构建图标库工具，`./gradlew :server:serverJar` 构建社区服务器；没有 Android SDK 时，两者都加 `-Phometint.serverOnly=true`。

界面文字：每种语言一个文件，在 `tools/i18n/<语言>.json`（`en.json` 是原文，`NOTES.md` 写给译者，共用术语在 `tools/i18n/GLOSSARY.md`）。改完运行 `python tools/strings_gen.py`：它会检查缺失的条目、占位符和复数形式，再生成 `strings.xml`（包括图标包模板和社区服务器的页面文字）。`python tools/glossary_check.py` 检查共用术语。CI 也会运行这两个脚本。生成的文件不要直接改。

发布签名：在项目根目录放 `keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`），或设置环境变量 `HOMETINT_STORE_FILE`、`HOMETINT_STORE_PASSWORD`、`HOMETINT_KEY_ALIAS`、`HOMETINT_KEY_PASSWORD`。都没有时，生成的 APK 未签名（`HomeTint-v<版本>-unsigned.apk`），无法安装；想试用构建结果，请运行 `./gradlew :app:assembleNorootDebug` 或 `:app:assembleLsposedDebug`，它们使用你的调试密钥签名。

### 工作原理

- `hook/`：桌面进程内的钩子。ColorOS 桌面（`Hooks`）：为桌面缓存的图标附加单色图层和 ART+ 形状的底板，并且只在主屏幕、文件夹和底栏使用桌面自带的主题图标绘制。Launcher3 系桌面（`Launcher3Hooks`）：在桌面向图标提供者取图标时，给出 HomeTint 的单色图层或彩色图标，并把配置写进图标缓存的状态，配置一变图标就重建。
- `core/`：桌面和设置应用共用的来源解析与渲染，预览与实际效果一致。
- `app/`：设置应用。配置保存在应用内，通过 LSPosed 的远程偏好和远程文件发布给桌面。
- `format/`：图标库格式，由应用、社区服务器（`server/`）和图标库工具（`libtools/`）共用。
- `apk/`：在手机上生成图标包 APK（二进制 XML、`resources.arsc`、zip 对齐、APK 签名），用纯 Kotlin 编写，不依赖 Android，因此可以对照 `aapt2` 和 `apksigner` 测试。
- `iconpack/`：图标包自身的应用（Apache-2.0），由 `apk/` 填入内容；`iconpack/project/` 是 HomeTint 导出的 Android 项目，用于在 Android Studio 中构建图标包。
- `server/`：社区服务器；`libtools/`：图标库工具；`third_party/`：内置的 material-color-utilities。
- `tools/`：`strings_gen.py`（界面文字）、`hook_precheck.py`（对照桌面 APK 检查钩子目标）、`ui_regress.sh` 和 `ui_langs.sh`（在模拟器上截取每个页面）。

## 致谢

HomeTint 的开发参考或使用了以下项目的成果和文档：

- [LSPosed](https://github.com/LSPosed/LSPosed) 和 [libxposed](https://github.com/libxposed)：LSPosed 版运行所依赖的框架。
- [material-color-utilities](https://github.com/material-foundation/material-color-utilities)：莫奈图标的取色。
- [ADW Launcher](https://github.com/AnderWeb/android_packages_apps_Launcher)、[Nova Launcher](https://novalauncher.com)、[Lawnchair](https://github.com/LawnchairLauncher/lawnchair)、[Kvaesitso](https://github.com/MM2-0/Kvaesitso) 和 [CandyBar](https://github.com/zixpo/candybar)：HomeTint 读写图标包时遵循的约定。
- [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) 和 [Arcticons](https://github.com/Arcticons-Team/Arcticons)：开源图标集，HomeTint 用它们制作图标库时会注明其许可协议。
- [HyperIconPack](https://github.com/yungui314/HyperIconPack)：HyperOS 如何校验并重新载入主题图标，HomeTint 的 HyperOS 支持按此实现。
- [Magic Themer](https://github.com/tzii/magic-themer)：关于荣耀 MagicOS 主题的研究（桌面如何按名称查找图标，以及主题应用接受的描述文件、标题和压缩包结构）。
- [Huawei-To-Honor-Theme-Converter](https://github.com/buergerr/Huawei-To-Honor-Theme-Converter) 和 [Huawei_theme_package_utils](https://github.com/yanhuajun/Huawei_theme_package_utils_v9.x)：华为和荣耀主题中系统应用图标的文件名。

## 支持开发

支付宝：

<img src="docs/readme/donate-alipay.png" width="200" alt="支付宝收款码">

以太坊等 EVM 链：`0x065DD4B7409FCFC466373ed2E3b693a6262d0D0E`

## 许可

© 2026 汐見未央（ShiomiMio）。[GPL-3.0-or-later](LICENSE)。第三方组件见 [NOTICE](NOTICE)。

图标包模板（`iconpack/`，即每个生成的图标包里的页面和代码）单独使用 [Apache-2.0](iconpack/LICENSE)，见 [iconpack/NOTICE](iconpack/NOTICE)。用 HomeTint 生成的图标包可以按作者自己定的条款分享、发布和出售（见[发布图标包](docs/PUBLISHING_PACKS.zh-Hans.md)），只需保留图标包里自带的许可声明（图标包页面 › 关于 › 开源许可）。图标包里的图标和文字来自作者本人；收录了来自其他图标库的图标时，以那些图标库的许可为准。

“关于”页中的作者头像（`app/src/main/res/drawable-nodpi/author_avatar.webp`）由 [あうち](https://www.pixiv.net/users/68895837) 绘制，© あうち，经画师授权使用。它不适用 GPL 或本仓库的任何其他许可，未经画师许可不得另作他用。
