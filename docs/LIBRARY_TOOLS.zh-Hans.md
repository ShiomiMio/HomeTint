# 图标库工具 hometint-libtools

[English](LIBRARY_TOOLS.md) · **简体中文** · [繁體中文](LIBRARY_TOOLS.zh-Hant.md) · [日本語](LIBRARY_TOOLS.ja.md)

`hometint-libtools` 是在电脑上新建、检查、优化打包和解包图标库的命令行工具，与 HomeTint 应用、社区服务器使用同一套读取代码。
图标库也可以按 [图标库制作指南](CREATING_LIBRARIES.zh-Hans.md) 手工压缩成 zip。

## 目录

- [安装](#安装)
- [五分钟上手](#五分钟上手)
- [init：新建图标库](#init新建图标库)
- [check：检查](#check检查)
- [pack：优化并打包](#pack优化并打包)
- [别名：可以用，也可以不用](#别名可以用也可以不用)
- [unpack：解包](#unpack解包)
- [system-apps：其他手机上的系统应用](#system-apps其他手机上的系统应用)
- [from-theme：从主题开始](#from-theme从主题开始)
- [upgrade：把旧图标库升级到最新](#upgrade把旧图标库升级到最新)
- [preview：在浏览器中查看所有图标](#preview在浏览器中查看所有图标)
- [在 CI 中使用](#在-ci-中使用)
- [检查结果一览](#检查结果一览)
- [常见问题](#常见问题)

## 安装

1. 安装 Java 17 或更新的版本（任意 JDK 或 JRE，例如 [Eclipse Temurin](https://adoptium.net/)）。`java -version` 显示已安装的版本。
2. 从 HomeTint 的 [发布页](https://github.com/ShiomiMio/HomeTint/releases/latest) 下载 `hometint-libtools.jar`。
3. 运行以下命令，会列出所有命令：

   ```
   java -jar hometint-libtools.jar
   ```

下文把 `java -jar hometint-libtools.jar` 写作 `hometint-libtools`。设置这个命令的方法：

Windows（PowerShell）：在 `notepad $PROFILE` 打开的文件中加入下面一行，重新打开终端后生效。

```powershell
function hometint-libtools { java -jar "D:\tools\hometint-libtools.jar" @args }
```

macOS / Linux：在 `~/.zshrc` 或 `~/.bashrc` 中加入：

```sh
alias hometint-libtools='java -jar ~/tools/hometint-libtools.jar'
```

提示语言默认跟随系统，可以用 `--lang zh` 或 `--lang en` 指定（`zh-hans`、`zh-cn`、`zh-hant`、`zh-tw` 均视为 `zh`）。`hometint-libtools --version` 显示工具版本。

从源码构建：在 HomeTint 源码目录运行 `./gradlew :libtools:libtoolsJar`，生成 `libtools/build/libs/hometint-libtools.jar`。

## 五分钟上手

```
hometint-libtools init 海盐图标 --author 某某
```

把图标放进 `海盐图标` 文件夹，每个应用一个以包名命名的文件夹（见 [制作指南第四步](CREATING_LIBRARIES.zh-Hans.md#第四步放到对应的文件夹)）。然后：

```
hometint-libtools check 海盐图标
hometint-libtools pack 海盐图标
```

在 HomeTint 中导入生成的 `海盐图标.zip`。

| 命令 | 作用 |
|---|---|
| `init <文件夹>` | 新建图标库：生成信息文件和 `icons/` 文件夹 |
| `check <文件夹或 zip>` | 按 HomeTint 的读取方式检查 |
| `pack <文件夹或 zip>` | 优化并打包成尽可能小的压缩包 |
| `unpack <zip>` | 把图标库压缩包解成可编辑的文件夹 |
| `upgrade <文件夹或 zip>` | 把为旧版 HomeTint 制作的图标库升级到最新 |
| `preview <文件夹或 zip>` | 生成 HTML 页面，按手机上的效果显示每个图标 |
| `system-apps [<文件夹或 zip>]` | 列出各类系统应用及其在各品牌上的包名 |
| `from-theme <主题>` | 把主题（华为/荣耀、HyperOS、OriginOS、ColorOS）转换成图标库 |
| `help <命令>` | 查看某个命令的全部选项 |

`check` 和 `pack` 可以处理文件夹或 zip，包括别人发布的图标库和 HomeTint 导出的图标库。

## init：新建图标库

```
hometint-libtools init 海盐图标 --author 某某
```

生成：

```
海盐图标/
├── hometint-library.json
└── icons/
```

```json
{
  "format": 2,
  "name": "海盐图标",
  "id": "hometint-64cd95bf202a4025",
  "author": "某某",
  "description": "",
  "version": "1.0",
  "license": ""
}
```

`id` 随机生成，不会重复；以后的每个版本都应保持不变。请填写 `description`（简介）和 `license`（许可协议）。
每个字段的含义见 [制作指南第五步](CREATING_LIBRARIES.zh-Hans.md#第五步编写信息文件)。

| 选项 | 说明 |
|---|---|
| `--name 名称` | 图标库名称，默认为文件夹名 |
| `--author 作者` | 作者 |
| `--id ID` | 使用自己的 id，例如 `io.github.你的用户名.haiyan` |
| `--force` | 覆盖已有的信息文件 |

## check：检查

```
hometint-libtools check 海盐图标
```

```
图标库：海盐图标
  海盐图标 · 格式 2 · 版本 1.0 · id io.github.mouren.haiyan
  覆盖 4 个应用：3 个有莫奈图标，3 个有彩色图标
  另有 2 个可手动选用的莫奈图标
  8 张图片，60.0 KB

警告（1）
  com.example.notes/monochrome.png: 没有 HomeTint 认可的透明区域（alpha 低于 250）：会被当作普通图片，由 HomeTint 生成图形。莫奈图标应为白色图形加透明背景  [mono_opaque]

提示（4）
  README.md: 不是图片（保留也没关系）  [side_file]
  com.android.chrome/icon.png: 900 px：HomeTint 保存为 512 px（`pack` 会提前缩小，压缩包更小）  [color_size]
  com.tencent.mm.lite/monochrome.png: 600 px：HomeTint 保存为 432 px（`pack` 会提前缩小，压缩包更小）  [mono_size]
  com.tencent.mm/monochrome.png: 600 px：HomeTint 保存为 432 px（`pack` 会提前缩小，压缩包更小）  [mono_size]

结果：0 个错误，1 个警告，4 条提示。
HomeTint 可以导入。警告说明了哪些内容不会被读取，或会被以不同方式读取。
提示：`hometint-libtools pack` 可以把 1 个与其他应用图标相同的应用写成别名，把 3 张过大的图片缩小到 HomeTint 保存的尺寸，无损压缩每一张 PNG。
```

结果分为三级：

| 级别 | 含义 |
|---|---|
| 错误 | HomeTint 会拒绝整个压缩包或其中一部分 |
| 警告 | 可以导入，但有内容不会被读取，或者读取结果与你的本意不同 |
| 提示 | 不是错误；很多提示 `pack` 会自动处理 |

每条结果末尾方括号中是它的代码，见 [检查结果一览](#检查结果一览)。同一类结果超过 5 条时只显示前 3 条，加 `--all` 可以全部列出。

| 选项 | 说明 |
|---|---|
| `--strict` | 有警告时也按失败处理（退出码 1），适合 CI |
| `--fast` | 不解码图片，速度更快，但跳过透明度和 PNG 损坏的检查 |
| `--json` | 以 JSON 输出报告，方便脚本处理（见 [在 CI 中使用](#在-ci-中使用)） |
| `--list` | 列出图标库覆盖的全部应用（M = 莫奈图标，C = 彩色图标，A = 通过别名） |
| `--all` | 列出每一条结果 |
| `--quiet` | 只显示错误和警告 |

退出码：`0` 没有错误；`1` 有错误（加 `--strict` 时警告也算）；`2` 命令写错了。

## pack：优化并打包

```
hometint-libtools pack 海盐图标
```

```
正在打包 海盐图标 中的 8 张图片……
已写入 D:\图标\海盐图标.zip，用时 0.3 秒
  大小：60.2 KB → 4.5 KB (−93%)
  6 张图片 · 1 个应用写成了别名 · 2 个莫奈图标只保留了图形 · 3 张图片已缩小
  已核对：按 HomeTint 的方式重新读取，每个应用都得到了对应的图标，没有遗漏或多出。
```

`pack` 一步完成以下工作：

1. **无损压缩**：每张 PNG 都用 HomeTint 自己的编码器重新编码，选用最小的颜色类型。
2. **只保留需要的像素**：莫奈图标可见的像素一律改为白色、保留透明度；HomeTint 绘制莫奈图标时只使用透明度。HomeTint 当作普通图片读取的莫奈图标（没有低于 250 的 alpha，见 `mono_opaque`）保留原来的颜色，因为 HomeTint 要根据颜色生成图形。
3. **缩到 HomeTint 保存的尺寸**：大于 432 px 的莫奈图标缩小到 432 px，大于 512 px 或不是正方形的彩色图标缩小、补成正方形，与 HomeTint 导入时的处理相同。
4. **自动去重**：全部图标都与另一个应用相同、日历、时钟、日历背景、动态图、图层和深色图片也相同的应用，不再保留自己的图片，写成别名（见下一节）。
5. **整理结构**：没有信息文件时自动添加；以包名命名的图片（例如 `com.example.png`）移入包名文件夹。
6. **打包后核对**：按 HomeTint 的方式重新读取新压缩包，逐个应用核对它得到的内容：图标、图层、日历、时钟、日历背景和动态图（包括别名的），以及不对应任何应用的图标。发现任何不一致时删除新压缩包，原本要被替换的文件保持不变，并报错。随后按 `check` 的方式检查新压缩包：仍有错误（例如 `no_icons`）时列出这些错误，退出码为 1。

以一个 14372 个图标的图标库实测：图片共 57.4 MB，打包后的压缩包为 30.0 MB，其中 4152 个应用自动写成了别名，用时约 40 秒。

放在图标旁边的文件（[格式规范 §2.4 到 §2.12](LIBRARY_FORMAT.zh-Hans.md#24-图标包附加内容日历和后备样式)）也会放入压缩包：日期图标、图层、深色图片、时钟图层、日历背景和动态图像同类图标一样缩小、补成正方形，后备样式的图片原样保留，入口文件和 `hometint-icon-pack.json` 重新写入，去掉 HomeTint 不会读取的条目（后者的路径跟随它所指的图标）。别名会使用对应应用的日历、时钟、日历背景和动态图，所以新别名自己的这些副本会省去，它的时钟条目也一样；图标库中没有图标的包名，它们的入口没有用处，也会省去。

其他规则：

- `check` 报告 `zip_size`、`too_many` 或 `picture_bytes` 时，`pack` 继续打包，因为打包能解决这些问题；去重后仍超过 `too_many` 的上限时不写入压缩包，请拆分图标库。其他错误会让它停止。
- README、LICENSE、NOTICE、CHANGELOG 和 COPYING 文件（每个不超过 1 MB）原样放入压缩包，位置不变。
- WebP 图片原样放入压缩包。
- 警告不会被修正，例如没有透明背景的莫奈图标、写错的包名。原图标库有警告时，`pack` 会说明并提示用 `check` 查看。
- 信息文件中的字段全部保留，包括以 `x-` 开头的自用字段；`pack` 只补上缺少的 `format` 和 `name`（或写入 `--name` 给出的名称），并把新增的别名写在已有的别名之后。
- 只有加 `--force` 时才覆盖已有的文件。源文件夹始终不变。
- 写入别名时，信息文件不超过 1 MB（包括其中的其他内容），别名总数不超过 20000 条；其余应用保留自己的图片。

缩小时使用的缩放算法与 HomeTint 不同，像素可能有细微差别。

| 选项 | 说明 |
|---|---|
| `-o, --out 文件` | 输出位置。默认：文件夹 `海盐图标` → `海盐图标.zip`；压缩包 `海盐图标.zip` → `海盐图标-packed.zip` |
| `--name 名称` | 图标库名称，替换信息文件中的名称（没有信息文件时默认用文件夹名） |
| `--lossless` | 保留每一个像素：只做无损压缩和去重，不精简图形，不缩小 |
| `--no-aliases` | 重复的图标保留为副本，不写别名 |
| `--thorough` | 尝试所有 PNG 滤波方式。上文的图标库实测再小约 1%（30.0 MB → 29.6 MB），用时约为默认的 5 倍 |
| `--force` | 输出文件已存在时覆盖 |
| `--all` | 列出所有未打包的文件 |

## 别名：可以用，也可以不用

多个应用共用同一套图标时（例如同一款应用的正式版和测试版），图标库有两种写法，HomeTint 的读取结果相同。

**传统写法：复制图片**

```
com.tencent.mm/monochrome.png
com.tencent.mm/icon.png
com.tencent.mm.lite/monochrome.png    同一张图片的副本
com.tencent.mm.lite/icon.png          同一张图片的副本
```

压缩包里存有多份相同的图片。

**别名写法：在信息文件中写 `aliases`**

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm"
}
```

左边的应用使用右边应用文件夹中的全部图标，图片只存一份。

复制图片即可：`pack` 会找出图标完全相同的应用，写成别名并去掉多余的图片。
`unpack --expand-aliases` 会把别名还原成图片副本。HomeTint 导出图标库时也会去重。

规则（完整说明见 [格式规范 §4.3](LIBRARY_FORMAT.zh-Hans.md#43-aliases)）：

- 只有**全部**图标（莫奈和彩色）都与另一个应用相同时，才会写成别名。莫奈图标相同、彩色图标不同的应用保留自己的图片。
- 别名还会使用对应应用的日历、时钟、日历背景和动态图（自己没有时），图标的图层也跟着图标走。所以只有这些也相同（或两个应用都没有）时，`pack` 才会写成别名。
- 别名不会连锁：右边必须是压缩包中有图片的应用。
- 手写的别名 `pack` 会原样保留，被别名引用的应用始终保留自己的图片。
- 最多 20000 条别名，所有别名合计添加的图标不超过 40000 个。

以上规则 `check` 都会检查。

## unpack：解包

```
hometint-libtools unpack 海盐图标.zip
```

把压缩包解到同名文件夹，信息文件重新排版为每行一个字段，方便编辑。图标库的其他文件原样解出：日期图标、图层、时钟图层、日历背景、动态图、后备样式的图片、入口文件和 `hometint-icon-pack.json`。HomeTint 无法读取的信息文件（超过 1 MB 或不是有效的 JSON）原样解出，方便修改。

| 选项 | 说明 |
|---|---|
| `-o, --out 文件夹` | 解压位置，默认为与压缩包同名的文件夹 |
| `--expand-aliases` | 把每条别名写成副本（每个应用一个文件夹）：它的图标连同图层，以及它使用的日历、时钟（连同 `hometint-icon-pack.json` 中的条目）、日历背景和动态图。从信息文件中去掉 `aliases`。`hometint-icon-pack.json` 最多列出 64 个时钟：超出后别名的时钟不会写出，`unpack` 会说明有几个 |
| `--force` | 允许写入非空的文件夹 |

`unpack` 拒绝含有指向压缩包以外路径的压缩包，所有文件只会写入目标文件夹。压缩包中的名称不能在你的系统上用作文件名（例如 Windows 上的 `a:b.png`），两个名称只有大小写不同（`Icon.png` 和 `icon.png`，在 Windows 和 macOS 上是同一个文件），或者单个文件解压后会超过 64 MB、全部文件合计超过 512 MB 时，它会停下并说明原因。`check` 指出名称拼错的图片（例如 `.iconbak.png`）会解出，以便改名；系统文件（`.DS_Store`、`__MACOSX`）不会解出。

## system-apps：其他手机上的系统应用

```
hometint-libtools system-apps SeaSalt
```

在手机上，应用按自己的包名取用图标；而联系人、相册、时钟等系统应用，每个品牌都有自己的包名
（`com.google.android.contacts`、`com.samsung.android.app.contacts`、`com.huawei.contacts`……）。
对图标库里有图标的每一类系统应用，`system-apps` 会列出这一类中还没有图标的包名。它认识华为、荣耀、ColorOS、
OxygenOS、One UI、OriginOS、MIUI/HyperOS（部分类别）、AOSP 和 Pixel 的包名；不指定图标库时列出全部。

| 选项 | |
|---|---|
| `--copy` | 把每类的文件夹复制给还没有图标的包名（仅限文件夹）。之后 `pack` 会把这些副本写成别名，压缩包几乎不会变大 |
| `--json` | 输出机器可读的格式 |

Android 的联系人包名（`com.android.contacts`）不会列出：在很多手机上它同时也是电话应用。

有自己标志的应用同样不列出，因为它们和其他同类应用不适合共用图标：Chrome、Gmail、Google Keep、Google 相册、YouTube Music、Google Fit、Fitbit，以及各品牌的应用商店、商城、社区和钱包。

## from-theme：从主题开始

```
hometint-libtools from-theme Crown.hwt -o Crown.zip
```

按 HomeTint「导入」的方式把主题转换成图标库。华为/荣耀主题（`.hwt`、`.hnt`）直接读取；HyperOS / MIUI（`.mtz`）、
OriginOS（`.itz`）和 ColorOS / OxygenOS 主题会像应用中一样先改写为华为主题（ColorOS 付费主题的图标已加密，无法读取；ColorOS 内置主题，即
`/my_product/media/theme` 的副本，从其 `uxicons` 文件夹读取）。
One UI 的主题包只能在应用中读取，因为其图标是 Android 资源。图标库包含：每个图标作为彩色图标（含分层和深色版本〔HyperOS、ColorOS 内置主题〕），时钟，日历背景及其
文字颜色，天气图标的各张图片，以及主题中没有图标的应用的样式。图标保留主题中的包名；之后可用
`system-apps --copy` 补上其他手机的包名。以 Activity 类名命名的图标，主题中有其所在包的图标时作为入口保留（例如 `com.android.stk` 的
`com.android.stk.StkLauncherActivity2`），“电话”的图标（`…DialtactsActivity`）作为 Android 联系人（`com.android.contacts`）的入口保留；
其他只以 Activity 命名的图标不会写入，工具会说明有几个。没有应用图标的主题不会生成图标库。主题中的 WebP 图标原样保留；JDK 无法读取 WebP，所以没有图标的应用的样式只能由 PNG 图片生成（手机上的 HomeTint 两者都能使用）。
请只转换你有权分享的主题。

| 选项 | |
|---|---|
| `-o, --out 文件` | 输出的图标库 zip（默认：主题文件名，扩展名 `.zip`；不能是主题文件本身） |
| `--force` | 覆盖已有文件 |

## upgrade：把旧图标库升级到最新

```
hometint-libtools upgrade SeaSalt.zip
```

一步完成以下工作，每个应用的图标都保留：

- 按当前的布局和格式重写图标库；
- 省去没有图标用到的图层；
- 每类系统应用的图标也写给其他手机上同类应用的包名（与 `system-apps --copy` 相同，写成别名）；
- 版本号最后一位加一（`1.2` → `1.3`，`2.0.9` → `2.0.10`）；加一后反而会比原版本旧的（`1.0-beta9`），改为下一个版本（`1.1`）；
- 按 `pack` 的方式打包。

结果是原文件旁边的 `SeaSalt-upgraded.zip`。图标库有 `check` 报告的错误时，工具不写入就停止（打包能解决的 `zip_size`、`too_many` 和 `picture_bytes` 除外）；
如果有应用会失去图标，工具会删除输出。结果按 `pack` 的方式检查。请把结果作为同一个图标库的新版本发布：保留它的 `id`，已安装的手机才会看到更新。

| 选项 | |
|---|---|
| `-o, --out 文件` | 升级后的 zip（默认：旁边的 `<名称>-upgraded.zip`） |
| `--version 版本号` | 新版本号，最多 20 个字符，且比原版本新（默认：最后一位加一） |
| `--keep-version` | 保持版本号不变 |
| `--no-system-apps` | 不添加其他手机的系统应用 |
| `--lossless` | 每个像素都保持原样 |
| `--force` | 覆盖已有文件 |

## preview：在浏览器中查看所有图标

```
hometint-libtools preview SeaSalt
```

在图标库旁生成 `SeaSalt-preview.html`（`preview .` 在文件夹旁生成 `<文件夹名>-preview.html`）。这是一个单独的文件，任何浏览器都能在不联网的情况下打开。页面按应用依次显示浅色和深色主题图标底板上的莫奈图标、彩色图标，深色方块上的彩色图标深色模式图片（图标库格式第 2.12 节，如有），以及应用的时钟、日历和它们的深色版本；别名会标出所指向的应用。底板颜色与 AOSP Launcher3 一致，按示例壁纸颜色计算，可在页面顶部切换。页面还列出图标库信息和 `check` 发现的错误与警告，并可按包名筛选应用。

| 选项 | |
|---|---|
| `-o, --out 文件` | 页面的输出位置（默认：图标库旁的 `<名称>-preview.html`） |
| `--force` | 文件已存在时覆盖 |

`check` 发现错误时退出码为 1；无论如何都会生成页面。

## 在 CI 中使用

`check` 和 `pack` 可以直接处理 Git 仓库的根目录：`.git`、`.github` 等隐藏文件夹不会被读取，README、LICENSE 这类文件只会产生一条提示，`pack` 会把它们保留在压缩包中。

GitHub Actions 示例（`.github/workflows/library.yml`）：

```yaml
name: Icon library
on: [push, pull_request]

jobs:
  library:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 21
      - name: Download hometint-libtools
        run: curl -fsSL -o "$RUNNER_TEMP/hometint-libtools.jar" https://github.com/ShiomiMio/HomeTint/releases/latest/download/hometint-libtools.jar
      - name: Check
        run: java -jar "$RUNNER_TEMP/hometint-libtools.jar" check . --strict
      - name: Pack
        run: java -jar "$RUNNER_TEMP/hometint-libtools.jar" pack . -o "$RUNNER_TEMP/library.zip"
      - uses: actions/upload-artifact@v4
        with:
          name: library
          path: ${{ runner.temp }}/library.zip
```

`check --json` 输出一个 JSON 对象：

| 字段 | 说明 |
|---|---|
| `tool`、`version`、`source` | 工具名称、版本和所检查的路径 |
| `ok` | 是否通过（与退出码一致） |
| `errors`、`warnings`、`notes` | 各级结果的数量 |
| `library` | `name`、`id`、`version`、`author`、`format` |
| `stats` | `apps`（覆盖的应用数）、`monetApps`、`colorApps`、`extraMonetIcons`、`aliases`、`aliasIcons`、`images`、`imageBytes`、`zipBytes`、`cover`、`dedupableApps`（`pack` 可写成别名的应用数）、`oversizedImages`、`calendars`（完整的日历数）、`fallbackPictures`、`entryPoints`（读取到的 Activity 名称数）、`extraColorIcons`、`layeredIcons`、`darkIcons`（有深色版本的彩色图标）、`clocks`、`calendarBackgrounds`、`darkClocks`、`darkCalendars`、`darkCalendarBackgrounds`（各自有深色版本的数量）、`dynamicApps`（含动态图的应用）、`categories`、`launcherKeywords` |
| `findings` | 每条结果：`level`（`error` / `warning` / `note`）、`code`、`path`（可能为 `null`）、`message` |
| `apps` | 覆盖的应用列表（仅在加 `--list` 时） |

`code` 和字段名在各版本间保持不变；`message` 的文字随语言和版本变化。

## 检查结果一览

### 错误

| 代码 | 含义 | 处理方法 |
|---|---|---|
| `escape` | 有文件路径以 `/` 开头或包含 `..`，指向压缩包以外 | 选中文件夹里面的文件重新压缩，或直接用 `pack` 打包文件夹 |
| `duplicate` | 同一个路径在压缩包中出现了两次 | 同上 |
| `zip_size` | 压缩包超过 256 MB | 用 `pack` 打包，通常能缩小很多 |
| `too_many` | 图标超过 20000 个，或其他图片（图层、日期图标、时钟图层等）超过 40000 张，多出的不会被读取 | 先用 `pack` 去重；仍然超过时拆成几个图标库 |
| `no_icons` | 没有任何莫奈图标或彩色图标（图标库自己的和通过别名的都没有）：HomeTint 和社区服务器都会拒绝 | 添加图标 |
| `info_size` | 信息文件超过 1 MB，不会被读取：图标库会失去名称、`id`、别名和翻译 | 通常是别名过多，减少手写的别名 |
| `info_json` | 信息文件不是有效的 JSON | 检查逗号、引号（不能用中文引号）和编码（UTF-8） |
| `alias_count` | 别名合计添加的图标超过 40000 个 | 从信息文件的 `aliases` 中删去一些别名（`unpack --expand-aliases` 可把别名写成图片副本） |
| `picture_bytes` | 图片解压后合计超过 256 MB | 用 `pack` 打包，能大幅缩小图片 |

### 警告

| 代码 | 含义 | 处理方法 |
|---|---|---|
| `ignored` | 文件不会被读取：名称不合规则、以 `.` 开头却不是 [格式规范 §2.1](LIBRARY_FORMAT.zh-Hans.md#21-文件位置) 中的任何一种（例如 `.iconback.png`、`.icon_01.png`）、小部件尺寸变体（`_2x2`），或者是 HomeTint 不支持的图片格式（JPG、SVG 等） | 按说明改名，或转换为 PNG |
| `info_encoding` | 信息文件不是 UTF-8 编码，名称和描述会显示成乱码 | 以 UTF-8 保存（记事本：“另存为”，编码选 UTF-8） |
| `name` | 缺少 `name`，HomeTint 会显示文件名 | 加上名称 |
| `field_type` | 文本字段写成了数字、列表等 | 改为用引号括起来的文本 |
| `too_long` | 文本超过长度上限，会被截断 | 缩短（名称和作者 80 字，简介 500 字，版本 20 字，许可协议 80 字） |
| `version` | `version` 不以数字开头，无法比较新旧 | 改为 `1.0` 这样的写法 |
| `id` | `id` 不合规则，会被忽略 | 3–100 个字母、数字、`.`、`_`、`-`，首尾为字母或数字 |
| `homepage` | `homepage` 不是 `https://` 开头的完整网址 | 改为完整网址 |
| `shape` | `shape` 不是 `keep` 或 `system` | 二选一 |
| `translations` | 翻译的写法不对、语言代码无效，或超过 40 种语言（多出的不会被读取） | 见 [制作指南](CREATING_LIBRARIES.zh-Hans.md#多语言名称和简介) |
| `alias` | 某条别名的包名写法不对，或指向自己 | 改为 `"包名": "包名"` |
| `aliases` | `aliases` 不是对象，或有效的条目超过 20000 条 | 见 [别名](#别名可以用也可以不用) |
| `image_bytes` | 单张图片超过 2 MB | 缩小图片，或用 `pack` 打包 |
| `image_type` | 文件内容不是 PNG 或 WebP（与扩展名无关） | 重新导出为 PNG |
| `image_large` | 图片超过 4096 px | 缩小图片 |
| `image_small` | 图片小于 16 px | 换用更大的图片 |
| `image_broken` | PNG 损坏，无法解码 | 重新导出 |
| `mono_square` | 莫奈图标不是正方形，HomeTint 会把它居中放到边长等于长边的正方形上，图形就不再对应 108 dp 画布 | 导出为正方形 |
| `mono_opaque` | 莫奈图标没有 HomeTint 认可的透明区域（在约 32 × 32 个点的网格上 alpha 低于 250），HomeTint 会把它当作普通图片生成图形 | 导出白色图形、透明背景的 PNG |
| `color_place` | 名称像彩色图标，但没有放在包名文件夹中，会被当作莫奈图标 | 移到 `<包名>/icon.png` |
| `package_name` | 文件夹名不是合法的包名，图标不会匹配任何应用 | 改为应用的包名（区分大小写） |
| `activity_name` | 文件名中的 Activity 类名不完整，图标不会匹配任何应用（彩色的会被当作莫奈图标） | 写完整类名，例如 `com.example.app.MainActivity_monochrome.png` |
| `mono_twice`、`color_twice` | 同一个应用有两个莫奈图标（或彩色图标），只会使用其中一个 | 删掉多余的一个 |
| `cover_twice` | 有两个封面（`cover.png` 和 `cover.webp`），HomeTint 和社区服务器显示第一个 | 删掉其中一个 |
| `alias_chain` | 别名的右边本身也是别名，这一条不起作用 | 右边改为有图片的应用 |
| `alias_target` | 别名的右边在压缩包中没有图片，这一条不起作用 | 同上 |
| `alias_own` | 一个应用既是别名，又有自己的图片 | 保留其中一种 |
| `calendar_days` | 某个日历没有全部 31 个日期图标，因此一个都不会使用 | 补上缺少的日期（`.icon_1.png` 到 `.icon_31.png`） |
| `fallback` | `fallback` 不是对象，或其中的 `scale` 不是 0.01 到 2 之间的数字；按 1 处理 | 改为 `"fallback": {"scale": 0.8}` 这样的写法 |
| `entry_points` | 入口文件不会被读取（没有信息文件，或不是 JSON 对象），或其中部分条目被忽略 | 按 `"包名": ["完整 Activity 类名"]` 的格式编写，放在信息文件旁边 |
| `entry_points_size` | 入口文件超过 4 MB，不会被读取 | 只保留图标库需要的包名 |
| `layer_icon` | 图层（`.<主名>_foreground.png`）旁边没有彩色图标，不会被使用 | 在旁边放上图标 `<主名>.png` |
| `dark_icon` | 深色图片（`.<主名>_dark.png`）旁边没有它对应的图片，不会被使用 | 在旁边放上对应的图标、日期图标、时钟图层或日历背景 |
| `calendar_dark_days` | 某个日历的 31 个日期图标只有一部分有深色版本，因此一个都不会使用 | 补上缺少的日期（`.icon_1_dark.png` 到 `.icon_31_dark.png`） |
| `pack_data` | `hometint-icon-pack.json` 不会被读取（没有信息文件，或不是 JSON 对象） | 按[格式规范 §2.10](LIBRARY_FORMAT.zh-Hans.md#210-hometint-icon-packjson) 的写法编写 |
| `pack_data_size` | `hometint-icon-pack.json` 超过 4 MB，不会被读取 | 精简内容 |
| `pack_data_paths` | `hometint-icon-pack.json` 中有路径没有对应的图标，会被忽略 | 改正路径，或补上图标 |
| `calendar_text` | `hometint-icon-pack.json` 中的 `calendarText` 含有 `weekday`、`date`、`shadow` 以外的键，或颜色不是 `#RRGGBB` 或 `#AARRGGBB`，会被忽略 | 按[格式规范 §2.10](LIBRARY_FORMAT.zh-Hans.md#210-hometint-icon-packjson) 的写法编写 |
| `clock_data` | 时钟图层（`.clock_<n>.png`）在 `clocks` 中没有条目，不会被使用 | 在 `clocks` 中加上这个时钟 |
| `clock_layers` | `clocks` 列出的图层缺少图片，或没有会转动的指针：这一组（或整个时钟）不会被使用 | 补上缺少的 `.clock_<n>.png`，或改正图层类型 |
| `clock_count` | 时钟超过 64 个（`clocks` 中的，或算上别名使用的）：多出的不会被使用 | 只保留最重要的时钟 |
| `calendar_count` | 算上别名使用的，某一种日历或日历背景超过 256 个：多出的不会被使用 | 同上 |
| `dynamic_count` | 超过 64 个应用有动态图，或某个应用的动态图超过 64 张：多出的不会被使用 | 保留应用实际会用到的图片 |
| `category_count` | 分类超过 500 个，或分类中的图标超过 60000 个：多出的不会被读取 | 合并分类 |
| `special_count` | 桌面关键字超过 200 个：多出的不会被读取 | 只保留最重要的关键字 |
| `icon_count` | 算上别名添加的，图标超过 20000 个：HomeTint 只保留 20000 个，别名的排在最后 | 减少别名，或拆分图标库 |

### 提示

| 代码 | 含义 |
|---|---|
| `top_folder` | 所有文件都在同一个文件夹中，HomeTint 会把它当作根目录 |
| `side_file` | 不是图片的文件（README 等），不会被读取；`pack` 会保留 README、LICENSE、NOTICE、CHANGELOG 和 COPYING 文件 |
| `hidden` | 隐藏文件和系统文件（`.DS_Store`、`__MACOSX` 等，以及以 `.` 开头且不是图片的文件）不会被读取 |
| `no_info` | 没有信息文件，按系统重绘的结构读取（只有莫奈图标，名称取文件名）。`init` 或 `pack` 可以添加 |
| `format` | `format` 比本工具认识的版本新，按本工具认识的规则检查 |
| `version` | 没有 `version`，建议加上，便于比较新旧 |
| `id` | 没有 `id`，建议加上，新版本才能更新原有的图标库 |
| `license` | 没有 `license`，社区服务器不接受没有许可协议的图标库 |
| `cleaned` | 文本中的控制字符、不可见字符或多余空白会被移除 |
| `unknown_field` | 不认识的字段，会被忽略。自用字段建议以 `x-` 开头 |
| `png16` | 每通道 16 位的 PNG，读取时按 8 位处理（`pack` 会转换） |
| `mono_size`、`color_size` | 图片大于 HomeTint 保存的尺寸（`pack` 会提前缩小） |
| `color_square` | 彩色图标不是正方形，HomeTint 会居中放到透明的正方形上（`pack` 会提前处理） |
| `clock_dark`、`calendar_dark` | 应用的图标有深色版本，时钟或日历没有，在深色模式下仍是浅色 |
| `calendar_text_dark` | 日历背景有深色版本，但 `calendarText` 中没有 `dark` 颜色：上面的日期使用浅色模式的颜色 |
| `calendar_icon` | 图标库中没有某种图标的应用带有这种日历（彩色或莫奈）：只有该应用的这种图标来自这个图标库时，才会使用它的日期图标 |
| `fallback_files` | 写了 `fallback`，但没有后备样式的图片（`.iconback_<n>.png`、`.iconmask.png`、`.iconupon.png`），因此不起作用 |
| `clock_icon` | 时钟所属的应用在图标库中没有图标（自己的和通过别名的都没有）：不会转动指针的启动器不会为它显示图标 |
| `clock_data` | `clocks` 中的应用没有时钟图层，这一条目会被忽略 |
| `entry_points_unused` | 入口文件中有些包名在图标库中没有图标，它们的入口不会被使用（`pack` 会省去） |

## 常见问题

**提示找不到 `java` 命令？**
Java 没有安装，或安装后没有重新打开终端。重新打开终端后运行 `java -version` 确认。

**`check` 提示压缩包中的文件名不是 UTF-8？**
Windows 自带的“发送到 › 压缩(zipped)文件夹”可能用系统代码页写文件名，HomeTint 无法读取。请用 7-Zip 压缩文件夹，或让 `pack` 生成压缩包。

**`check` 提示压缩包超过 60000 个条目？**
HomeTint 和社区服务器会直接拒绝这样的压缩包，不读取内容（文件夹也计入）。请解包后用 `pack` 打包文件夹。

**Windows 终端中的中文显示为乱码？**
使用 Windows Terminal，或先运行 `chcp 65001`；也可以加 `--lang en` 改用英文提示。

**打包需要多久？**
主要时间花在 PNG 压缩上，最多同时使用 8 个 CPU 核心。几百个图标通常几秒钟；上万个图标约需一分钟。

**打包后的图标库可以再打包吗？**
可以，结果相同或更小。

**检查结果和手机上看到的不一样？**
请附上 `check --json` 的输出，到 [HomeTint 的 Issues](https://github.com/ShiomiMio/HomeTint/issues) 反馈。

## 相关文档

- [图标库制作指南](CREATING_LIBRARIES.zh-Hans.md)：从零开始制作图标库
- [图标库格式规范](LIBRARY_FORMAT.zh-Hans.md)：每条规则的完整说明
- [社区说明](COMMUNITY.zh-Hans.md)：上传和分享图标库
