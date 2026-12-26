# 圖示庫工具 hometint-libtools

[English](LIBRARY_TOOLS.md) · [简体中文](LIBRARY_TOOLS.zh-Hans.md) · **繁體中文** · [日本語](LIBRARY_TOOLS.ja.md)

`hometint-libtools` 是在電腦上新增、檢查、最佳化打包和解包圖示庫的命令列工具，與 HomeTint 應用程式、社群伺服器使用同一套讀取程式碼。
圖示庫也可以依[圖示庫製作指南](CREATING_LIBRARIES.zh-Hant.md)手動壓縮成 zip。

## 目錄

- [安裝](#安裝)
- [五分鐘上手](#五分鐘上手)
- [init：新增圖示庫](#init新增圖示庫)
- [check：檢查](#check檢查)
- [pack：最佳化並打包](#pack最佳化並打包)
- [別名：可以用，也可以不用](#別名可以用也可以不用)
- [unpack：解包](#unpack解包)
- [system-apps：其他手機上的系統應用程式](#system-apps其他手機上的系統應用程式)
- [from-theme：從主題開始](#from-theme從主題開始)
- [upgrade：把舊圖示庫升級到最新](#upgrade把舊圖示庫升級到最新)
- [preview：在瀏覽器中查看所有圖示](#preview在瀏覽器中查看所有圖示)
- [在 CI 中使用](#在-ci-中使用)
- [檢查結果一覽](#檢查結果一覽)
- [常見問題](#常見問題)

## 安裝

1. 安裝 Java 17 或更新版本（任意 JDK 或 JRE，例如 [Eclipse Temurin](https://adoptium.net/)）。`java -version` 顯示已安裝的版本。
2. 從 HomeTint 的[發布頁面](https://github.com/ShiomiMio/HomeTint/releases/latest)下載 `hometint-libtools.jar`。
3. 執行以下指令，會列出所有指令：

   ```
   java -jar hometint-libtools.jar
   ```

下文把 `java -jar hometint-libtools.jar` 寫作 `hometint-libtools`。設定這個指令的方法：

Windows（PowerShell）：在 `notepad $PROFILE` 開啟的檔案中加入下面一行，重新開啟終端機後生效。

```powershell
function hometint-libtools { java -jar "D:\tools\hometint-libtools.jar" @args }
```

macOS / Linux：在 `~/.zshrc` 或 `~/.bashrc` 中加入：

```sh
alias hometint-libtools='java -jar ~/tools/hometint-libtools.jar'
```

提示語言預設跟隨系統，可以用 `--lang zh` 或 `--lang en` 指定（`zh-hans`、`zh-cn`、`zh-hant`、`zh-tw` 均視為 `zh`）。`hometint-libtools --version` 顯示工具版本。

從原始碼建構：在 HomeTint 原始碼目錄執行 `./gradlew :libtools:libtoolsJar`，產生 `libtools/build/libs/hometint-libtools.jar`。

## 五分鐘上手

```
hometint-libtools init 海鹽圖示 --author 某某
```

把圖示放進 `海鹽圖示` 資料夾，每個應用程式一個以套件名稱命名的資料夾（見[製作指南第四步](CREATING_LIBRARIES.zh-Hant.md#第四步放到對應的資料夾)）。然後：

```
hometint-libtools check 海鹽圖示
hometint-libtools pack 海鹽圖示
```

在 HomeTint 中匯入產生的 `海鹽圖示.zip`。

| 指令 | 作用 |
|---|---|
| `init <資料夾>` | 新增圖示庫：產生資訊檔案和 `icons/` 資料夾 |
| `check <資料夾或 zip>` | 依 HomeTint 的讀取方式檢查 |
| `pack <資料夾或 zip>` | 最佳化並打包成盡可能小的壓縮檔 |
| `unpack <zip>` | 把圖示庫壓縮檔解成可編輯的資料夾 |
| `upgrade <資料夾或 zip>` | 把為舊版 HomeTint 製作的圖示庫升級到最新 |
| `preview <資料夾或 zip>` | 產生 HTML 頁面，依手機上的效果顯示每個圖示 |
| `system-apps [<資料夾或 zip>]` | 列出各類系統應用程式及其在各品牌上的套件名稱 |
| `from-theme <主題>` | 把主題（華為/榮耀、HyperOS、OriginOS、ColorOS）轉換成圖示庫 |
| `help <命令>` | 查看某個指令的所有選項 |

`check` 和 `pack` 可以處理資料夾或 zip，包括別人發布的圖示庫和 HomeTint 匯出的圖示庫。

## init：新增圖示庫

```
hometint-libtools init 海鹽圖示 --author 某某
```

產生：

```
海鹽圖示/
├── hometint-library.json
└── icons/
```

```json
{
  "format": 2,
  "name": "海鹽圖示",
  "id": "hometint-64cd95bf202a4025",
  "author": "某某",
  "description": "",
  "version": "1.0",
  "license": ""
}
```

`id` 隨機產生，不會重複；之後的每個版本都應保持不變。請填寫 `description`（簡介）和 `license`（授權條款）。
每個欄位的含義見[製作指南第五步](CREATING_LIBRARIES.zh-Hant.md#第五步編寫資訊檔案)。

| 選項 | 說明 |
|---|---|
| `--name 名稱` | 圖示庫名稱，預設為資料夾名稱 |
| `--author 作者` | 作者 |
| `--id ID` | 使用自己的 id，例如 `io.github.你的使用者名稱.haiyan` |
| `--force` | 覆寫已有的資訊檔案 |

## check：檢查

```
hometint-libtools check 海鹽圖示
```

```
图标库：海鹽圖示
  海鹽圖示 · 格式 2 · 版本 1.0 · id io.github.mouren.haiyan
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

結果分為三級：

| 級別 | 含義 |
|---|---|
| 錯誤 | HomeTint 會拒絕整個壓縮檔或其中一部分 |
| 警告 | 可以匯入，但有內容不會被讀取，或者讀取結果與你的本意不同 |
| 提示 | 不是錯誤；很多提示 `pack` 會自動處理 |

每條結果末尾方括號中是它的代碼，見[檢查結果一覽](#檢查結果一覽)。同一類結果超過 5 條時只顯示前 3 條，加上 `--all` 可以全部列出。

| 選項 | 說明 |
|---|---|
| `--strict` | 有警告時也視為失敗（結束代碼 1），適合 CI |
| `--fast` | 不解碼圖片，速度更快，但略過透明度和 PNG 損壞的檢查 |
| `--json` | 以 JSON 輸出報告，方便指令碼處理（見[在 CI 中使用](#在-ci-中使用)） |
| `--list` | 列出圖示庫涵蓋的所有應用程式（M = Monet 圖示，C = 彩色圖示，A = 透過別名） |
| `--all` | 列出每一條結果 |
| `--quiet` | 只顯示錯誤和警告 |

結束代碼：`0` 沒有錯誤；`1` 有錯誤（加上 `--strict` 時警告也算）；`2` 指令寫錯了。

## pack：最佳化並打包

```
hometint-libtools pack 海鹽圖示
```

```
正在打包 海鹽圖示 中的 8 张图片……
已写入 D:\圖示\海鹽圖示.zip，用时 0.3 秒
  大小：60.2 KB → 4.5 KB (−93%)
  6 张图片 · 1 个应用写成了别名 · 2 个莫奈图标只保留了图形 · 3 张图片已缩小
  已核对：按 HomeTint 的方式重新读取，每个应用都得到了对应的图标，没有遗漏或多出。
```

`pack` 一步完成以下工作：

1. **無損壓縮**：每張 PNG 都用 HomeTint 自己的編碼器重新編碼，選用最小的色彩類型。
2. **只保留需要的像素**：Monet 圖示可見的像素一律改為白色、保留透明度；HomeTint 繪製 Monet 圖示時只使用透明度。HomeTint 當作一般圖片讀取的 Monet 圖示（沒有低於 250 的 alpha，見 `mono_opaque`）保留原來的顏色，因為 HomeTint 要根據顏色產生圖形。
3. **縮小到 HomeTint 儲存的尺寸**：大於 432 px 的 Monet 圖示縮小到 432 px，大於 512 px 或不是正方形的彩色圖示縮小、補成正方形，與 HomeTint 匯入時的處理相同。
4. **自動去除重複**：全部圖示都與另一個應用程式相同、日曆、時鐘、日曆背景、動態圖、圖層和深色圖片也相同的應用程式，不再保留自己的圖片，寫成別名（見下一節）。
5. **整理結構**：沒有資訊檔案時自動新增；以套件名稱命名的圖片（例如 `com.example.png`）移入套件名稱資料夾。
6. **打包後核對**：依 HomeTint 的方式重新讀取新壓縮檔，逐個應用程式核對它得到的內容：圖示、圖層、日曆、時鐘、日曆背景和動態圖（包括別名的），以及不對應任何應用程式的圖示。發現任何不一致時刪除新壓縮檔，原本要被取代的檔案保持不變，並回報錯誤。之後再依 `check` 的方式檢查新壓縮檔：仍有錯誤（例如 `no_icons`）時列出這些錯誤，結束代碼為 1。

以一個含 14372 個圖示的圖示庫實測：圖片共 57.4 MB，打包後的壓縮檔為 30.0 MB，其中 4152 個應用程式自動寫成了別名，耗時約 40 秒。

放在圖示旁邊的檔案（[格式規範 §2.4 到 §2.12](LIBRARY_FORMAT.zh-Hant.md#24-圖示包附加內容日曆和備用樣式)）也會放入壓縮檔：日期圖示、圖層、深色圖片、時鐘圖層、日曆背景和動態圖像同類圖示一樣縮小、補成正方形，備用樣式的圖片原樣保留，入口檔案和 `hometint-icon-pack.json` 重新寫入，去掉 HomeTint 不會讀取的項目（後者的路徑跟隨它所指的圖示）。別名會使用對應應用程式的日曆、時鐘、日曆背景和動態圖，所以新別名自己的這些副本會省略，它的時鐘項目也一樣；圖示庫中沒有圖示的套件名稱，它們的入口沒有用處，也會省略。

其他規則：

- `check` 回報 `zip_size`、`too_many` 或 `picture_bytes` 時，`pack` 會繼續，因為打包可以解決這些問題；去除重複後仍超過 `too_many` 的上限時不寫入壓縮檔，請拆分圖示庫。其他錯誤會讓它停止。
- README、LICENSE、NOTICE、CHANGELOG 和 COPYING 檔案（每個不超過 1 MB）原樣放入壓縮檔，位於原來的資料夾中。
- WebP 圖片原樣放入壓縮檔。
- 警告不會被修正，例如沒有透明背景的 Monet 圖示、寫錯的套件名稱。原圖示庫有警告時，`pack` 會說明並提示用 `check` 查看。
- 資訊檔案中的欄位全部保留，包括以 `x-` 開頭的自用欄位；`pack` 只補上缺少的 `format` 和 `name`（或寫入 `--name` 給出的名稱），並把新增的別名接在原有的別名之後。
- 只有加上 `--force` 時才覆寫已有的檔案。來源資料夾始終不變。
- 寫入別名時，資訊檔案不超過 1 MB（包括其中的其他內容），別名總數不超過 20000 筆；其餘應用程式保留自己的圖片。

縮小時使用的縮放演算法與 HomeTint 不同，像素可能有細微差別。

| 選項 | 說明 |
|---|---|
| `-o, --out 文件` | 輸出位置。預設：資料夾 `海鹽圖示` → `海鹽圖示.zip`；壓縮檔 `海鹽圖示.zip` → `海鹽圖示-packed.zip` |
| `--name 名稱` | 圖示庫名稱，取代資訊檔案中的名稱（沒有資訊檔案時預設使用資料夾名稱） |
| `--lossless` | 保留每一個像素：只做無損壓縮和去除重複，不精簡圖形，不縮小 |
| `--no-aliases` | 重複的圖示保留為副本，不寫別名 |
| `--thorough` | 嘗試所有 PNG 濾波方式。上文的圖示庫實測再小約 1%（30.0 MB → 29.6 MB），耗時約為預設的 5 倍 |
| `--force` | 輸出檔案已存在時覆寫 |
| `--all` | 列出所有未打包的檔案 |

## 別名：可以用，也可以不用

多個應用程式共用同一套圖示時（例如同一款應用程式的正式版和測試版），圖示庫有兩種寫法，HomeTint 的讀取結果相同。

**傳統寫法：複製圖片**

```
com.tencent.mm/monochrome.png
com.tencent.mm/icon.png
com.tencent.mm.lite/monochrome.png    同一張圖片的副本
com.tencent.mm.lite/icon.png          同一張圖片的副本
```

壓縮檔裡存有多份相同的圖片。

**別名寫法：在資訊檔案中寫 `aliases`**

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm"
}
```

左邊的應用程式使用右邊應用程式資料夾中的全部圖示，圖片只存一份。

複製圖片即可：`pack` 會找出圖示完全相同的應用程式，寫成別名並去掉多餘的圖片。
`unpack --expand-aliases` 會把別名還原成圖片副本。HomeTint 匯出圖示庫時也會去除重複。

規則（完整說明見[格式規範 §4.3](LIBRARY_FORMAT.zh-Hant.md#43-aliases)）：

- 只有**全部**圖示（Monet 和彩色）都與另一個應用程式相同時，才會寫成別名。Monet 圖示相同、彩色圖示不同的應用程式保留自己的圖片。
- 別名還會使用對應應用程式的日曆、時鐘、日曆背景和動態圖（自己沒有時），圖示的圖層也跟著圖示走。所以只有這些也相同（或兩個應用程式都沒有）時，`pack` 才會寫成別名。
- 別名不會連鎖：右邊必須是壓縮檔中有圖片的應用程式。
- 手寫的別名 `pack` 會原樣保留，被別名引用的應用程式始終保留自己的圖片。
- 最多 20000 筆別名，所有別名合計新增的圖示不超過 40000 個。

以上規則 `check` 都會檢查。

## unpack：解包

```
hometint-libtools unpack 海鹽圖示.zip
```

把壓縮檔解到同名資料夾，資訊檔案重新排版為每行一個欄位，方便編輯。圖示庫的其他檔案原樣解出：日期圖示、圖層、時鐘圖層、日曆背景、動態圖、備用樣式的圖片、入口檔案和 `hometint-icon-pack.json`。HomeTint 無法讀取的資訊檔案（超過 1 MB 或不是有效的 JSON）原樣解出，方便修改。

| 選項 | 說明 |
|---|---|
| `-o, --out 資料夾` | 解壓縮位置，預設為與壓縮檔同名的資料夾 |
| `--expand-aliases` | 把每筆別名寫成副本（每個應用程式一個資料夾）：它的圖示連同圖層，以及它使用的日曆、時鐘（連同 `hometint-icon-pack.json` 中的項目）、日曆背景和動態圖。從資訊檔案中去掉 `aliases`。`hometint-icon-pack.json` 最多列出 64 個時鐘：超出後別名的時鐘不會寫出，`unpack` 會說明有幾個 |
| `--force` | 允許寫入非空的資料夾 |

`unpack` 拒絕含有指向壓縮檔以外路徑的壓縮檔，所有檔案只會寫入目標資料夾。壓縮檔中的名稱不能在你的系統上用作檔案名稱（例如 Windows 上的 `a:b.png`），兩個名稱只有大小寫不同（`Icon.png` 和 `icon.png`，在 Windows 和 macOS 上是同一個檔案），或者單一檔案解出後超過 64 MB、全部檔案合計超過 512 MB 時，它會停下並說明原因。`check` 指出名稱拼錯的圖片（例如 `.iconbak.png`）會解出，方便重新命名；系統檔案（`.DS_Store`、`__MACOSX`）不會解出。

## system-apps：其他手機上的系統應用程式

```
hometint-libtools system-apps SeaSalt
```

在手機上，應用程式按自己的套件名稱取用圖示；而聯絡人、相簿、時鐘等系統應用程式，每個品牌都有自己的套件名稱
（`com.google.android.contacts`、`com.samsung.android.app.contacts`、`com.huawei.contacts`……）。
對圖示庫裡有圖示的每一類系統應用程式，`system-apps` 會列出這一類中還沒有圖示的套件名稱。它認識華為、榮耀、ColorOS、
OxygenOS、One UI、OriginOS、MIUI/HyperOS（部分類別）、AOSP 和 Pixel 的套件名稱；不指定圖示庫時列出全部。

| 選項 | |
|---|---|
| `--copy` | 把每類的資料夾複製給還沒有圖示的套件名稱（僅限資料夾）。之後 `pack` 會把這些副本寫成別名，壓縮檔幾乎不會變大 |
| `--json` | 輸出機器可讀的格式 |

Android 的聯絡人套件名稱（`com.android.contacts`）不會列出：在很多手機上它同時也是電話應用程式。

有自己標誌的應用程式同樣不列出，因為它們和其他同類應用程式不適合共用圖示：Chrome、Gmail、Google Keep、Google 相簿、YouTube Music、Google Fit、Fitbit，以及各品牌的應用程式商店、商城、社群和錢包。

## from-theme：從主題開始

```
hometint-libtools from-theme Crown.hwt -o Crown.zip
```

按 HomeTint「匯入」的方式把主題轉換成圖示庫。華為/榮耀主題（`.hwt`、`.hnt`）直接讀取；HyperOS / MIUI（`.mtz`）、
OriginOS（`.itz`）和 ColorOS / OxygenOS 主題會像應用程式中一樣先改寫為華為主題（ColorOS 付費主題的圖示已加密，無法讀取；ColorOS 內建主題，即
`/my_product/media/theme` 的副本，從其 `uxicons` 資料夾讀取）。
One UI 的主題包只能在應用程式中讀取，因為其圖示是 Android 資源。圖示庫包含：每個圖示作為彩色圖示（含分層和深色版本〔HyperOS、ColorOS 內建主題〕），時鐘，日曆背景及其
文字顏色，天氣圖示的各張圖片，以及主題中沒有圖示的應用程式的樣式。圖示保留主題中的套件名稱；之後可用
`system-apps --copy` 補上其他手機的套件名稱。以 Activity 類別名稱命名的圖示，主題中有它所屬套件的圖示時作為入口保留（例如 `com.android.stk` 的
`com.android.stk.StkLauncherActivity2`），「電話」圖示（`…DialtactsActivity`）作為 Android 聯絡人（`com.android.contacts`）的入口保留；
其他只以 Activity 命名的圖示不會寫入，工具會說明有幾個。沒有應用程式圖示的主題不會產生圖示庫。主題中的 WebP 圖示原樣保留；JDK 無法讀取 WebP，所以沒有圖示的應用程式的樣式只能由 PNG 圖片產生（手機上的 HomeTint 兩者都能使用）。
請只轉換你有權分享的主題。

| 選項 | |
|---|---|
| `-o, --out 檔案` | 輸出的圖示庫 zip（預設：主題檔名，副檔名 `.zip`；不能是主題檔案本身） |
| `--force` | 覆寫已有檔案 |

## upgrade：把舊圖示庫升級到最新

```
hometint-libtools upgrade SeaSalt.zip
```

一步完成以下工作，每個應用程式的圖示都保留：

- 按目前的版面配置和格式重寫圖示庫；
- 省去沒有圖示用到的圖層；
- 每類系統應用程式的圖示也寫給其他手機上同類應用程式的套件名稱（與 `system-apps --copy` 相同，寫成別名）；
- 版本號最後一位加一（`1.2` → `1.3`，`2.0.9` → `2.0.10`）；加一後反而比較舊的版本號（`1.0-beta9`）改為下一個版本（`1.1`）；
- 按 `pack` 的方式打包。

結果是原檔案旁邊的 `SeaSalt-upgraded.zip`。圖示庫有 `check` 回報的錯誤時（打包可以解決的 `zip_size`、`too_many` 和 `picture_bytes` 除外），工具不寫入就停止；
如果有應用程式會失去圖示，工具會刪除輸出。結果與 `pack` 的一樣經過檢查。請把結果作為同一個圖示庫的新版本發布：保留它的 `id`，已安裝的手機才會看到更新。

| 選項 | |
|---|---|
| `-o, --out 檔案` | 升級後的 zip（預設：旁邊的 `<名稱>-upgraded.zip`） |
| `--version 版本號` | 新版本號，最多 20 個字元，且必須比舊版本新（預設：最後一位加一） |
| `--keep-version` | 保持版本號不變 |
| `--no-system-apps` | 不加入其他手機的系統應用程式 |
| `--lossless` | 每個像素都保持原樣 |
| `--force` | 覆寫現有檔案 |

## preview：在瀏覽器中查看所有圖示

```
hometint-libtools preview SeaSalt
```

在圖示庫旁產生 `SeaSalt-preview.html`（`preview .` 在資料夾旁產生 `<資料夾名稱>-preview.html`）。這是一個單獨的檔案，任何瀏覽器都能在不連網的情況下開啟。頁面依應用程式依序顯示淺色和深色主題圖示底板上的 Monet 圖示、彩色圖示，深色方塊上的彩色圖示深色模式圖片（圖示庫格式第 2.12 節，如有），以及應用程式的時鐘、日曆和它們的深色版本；別名會標出所指向的應用程式。底板顏色與 AOSP Launcher3 一致，依範例桌布顏色計算，可在頁面頂端切換。頁面還列出圖示庫資訊和 `check` 發現的錯誤與警告，並可依套件名稱篩選應用程式。

| 選項 | |
|---|---|
| `-o, --out 檔案` | 頁面的輸出位置（預設：圖示庫旁的 `<名稱>-preview.html`） |
| `--force` | 檔案已存在時覆寫 |

`check` 發現錯誤時結束代碼為 1；無論如何都會產生頁面。

## 在 CI 中使用

`check` 和 `pack` 可以直接處理 Git 存放庫的根目錄：`.git`、`.github` 等隱藏資料夾不會被讀取，README、LICENSE 這類檔案只會產生一條提示，`pack` 會把它們保留在壓縮檔中。

GitHub Actions 範例（`.github/workflows/library.yml`）：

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

`check --json` 輸出一個 JSON 物件：

| 欄位 | 說明 |
|---|---|
| `tool`、`version`、`source` | 工具名稱、版本和所檢查的路徑 |
| `ok` | 是否通過（與結束代碼一致） |
| `errors`、`warnings`、`notes` | 各級結果的數量 |
| `library` | `name`、`id`、`version`、`author`、`format` |
| `stats` | `apps`（涵蓋的應用程式數）、`monetApps`、`colorApps`、`extraMonetIcons`、`aliases`、`aliasIcons`、`images`、`imageBytes`、`zipBytes`、`cover`、`dedupableApps`（`pack` 可寫成別名的應用程式數）、`oversizedImages`、`calendars`（完整的日曆數）、`fallbackPictures`、`entryPoints`（讀取到的 Activity 名稱數）、`extraColorIcons`、`layeredIcons`、`darkIcons`（有深色版本的彩色圖示）、`clocks`、`calendarBackgrounds`、`darkClocks`、`darkCalendars`、`darkCalendarBackgrounds`（各自有深色版本的數量）、`dynamicApps`（含動態圖的應用程式）、`categories`、`launcherKeywords` |
| `findings` | 每條結果：`level`（`error` / `warning` / `note`）、`code`、`path`（可能為 `null`）、`message` |
| `apps` | 涵蓋的應用程式清單（僅在加上 `--list` 時） |

`code` 和欄位名稱在各版本間保持不變；`message` 的文字隨語言和版本變化。

## 檢查結果一覽

### 錯誤

| 代碼 | 含義 | 處理方式 |
|---|---|---|
| `escape` | 有檔案路徑以 `/` 開頭或包含 `..`，指向壓縮檔以外 | 選取資料夾裡面的檔案重新壓縮，或直接用 `pack` 打包資料夾 |
| `duplicate` | 同一個路徑在壓縮檔中出現了兩次 | 同上 |
| `zip_size` | 壓縮檔超過 256 MB | 用 `pack` 打包，通常能縮小很多 |
| `too_many` | 圖示超過 20000 個，或其他圖片（圖層、日期圖示、時鐘圖層等）超過 40000 張，多出的不會被讀取 | 先用 `pack` 去除重複；仍然超過時拆成幾個圖示庫 |
| `no_icons` | 沒有任何 Monet 圖示或彩色圖示（自己的和透過別名的都沒有）：HomeTint 和社群伺服器都會拒絕 | 加入圖示 |
| `info_size` | 資訊檔案超過 1 MB，不會被讀取：圖示庫會失去名稱、`id`、別名和翻譯 | 通常是別名過多，減少手寫的別名 |
| `info_json` | 資訊檔案不是有效的 JSON | 檢查逗號、引號（不能用中文引號）和編碼（UTF-8） |
| `alias_count` | 別名合計新增的圖示超過 40000 個 | 從資訊檔案的 `aliases` 中刪除別名（`unpack --expand-aliases` 會把它們寫成副本） |
| `picture_bytes` | 圖片解壓縮後合計超過 256 MB | 用 `pack` 打包，能大幅縮小圖片 |

### 警告

| 代碼 | 含義 | 處理方式 |
|---|---|---|
| `ignored` | 檔案不會被讀取：名稱不合規則、以 `.` 開頭卻不是 [格式規範 §2.1](LIBRARY_FORMAT.zh-Hant.md#21-檔案位置) 中的任何一種（例如 `.iconback.png`、`.icon_01.png`）、小工具尺寸變體（`_2x2`），或者是 HomeTint 不支援的圖片格式（JPG、SVG 等） | 依說明重新命名，或轉換為 PNG |
| `info_encoding` | 資訊檔案不是 UTF-8 編碼，名稱和描述會顯示成亂碼 | 以 UTF-8 儲存（記事本：「另存新檔」，編碼選 UTF-8） |
| `name` | 缺少 `name`，HomeTint 會顯示檔案名稱 | 加上名稱 |
| `field_type` | 文字欄位寫成了數字、清單等 | 改為用引號括起來的文字 |
| `too_long` | 文字超過長度上限，會被截斷 | 縮短（名稱和作者 80 字，簡介 500 字，版本 20 字，授權條款 80 字） |
| `version` | `version` 不以數字開頭，無法比較新舊 | 改為 `1.0` 這樣的寫法 |
| `id` | `id` 不合規則，會被忽略 | 3–100 個字母、數字、`.`、`_`、`-`，首尾為字母或數字 |
| `homepage` | `homepage` 不是 `https://` 開頭的完整網址 | 改為完整網址 |
| `shape` | `shape` 不是 `keep` 或 `system` | 二選一 |
| `translations` | 翻譯的寫法不對、語言代碼無效，或超過 40 種語言（多出的不會被讀取） | 見[製作指南](CREATING_LIBRARIES.zh-Hant.md#多語言名稱和簡介) |
| `alias` | 某筆別名的套件名稱寫法不對，或指向自己 | 改為 `"套件名稱": "套件名稱"` |
| `aliases` | `aliases` 不是物件，或有效的項目超過 20000 筆 | 見[別名](#別名可以用也可以不用) |
| `image_bytes` | 單張圖片超過 2 MB | 縮小圖片，或用 `pack` 打包 |
| `image_type` | 檔案內容不是 PNG 或 WebP（與副檔名無關） | 重新匯出為 PNG |
| `image_large` | 圖片超過 4096 px | 縮小圖片 |
| `image_small` | 圖片小於 16 px | 換用更大的圖片 |
| `image_broken` | PNG 損壞，無法解碼 | 重新匯出 |
| `mono_square` | Monet 圖示不是正方形，HomeTint 會把它置中放到邊長等於長邊的正方形上，圖形就不再對應 108 dp 畫布 | 匯出為正方形 |
| `mono_opaque` | Monet 圖示沒有 HomeTint 認可的透明區域（在約 32 × 32 個點的網格上 alpha 低於 250），HomeTint 會把它當作一般圖片產生圖形 | 匯出白色圖形、透明背景的 PNG |
| `color_place` | 名稱像彩色圖示，但沒有放在套件名稱資料夾中，會被當作 Monet 圖示 | 移到 `<套件名稱>/icon.png` |
| `package_name` | 資料夾名稱不是合法的套件名稱，圖示不會比對到任何應用程式 | 改為應用程式的套件名稱（區分大小寫） |
| `activity_name` | 檔案名稱中的 Activity 類別名稱不完整，圖示不會比對到任何應用程式（彩色的會被當作 Monet 圖示） | 寫完整類別名稱，例如 `com.example.app.MainActivity_monochrome.png` |
| `mono_twice`、`color_twice` | 同一個應用程式有兩個 Monet 圖示（或彩色圖示），只會使用其中一個 | 刪掉多餘的一個 |
| `cover_twice` | 有兩張封面（`cover.png` 和 `cover.webp`），HomeTint 和社群伺服器顯示第一張 | 刪掉其中一張 |
| `alias_chain` | 別名的右邊本身也是別名，這一筆不起作用 | 右邊改為有圖片的應用程式 |
| `alias_target` | 別名的右邊在壓縮檔中沒有圖片，這一筆不起作用 | 同上 |
| `alias_own` | 一個應用程式既是別名，又有自己的圖片 | 保留其中一種 |
| `calendar_days` | 某個日曆沒有全部 31 個日期圖示，因此一個都不會使用 | 補上缺少的日期（`.icon_1.png` 到 `.icon_31.png`） |
| `fallback` | `fallback` 不是物件，或其中的 `scale` 不是 0.01 到 2 之間的數字；以 1 處理 | 改為 `"fallback": {"scale": 0.8}` 這樣的寫法 |
| `entry_points` | 入口檔案不會被讀取（沒有資訊檔案，或不是 JSON 物件），或其中部分項目被忽略 | 依 `"套件名稱": ["完整 Activity 類別名稱"]` 的格式編寫，放在資訊檔案旁邊 |
| `entry_points_size` | 入口檔案超過 4 MB，不會被讀取 | 只保留圖示庫需要的套件名稱 |
| `layer_icon` | 圖層（`.<主檔名>_foreground.png`）旁邊沒有彩色圖示，不會被使用 | 在旁邊放上圖示 `<主檔名>.png` |
| `dark_icon` | 深色圖片（`.<主檔名>_dark.png`）旁邊沒有它對應的圖片，不會被使用 | 在旁邊放上對應的圖示、日期圖示、時鐘圖層或日曆背景 |
| `calendar_dark_days` | 某個日曆的 31 個日期圖示只有一部分有深色版本，因此一個都不會使用 | 補上缺少的日期（`.icon_1_dark.png` 到 `.icon_31_dark.png`） |
| `pack_data` | `hometint-icon-pack.json` 不會被讀取（沒有資訊檔案，或不是 JSON 物件） | 依[格式規範 §2.10](LIBRARY_FORMAT.zh-Hant.md#210-hometint-icon-packjson) 的寫法編寫 |
| `pack_data_size` | `hometint-icon-pack.json` 超過 4 MB，不會被讀取 | 精簡內容 |
| `pack_data_paths` | `hometint-icon-pack.json` 中有路徑沒有對應的圖示，會被忽略 | 改正路徑，或補上圖示 |
| `calendar_text` | `hometint-icon-pack.json` 的 `calendarText` 中有 `weekday`、`date` 和 `shadow` 以外的鍵，或顏色不是 `#RRGGBB` 或 `#AARRGGBB`；會被忽略 | 依[格式規範 §2.10](LIBRARY_FORMAT.zh-Hant.md#210-hometint-icon-packjson) 的寫法編寫 |
| `clock_data` | 時鐘圖層（`.clock_<n>.png`）在 `clocks` 中沒有項目，不會被使用 | 在 `clocks` 中加上這個時鐘 |
| `clock_layers` | `clocks` 列出的圖層缺少圖片，或沒有會轉動的指針：這一組（或整個時鐘）不會被使用 | 補上缺少的 `.clock_<n>.png`，或改正圖層類型 |
| `clock_count` | 時鐘超過 64 個（`clocks` 中的，或算上別名使用的）：多出的不會被使用 | 只保留最重要的時鐘 |
| `calendar_count` | 算上別名使用的，某一種日曆或日曆背景超過 256 個：多出的不會被使用 | 同上 |
| `dynamic_count` | 超過 64 個應用程式有動態圖，或某個應用程式的動態圖超過 64 張：多出的不會被使用 | 保留應用程式實際會用到的圖片 |
| `category_count` | 分類超過 500 個，或分類中的圖示超過 60000 個：多出的不會被讀取 | 合併分類 |
| `special_count` | 桌面關鍵字超過 200 個：多出的不會被讀取 | 只保留最重要的關鍵字 |
| `icon_count` | 算上別名新增的，圖示超過 20000 個：HomeTint 只保留 20000 個，別名的排在最後 | 減少別名，或拆分圖示庫 |

### 提示

| 代碼 | 含義 |
|---|---|
| `top_folder` | 所有檔案都在同一個資料夾中，HomeTint 會把它當作根目錄 |
| `side_file` | 不是圖片的檔案（README 等），不會被讀取；`pack` 會保留 README、LICENSE、NOTICE、CHANGELOG 和 COPYING 檔案 |
| `hidden` | 隱藏檔案和系統檔案（`.DS_Store`、`__MACOSX` 等，以及以 `.` 開頭且不是圖片的檔案）不會被讀取 |
| `no_info` | 沒有資訊檔案，依系統重繪的結構讀取（只有 Monet 圖示，名稱取檔案名稱）。`init` 或 `pack` 可以新增 |
| `format` | `format` 比本工具能辨識的版本新，依本工具能辨識的規則檢查 |
| `version` | 沒有 `version`，建議加上，方便比較新舊 |
| `id` | 沒有 `id`，建議加上，新版本才能更新原有的圖示庫 |
| `license` | 沒有 `license`，社群伺服器不接受沒有授權條款的圖示庫 |
| `cleaned` | 文字中的控制字元、不可見字元或多餘空白會被移除 |
| `unknown_field` | 無法辨識的欄位，會被忽略。自用欄位建議以 `x-` 開頭 |
| `png16` | 每通道 16 位元的 PNG，讀取時以 8 位元處理（`pack` 會轉換） |
| `mono_size`、`color_size` | 圖片大於 HomeTint 儲存的尺寸（`pack` 會提前縮小） |
| `color_square` | 彩色圖示不是正方形，HomeTint 會置中放到透明的正方形上（`pack` 會提前處理） |
| `clock_dark`、`calendar_dark` | 應用程式的圖示有深色版本，時鐘或日曆沒有，在深色模式下仍是淺色 |
| `calendar_text_dark` | 日曆背景有深色版本，但 `calendarText` 中沒有 `dark` 顏色：上面的日期使用淺色模式的顏色 |
| `calendar_icon` | 圖示庫中沒有某種圖示的應用程式帶有這種日曆（彩色或 Monet）：只有該應用程式的這種圖示來自這個圖示庫時，才會使用它的日期圖示 |
| `fallback_files` | 寫了 `fallback`，但沒有備用樣式的圖片（`.iconback_<n>.png`、`.iconmask.png`、`.iconupon.png`），因此不起作用 |
| `clock_icon` | 時鐘所屬的應用程式在圖示庫中沒有圖示（自己的和透過別名的都沒有）：不會轉動指針的桌面不會為它顯示圖示 |
| `clock_data` | `clocks` 中的應用程式沒有時鐘圖層，這一項目會被忽略 |
| `entry_points_unused` | 入口檔案中有些套件名稱在圖示庫中沒有圖示，它們的入口不會被使用（`pack` 會省略） |

## 常見問題

**提示找不到 `java` 指令？**
Java 沒有安裝，或安裝後沒有重新開啟終端機。重新開啟終端機後執行 `java -version` 確認。

**`check` 提示壓縮檔中的檔案名稱不是 UTF-8？**
Windows 內建的「傳送到 › 壓縮的 (zipped) 資料夾」可能用系統字碼頁寫入檔案名稱，HomeTint 無法讀取。請用 7-Zip 壓縮資料夾，或讓 `pack` 產生壓縮檔。

**`check` 提示壓縮檔超過 60000 個項目？**
HomeTint 和社群伺服器不讀取就拒絕這樣的壓縮檔（資料夾也計入）。請解包後用 `pack` 打包資料夾。

**Windows 終端機中的中文顯示為亂碼？**
使用 Windows Terminal，或先執行 `chcp 65001`；也可以加上 `--lang en` 改用英文提示。

**打包需要多久？**
主要時間花在 PNG 壓縮上，最多同時使用 8 個 CPU 核心。幾百個圖示通常幾秒鐘；上萬個圖示約需一分鐘。

**打包後的圖示庫可以再打包嗎？**
可以，結果相同或更小。

**檢查結果和手機上看到的不一樣？**
請附上 `check --json` 的輸出，到 [HomeTint 的 Issues](https://github.com/ShiomiMio/HomeTint/issues) 回報。

## 相關文件

- [圖示庫製作指南](CREATING_LIBRARIES.zh-Hant.md)：從零開始製作圖示庫
- [圖示庫格式規範](LIBRARY_FORMAT.zh-Hant.md)：每條規則的完整說明
- [社群說明](COMMUNITY.zh-Hant.md)：上傳和分享圖示庫
