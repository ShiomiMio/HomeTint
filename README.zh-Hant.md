<p align="center">
  <img src="docs/readme/sticker.png" width="560" alt="HomeTint">
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.zh-Hans.md">简体中文</a> · <b>繁體中文</b> · <a href="README.ja.md">日本語</a>
</p>

<p align="center">
  <a href="https://shiomi.moe/hometint/">官方網站</a> · <a href="https://icons.shiomi.moe/">社群圖示庫</a> · <a href="https://github.com/ShiomiMio/HomeTint/releases">下載</a>
</p>

HomeTint 是類原生 Android（Pixel 及其他以 AOSP 為基礎的系統）的圖示主題商店。圖示庫可以從線上社群取得，也可以自己製作，同時包含 Monet 圖示和彩色圖示；HomeTint 在手機上把圖示庫做成圖示包。在支援圖示包的桌面上，每個應用程式都會得到跟隨桌布配色的圖示，不需要 root（ColorOS / OxygenOS 桌面也支援圖示包，但每個應用程式在各處只顯示同一個圖示）。有 root 時，LSPosed 版還可用於 Pixel Launcher 和 AOSP Launcher3；在 ColorOS / OxygenOS 上，主畫面使用 Monet 圖示，其他位置維持彩色圖示。

<p align="center">
  <img src="docs/readme/zh-Hant/home.png" width="24%" alt="使用 HomeTint 圖示的主畫面">
  <img src="docs/readme/zh-Hant/libraries.png" width="24%" alt="圖示庫和圖示庫選單">
  <img src="docs/readme/zh-Hant/pack.png" width="24%" alt="HomeTint 產生的圖示包頁面">
  <img src="docs/readme/zh-Hant/icons.png" width="24%" alt="圖示包中的圖示">
</p>
<p align="center"><sub>Android 17 上的 Pixel Launcher · 圖示庫 · HomeTint 產生的圖示包 · 圖示包中的圖示</sub></p>

## 類原生系統的圖示主題商店

- **瀏覽並套用**：從社群下載圖示庫，作為圖示包用於 Lawnchair、Nova、Kvaesitso 等支援圖示包的桌面。有 root 時，LSPosed 版直接在 Pixel Launcher 和 AOSP Launcher3 中套用。
- **在系統桌面用任何圖示包**（LSPosed 版）：圖示效果 › 桌面圖示包 在 Pixel Launcher 和 AOSP Launcher3 中套用已安裝的圖示包，格式裡的內容全部生效：顯示當天日期的日曆、指針會走的時鐘、依用途指定的圖示（預設瀏覽器、電話等），以及包裡沒有圖示的應用程式使用的底板、遮罩和縮放。One UI 桌面同樣可以使用這裡選擇的圖示包。ColorOS / OxygenOS 和 OriginOS 的桌面自己套用圖示包，HomeTint 補上它們不讀的日曆、走針時鐘和依用途指定的圖示。
- **保持更新**：圖示庫的新版本會直接更新已安裝的版本；圖示或應用程式有變動時，圖示包會自動重建。
- **涵蓋每個應用程式**：沒有主題圖示的應用程式也會得到圖示，來源為圖示庫、系統重繪的圖示或從應用程式圖示自動產生。

## 圖示庫：Monet 圖示和彩色圖示

圖示庫是一個 zip，可以同時包含兩種圖示，依套件名稱比對應用程式：

- **Monet 圖示**：白色圖形，依桌布配色上色（主題圖示樣式）。
- **彩色圖示**：全彩圖示，依原設計顯示或裁剪為系統形狀。

圖示庫可以從社群取得，從已安裝的主題圖示包（Lawnicons、Arcticons 等）遷移，匯入任何圖示庫 zip 或華為/榮耀主題（.hwt 或 .hnt，可用其中的圖示產生 Monet 圖示），或由圖示包轉換（僅限個人使用；已安裝的圖示包或其 APK 檔案皆可）。HomeTint 不附帶任何第三方圖示。圖示庫也可以儲存為華為/榮耀主題，存到任意位置或安裝到主題應用程式讀取的資料夾。在該資料夾中，HomeTint 會標出落後於對應圖示庫的主題並可更新，也可以把其他主題的圖示替換為圖示庫的圖示，主題的其餘內容不變。圖示包的 APK 檔案可轉換為主題，主題也可轉換為圖示包 APK，皆不必安裝。由圖示庫產生的圖示包和主題都帶有該圖示庫，轉換回來得到同一個圖示庫（設定 › 製作 › 轉換內容 選擇僅保留生效內容時除外）。主題頁面在 EMUI、HarmonyOS 和 MagicOS 上預設顯示，其他系統可在設定中開啟（尚未在華為或榮耀手機上測試）。

