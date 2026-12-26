# 发布

[English](RELEASING.md) · **简体中文** · [繁體中文](RELEASING.zh-Hant.md) · [日本語](RELEASING.ja.md)

## 版本号和更新日志

1. `gradle.properties`：设置 `hometint.versionName`，并提高 `hometint.versionCode`；版本代码只增不减。
2. `CHANGELOG.md` 和 `CHANGELOG.zh-Hans.md`（完整更新记录）：为该版本标注日期。应用更新页、GitHub 发布和 F-Droid 显示的简短说明写在 `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`（en-US、zh-CN、zh-TW、ja-JP；最多 500 个字符，用几行轻松的话说新内容）。`python -I tools/release_notes.py app <目录>` 生成 https://shiomi.moe/hometint/changelog/ 所用的应用 `<语言>.md` 文件，`python -I tools/release_notes.py release <版本>` 生成发布正文。
3. 设置应用：在 HomeTint_API37 模拟器上运行 `tools/ui_regress.sh check`，它会列出与上次 `baseline`（在上一个版本发布时生成）显示不同的页面；逐一查看 build/ui-regress/check 中所列页面的 PNG。
4. 用新版本重启桌面之前（以及桌面更新之后），对照桌面检查钩子：提取桌面的 APK（`adb shell pm path com.android.launcher`，然后 `adb pull`；Pixel 为 `com.google.android.apps.nexuslauncher`，One UI 为 `com.sec.android.app.launcher`，vivo 为 `com.bbk.launcher2`；每个都要检查），运行 `python -I tools/hook_precheck.py <apk>`。它用 SDK 的 dexdump 读取 APK 中的 dex 文件，报告钩子代码查找的每个类、方法和字段：`MISSING`（必需项缺失：模块将无法启动）、`ABSTRACT`（LSPosed 拒绝钩住）或 `missing-optional`（跳过并记入日志）。出现前两种情况之一时退出状态为 1。钩子代码新增查找目标时，请在同一改动中将其加入 `tools/hook_targets.json`；`--dump <class>` 可列出桌面在某个类中声明的内容。如果工具找不到 dexdump（从 Microsoft Store 安装的 Python 看不到 AppData 下的 SDK），请把 `build-tools/<version>` 中的 `dexdump.exe` 及其旁边的 DLL 复制到自己的文件夹，再用 `--dexdump` 指定。
   重启后的设备检查：[docs/DEVICE_CHECKS.zh-Hans.md](docs/DEVICE_CHECKS.zh-Hans.md)。

## GitHub（源代码仓库 `ShiomiMio/HomeTint`）

1. 用于签名的仓库机密：`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`。每个版本都必须使用同一个密钥签名，否则用户须先卸载才能更新。切勿提交密钥库或 `keystore.properties`。
   发布密钥为 `signing/hometint.p12`（别名 `hometint`，`CN=ShiomiMio`，证书 SHA-256 `79:62:35:4C:C2:20:18:3E:08:C3:FA:4C:AA:A9:FE:EE:53:AD:0C:E8:4A:F0:F1:81:89:D9:0C:4A:95:58:1C:19`），密码保存在仓库之外。两者都须在项目之外备份。
2. 推送改写过的历史之前：不得留有改写历史的备份（`git for-each-ref refs/original` 没有输出；用 `git update-ref -d` 删除，再运行 `git gc --prune=now`）。
3. 创建标签 `v<version>` 并推送；工作流会构建并创建一个草稿发布，附带 APK、社区服务器 jar 和图标库工具（`hometint-libtools.jar`，名称固定不变：工具的指南链接到这个文件）。
   没有签名机密时，工作流不附带任何文件（其 APK 未签名）：请用 `gh release create` 创建发布，并附上用 `keystore.properties` 在本地构建的同样文件。

## LSPosed 模块仓库（modules.lsposed.org）