其他系統的主題也能以同樣方式讀取，任何手機皆可：HyperOS / MIUI（.mtz）、OriginOS（.itz）、ColorOS / OxygenOS（免費主題；付費主題的圖示已加密）以及 One UI 的主題包和圖示包。每個主題都可以匯入為圖示庫，或轉換為圖示包 APK 或華為/榮耀主題。「本機主題」列出你選擇的資料夾（優先開啟系統自己的下載資料夾）、One UI 中的主題，以及（LSPosed 版，需 root）正在使用的主題和系統內建主題。這些系統的主題應用程式只接受自家商店的或已簽署的檔案，HomeTint 不為它們製作主題；HyperOS 的桌面不讀取圖示包，LSPosed 版改為把圖示寫入正在使用的主題（見下文）。

自己製作時，可以逐一從應用程式目前顯示的圖示中挑選，或依[圖示庫製作指南](docs/CREATING_LIBRARIES.zh-Hant.md)手動製作。[`hometint-libtools`](docs/LIBRARY_TOOLS.zh-Hant.md) 可以檢查圖示庫，並打包成盡可能小的 zip。

## 在手機上製作圖示包

- **製作圖示包**：HomeTint 在手機上把你的圖示產生為一個圖示包應用程式並安裝。
- **專屬頁面**：每個圖示包都有自己的 Material 3 Expressive 頁面，顯示圖示、涵蓋了本機多少應用程式、作者與授權資訊，以及使用方式。
- **分享或出售**：自訂套件名稱、版本號碼和簽署金鑰，附上贊助方式和以電子郵件提出的圖示請求，也可以匯出為 Android 專案，建構上架應用程式商店用的 App Bundle。安裝或分享前，HomeTint 會檢查圖示包只含 HomeTint 的範本和你的圖示，且不要求任何權限。詳見[發布圖示包](docs/PUBLISHING_PACKS.zh-Hant.md)。

## 線上社群