包名 `moe.shiomi.hometint` 位于作者的域名 shiomi.moe 之下。该仓库在批准提交之前要求证明域名所有权：在根域名（shiomi.moe，而非子域名）上添加一条 TXT 记录，值为 `lsposed-modules-repo-verification=ShiomiMio`（提交所用的 GitHub 用户名）。请在第 1 步之前在域名的 DNS 服务商处完成设置。

1. 首次：在 `Xposed-Modules-Repo/submission` 中创建标题为 `[submission] moe.shiomi.hometint` 的 issue。机器人会创建 `Xposed-Modules-Repo/moe.shiomi.hometint`，并邀请你成为维护者。
2. 在该仓库中（不存放源代码）：
   - `SUMMARY` 和 `README.md`：从 [docs/lsposed-repo](docs/lsposed-repo) 复制。
   - Description 填 `HomeTint`，Home page 填 `https://github.com/ShiomiMio/HomeTint`（两者都须在浏览器中设置，API 无法修改）。
   - 网站读取的其他元数据文件列在提交说明 README 所链接的示例仓库中；创建仓库时请查看。
3. 每次发布：创建一个发布，标签为 `<versionCode>-<versionName>`（取自 `gradle.properties`），标题为版本名，正文为发布正文（`tools/release_notes.py release`），并附上 GitHub 发布中已签名的 LSPosed 版 APK（`HomeTint-v<version>.apk`，不是 `-noroot` 那个）。创建发布时即附上 APK：机器人只会获取创建时已附带 APK 的发布。

## 应用商店（免 root 版）

- 商店介绍文字：`fastlane/metadata/android/<locale>/`（`title.txt`、`short_description.txt`、`full_description.txt`；en-US、zh-CN、zh-TW），即 F-Droid、IzzyOnDroid 和 fastlane 读取的目录结构。
- 截图：在 HomeTint_API37 模拟器上运行 `PACK=<一个已安装的 HomeTint 图标包> tools/store_shots.sh`，为每种介绍语言向 `fastlane/metadata/android/<locale>/images/phoneScreenshots/` 写入六张截图（1080 × 2160：商店最多接受 2:1；使用 System UI 演示模式让状态栏保持整洁）。请在装有真实图标和图标包的模拟器上运行：截图显示模拟器上已有的应用、规则和图标包。
- App Bundle：`./gradlew :app:bundleNorootRelease`（使用发布密钥签名）→ `app/build/outputs/bundle/norootRelease/app-noroot-release.aab`。
- 隐私政策网址：公开仓库中的 docs/PRIVACY.md（zh-CN 介绍用 docs/PRIVACY.zh-Hans.md，zh-TW 用 docs/PRIVACY.zh-Hant.md）。
- 无论来自哪个渠道，两个版本都必须使用同一个密钥签名：它们声明了同一个签名权限（`moe.shiomi.hometint.permission.MOVE_SETTINGS`），而某个权限已由另一个签名不同的应用声明时，Android 会拒绝安装声明该权限的应用。使用商店自有密钥签名的商店（F-Droid 的常规构建）会导致另一个版本无法安装：请选择按原样发布发布版 APK 的商店（IzzyOnDroid），或保留开发者签名的 F-Droid 可复现构建。
- 发布渠道：GitHub Releases、F-Droid / IzzyOnDroid 及其他应用商店，均按原样使用 APK。
- F-Droid：元数据为 [docs/fdroid/moe.shiomi.hometint.noroot.yml](docs/fdroid/moe.shiomi.hometint.noroot.yml)，通过合并请求以 `metadata/moe.shiomi.hometint.noroot.yml` 加入 gitlab.com/fdroid/fdroiddata。F-Droid 构建标签对应的代码，自己的未签名构建与发布中的 `-noroot` APK 逐字节相同时发布该 APK（`Binaries`）；之后的版本按标签自动发现。发布构建在任何地方都得到相同的字节（不含 git 版本信息，zip 时间不受时区影响，没有发布密钥时不签名）。打标签前，在另一个不含 `keystore.properties` 的检出中构建 `:app:assembleNorootRelease`，与去掉签名块的已签名 APK 比较。