在 [icons.shiomi.moe](https://icons.shiomi.moe/) 和應用程式內：

- **探索**：搜尋，依最多讚、最多下載、好評優先或本週熱門排序。
- **關注**：按讚、收藏圖示庫，追蹤作者，查看作者頁面，直接贊助作者。
- **分享**：用 GitHub 帳號登入後上傳圖示庫及其新版本。
- **從 GitHub 發布**：連接自己名下的公開存放庫，之後每個附有圖示庫 `.zip` 的新發行版都會成為一個新版本（[說明](docs/COMMUNITY.zh-Hant.md#655-從-github-存放庫發布)）。
- **評價**：推薦或不推薦圖示庫並撰寫評論；整體評價採用 Steam 的用語（極度好評、褒貶不一等），作者可以回覆每則評論。
- **許願和回報**：圖示庫還沒有某個應用程式的圖示時，可以許願；圖示有問題時，可以向作者回報。願望實現或問題修正後，應用程式內會顯示；作者看不到是誰寫的。

<p align="center">
  <img src="docs/readme/zh-Hant/community.png" width="24%" alt="社群圖示庫列表">
  <img src="docs/readme/zh-Hant/library.png" width="24%" alt="社群圖示庫的詳細資料和 Monet 圖示">
</p>
<p align="center"><sub>社群圖示庫 · 圖示庫詳細資料和 Monet 圖示</sub></p>

任何人都可以自架社群伺服器（見[自架社群伺服器](docs/SELF_HOSTING.zh-Hant.md)），應用程式可以同時使用多個伺服器。社群功能可以在設定中關閉。另見[隱私權政策](docs/PRIVACY.zh-Hant.md)和[使用政策](docs/RULES.zh-Hant.md)。

## 其他功能

- **逐一設定應用程式**：選擇來源（應用程式內建、系統重繪、四種產生方式、圖示庫、圖示包中的圖示、圖片、借用其他應用程式的圖層、原始圖示）和大小（30%–150%）。
- **圖示方案**：把使用中的圖示庫、個別更換的圖示和圖示效果儲存為方案，隨時切換。
- **統一彩色圖示**：為所有彩色圖示設定同一種形狀（跟隨系統、圓角矩形、圓形、正方形、餅乾、拱形）和大小，在桌面上和製作的圖示包中都有效。
- **ColorOS 和 OxygenOS**（LSPosed 版）：Monet 圖示只用於主畫面、主畫面資料夾和 Dock 列，應用程式匣、搜尋和最近使用的應用程式保留 ART+ 圖示，或顯示圖示庫的彩色圖示。開啟、關閉應用程式的動畫也使用主題圖示。選用：設定、分享選單等系統介面也使用彩色圖示。圖示庫裡附帶的彩色時鐘和日曆會隨時間變化，Monet 日曆也是。
- **One UI 首頁和 OriginOS 桌面**（LSPosed 版）：顯示圖示庫的彩色圖示，或 Monet 圖示（可在「圖示效果」中選擇僅主畫面或所有位置）；時鐘和日曆會隨時間變化；選用：在長按應用程式的選單中加入「更換圖示」。已在模擬器中用廠商的桌面測試，尚未在三星和 vivo 手機上測試。
- **HyperOS**（LSPosed 版，需 root；實驗性）：「在系統介面使用彩色圖示」會把 HomeTint 的圖示寫入正在使用的主題，桌面、設定和其他應用程式都會顯示；主題的其餘內容不變，關閉後還原原本的圖示。模組範圍中的「系統框架」用於阻止 HyperOS 把圖示改回預設。深色模式的圖示也一併寫入。開啟後，「桌面圖示包」以同樣方式套用已安裝的圖示包。圖示包和圖示庫中的時鐘、日曆會隨時間走動；其他應用程式沿用主題本身的動態圖示。尚未在小米手機上測試。
- **Pixel Launcher 和 AOSP Launcher3（Android 13–17）**（LSPosed 版）：Monet 圖示在哪裡顯示由系統的主題圖示開關決定。圖示庫裡附帶的時鐘和日曆（彩色和 Monet）會隨時間變化。變更立即生效，不必重新啟動桌面；桌面連續當機時，模組會自動停用。
- **遷移**（LSPosed 版，需 root）：Lawnchair（及 Neo Launcher）和 Kvaesitso 中逐一為應用程式設定的圖示可以遷移到 HomeTint。
- **應用程式本身**：Material 3 Expressive，跟隨桌布配色；平板和展開的折疊手機上分為兩欄；支援鍵盤、滑鼠、拖放和 TalkBack。所有設定和自訂圖示備份為一個 zip，可以手動備份，也可以在每次變更後自動備份。
- **語言**：English（US / UK）、简体中文、繁體中文（台灣 / 香港）、日本語、한국어、Deutsch、Español、Français、Português (Brasil)、Русский、Türkçe、العربية、Tiếng Việt、Bahasa Indonesia；圖示包頁面使用相同的語言。

## 下載

[GitHub Releases](https://github.com/ShiomiMio/HomeTint/releases)。兩個版本可以同時安裝。

| | 免 root 版 | LSPosed 版 |
|---|---|---|
| 檔案 | `HomeTint-v*-noroot.apk` | `HomeTint-v*.apk` |
| 需求 | Android 12 或更新版本 | root，以及 LSPosed 或 Vector（API 102 或更新版本） |
| 圖示顯示於 | 支援圖示包的桌面 | 系統桌面，以及支援圖示包的桌面 |

「設定 › 備份與還原 › 將設定轉移到…」可以把設定和圖示庫轉移到另一個版本。圖示包仍由製作它的版本管理。

LSPosed 版也在 LSPosed 模組儲存庫中（`moe.shiomi.hometint`）。安裝步驟：

1. 安裝 LSPosed 或 Vector（API 102 或更新版本）。
2. 安裝 `HomeTint-v*.apk`。
3. LSPosed → 模組 → 啟用 HomeTint，範圍勾選正在使用的桌面（ColorOS 的「系統桌面」、Pixel Launcher、Launcher3、One UI 首頁或 OriginOS 桌面）；HyperOS 上改為勾選「系統框架」。
4. 在 HomeTint 首頁輕觸「重新啟動桌面」，或重新啟動手機（HyperOS 上需重新啟動手機）。在 ColorOS / OxygenOS 上，系統圖示風格保持 ART+。

解除安裝：如果開啟過「在系統介面使用彩色圖示」，請先關閉它，再解除安裝應用程式，然後重新啟動桌面或手機。

## 開發者

| 文件 | 內容 |
|---|---|
| [圖示庫製作指南](docs/CREATING_LIBRARIES.zh-Hant.md) | 一步步手動製作圖示庫 |
| [圖示庫工具](docs/LIBRARY_TOOLS.zh-Hant.md) | `hometint-libtools`：檢查圖示庫，打包成盡可能小的 zip（自動寫入別名），解壓縮，建立新圖示庫；附 CI 範例 |
| [圖示庫格式規範](docs/LIBRARY_FORMAT.zh-Hant.md) | 格式的每一條規則 |
| [發布圖示包](docs/PUBLISHING_PACKS.zh-Hant.md) | 套件名稱、簽署金鑰、授權條款、上架建構 |
| [社群說明](docs/COMMUNITY.zh-Hant.md)、[自架社群伺服器](docs/SELF_HOSTING.zh-Hant.md) | 社群伺服器的 API，以及如何自架 |

### 建構

需要 JDK 17 以上版本與 Android SDK（compileSdk 37.2，即 SDK 裡的 `platforms/android-37.2`）。

```bash
./gradlew distApk
```

產出的檔案在 `dist/`：`HomeTint-v<版本>.apk`（LSPosed 版）和 `HomeTint-v<版本>-noroot.apk`（免 root 版），由同一份程式碼分別以 Gradle flavor `lsposed` 和 `noroot` 建構。
`./gradlew verify` 執行所有模組的單元測試和 Android Lint，與 CI 相同。編譯器和 Lint 的警告都會使建構失敗（在本機試驗時可加上 `-Phometint.allowWarnings` 放行）。`./gradlew :libtools:libtoolsJar` 建構圖示庫工具，`./gradlew :server:serverJar` 建構社群伺服器；沒有 Android SDK 時，兩者都加上 `-Phometint.serverOnly=true`。

介面文字：每種語言一個檔案，位於 `tools/i18n/<語言>.json`（`en.json` 是原文，`NOTES.md` 寫給譯者，共用詞彙在 `tools/i18n/GLOSSARY.md`）。修改後執行 `python tools/strings_gen.py`：它會檢查缺少的項目、預留位置和複數形式，再產生 `strings.xml`（包括圖示包範本和社群伺服器的頁面文字）。`python tools/glossary_check.py` 檢查共用詞彙。CI 也會執行這兩個指令碼。請不要直接修改這些產生的檔案。

發布簽署：在專案根目錄放置 `keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`），或設定環境變數 `HOMETINT_STORE_FILE`、`HOMETINT_STORE_PASSWORD`、`HOMETINT_KEY_ALIAS`、`HOMETINT_KEY_PASSWORD`。兩者都沒有時，產生的 APK 未簽署（`HomeTint-v<版本>-unsigned.apk`），無法安裝；想試用建構結果，請執行 `./gradlew :app:assembleNorootDebug` 或 `:app:assembleLsposedDebug`，它們以你的偵錯金鑰簽署。

### 運作原理

- `hook/`：桌面處理程序內的掛鉤。ColorOS 桌面（`Hooks`）：為桌面快取的圖示附加單色圖層和 ART+ 形狀的底板，並且只在主畫面、資料夾和 Dock 列使用桌面自己的主題圖示繪製。Launcher3 系列桌面（`Launcher3Hooks`）：桌面向圖示提供者取得圖示時，交出 HomeTint 的單色圖層或彩色圖示，並把設定寫進圖示快取的狀態，設定一變更圖示就會重建。
- `core/`：桌面和設定應用程式共用的來源解析與繪製，預覽與實際效果一致。
- `app/`：設定應用程式。設定保存在應用程式內，透過 LSPosed 的遠端偏好設定和遠端檔案發布給桌面。
- `format/`：圖示庫格式，由應用程式、社群伺服器（`server/`）和圖示庫工具（`libtools/`）共用。
- `apk/`：在手機上產生圖示包 APK（二進位 XML、`resources.arsc`、zip 對齊、APK 簽署），以純 Kotlin 撰寫，不依賴 Android，因此可以對照 `aapt2` 和 `apksigner` 測試。
- `iconpack/`：圖示包本身的應用程式（Apache-2.0），由 `apk/` 填入內容；`iconpack/project/` 是 HomeTint 匯出的 Android 專案，用於在 Android Studio 中建構圖示包。
- `server/`：社群伺服器；`libtools/`：圖示庫工具；`third_party/`：內建的 material-color-utilities。
- `tools/`：`strings_gen.py`（介面文字）、`hook_precheck.py`（對照桌面 APK 檢查掛鉤目標）、`ui_regress.sh` 和 `ui_langs.sh`（在模擬器上擷取每個頁面）。

## 致謝

HomeTint 的開發參考或使用了以下專案的成果和文件：

- [LSPosed](https://github.com/LSPosed/LSPosed) 和 [libxposed](https://github.com/libxposed)：LSPosed 版執行所依賴的框架。
- [material-color-utilities](https://github.com/material-foundation/material-color-utilities)：Monet 圖示的取色。
- [ADW Launcher](https://github.com/AnderWeb/android_packages_apps_Launcher)、[Nova Launcher](https://novalauncher.com)、[Lawnchair](https://github.com/LawnchairLauncher/lawnchair)、[Kvaesitso](https://github.com/MM2-0/Kvaesitso) 和 [CandyBar](https://github.com/zixpo/candybar)：HomeTint 讀寫圖示包時遵循的慣例。
- [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) 和 [Arcticons](https://github.com/Arcticons-Team/Arcticons)：開源圖示集，HomeTint 用它們製作圖示庫時會註明其授權條款。
- [HyperIconPack](https://github.com/yungui314/HyperIconPack)：HyperOS 如何校驗並重新載入主題圖示，HomeTint 的 HyperOS 支援依此實作。
- [Magic Themer](https://github.com/tzii/magic-themer)：關於榮耀 MagicOS 主題的研究（桌面如何依名稱查找圖示，以及主題應用程式接受的描述檔、標題和壓縮檔結構）。
- [Huawei-To-Honor-Theme-Converter](https://github.com/buergerr/Huawei-To-Honor-Theme-Converter) 和 [Huawei_theme_package_utils](https://github.com/yanhuajun/Huawei_theme_package_utils_v9.x)：華為和榮耀主題中系統應用程式圖示的檔名。

## 支持開發

支付寶：

<img src="docs/readme/donate-alipay.png" width="200" alt="支付寶收款碼">

以太坊等 EVM 鏈：`0x065DD4B7409FCFC466373ed2E3b693a6262d0D0E`

## 授權

© 2026 汐見未央（ShiomiMio）。[GPL-3.0-or-later](LICENSE)。第三方元件見 [NOTICE](NOTICE)。

圖示包範本（`iconpack/`，即每個產生的圖示包裡的頁面和程式碼）另以 [Apache-2.0](iconpack/LICENSE) 授權，見 [iconpack/NOTICE](iconpack/NOTICE)。用 HomeTint 產生的圖示包可以依作者自訂的條款分享、發布和出售（見[發布圖示包](docs/PUBLISHING_PACKS.zh-Hant.md)），只需保留圖示包內附的授權聲明（圖示包頁面 › 關於 › 開放原始碼授權）。圖示包裡的圖示和文字屬於作者本人；收錄自其他圖示庫的圖示，以那些圖示庫的授權為準。

「關於」頁面中的作者頭像（`app/src/main/res/drawable-nodpi/author_avatar.webp`）由 [あうち](https://www.pixiv.net/users/68895837) 繪製，© あうち，經繪師授權使用。它不適用 GPL 或本存放庫的任何其他授權，未經繪師許可不得另作他用。
