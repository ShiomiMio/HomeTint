# 發布

[English](RELEASING.md) · [简体中文](RELEASING.zh-Hans.md) · **繁體中文** · [日本語](RELEASING.ja.md)

## 版本號碼和變更日誌

1. `gradle.properties`：設定 `hometint.versionName`，並提高 `hometint.versionCode`；版本代碼只增不減。
2. `CHANGELOG.md` 和 `CHANGELOG.zh-Hans.md`（完整更新記錄）：為該版本標上日期。應用程式更新頁、GitHub 發布和 F-Droid 顯示的簡短說明寫在 `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`（en-US、zh-CN、zh-TW、ja-JP；最多 500 個字元，用幾行輕鬆的話說新內容）。`python -I tools/release_notes.py app <目錄>` 產生 https://shiomi.moe/hometint/changelog/ 所用的應用程式 `<語言>.md` 檔案，`python -I tools/release_notes.py release <版本>` 產生發布內文。
3. 設定應用程式：在 HomeTint_API37 模擬器上執行 `tools/ui_regress.sh check`，它會列出與上次 `baseline`（在上一個版本發布時產生）顯示不同的頁面；逐一查看 build/ui-regress/check 中所列頁面的 PNG。
4. 用新版本重新啟動桌面之前（以及桌面更新之後），對照桌面檢查掛鉤：取出桌面的 APK（`adb shell pm path com.android.launcher`，然後 `adb pull`；Pixel 為 `com.google.android.apps.nexuslauncher`，One UI 為 `com.sec.android.app.launcher`，vivo 為 `com.bbk.launcher2`；每個都要檢查），執行 `python -I tools/hook_precheck.py <apk>`。它用 SDK 的 dexdump 讀取 APK 中的 dex 檔案，回報掛鉤程式碼查找的每個類別、方法和欄位：`MISSING`（缺少必要項目：模組將無法啟動）、`ABSTRACT`（LSPosed 拒絕掛鉤）或 `missing-optional`（略過並記入記錄）。出現前兩種情況之一時，結束狀態為 1。掛鉤程式碼新增查找目標時，請在同一項變更中將其加入 `tools/hook_targets.json`；`--dump <class>` 可列出桌面在某個類別中宣告的內容。如果工具找不到 dexdump（從 Microsoft Store 安裝的 Python 看不到 AppData 下的 SDK），請將 `build-tools/<version>` 中的 `dexdump.exe` 及其旁邊的 DLL 複製到自己的資料夾，再以 `--dexdump` 指定。
   重新啟動後的裝置檢查：[docs/DEVICE_CHECKS.zh-Hant.md](docs/DEVICE_CHECKS.zh-Hant.md)。

## GitHub（原始碼存放庫 `ShiomiMio/HomeTint`）

1. 用於簽署的存放庫密鑰（secrets）：`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`。每個版本都必須以同一把金鑰簽署，否則使用者須先解除安裝才能更新。切勿提交金鑰庫或 `keystore.properties`。
   發布金鑰為 `signing/hometint.p12`（別名 `hometint`，`CN=ShiomiMio`，憑證 SHA-256 `79:62:35:4C:C2:20:18:3E:08:C3:FA:4C:AA:A9:FE:EE:53:AD:0C:E8:4A:F0:F1:81:89:D9:0C:4A:95:58:1C:19`），密碼保存在存放庫之外。兩者都須在專案之外備份。
2. 推送改寫過的歷史之前：不得留有改寫歷史的備份（`git for-each-ref refs/original` 沒有輸出；以 `git update-ref -d` 刪除，再執行 `git gc --prune=now`）。
3. 建立標籤 `v<version>` 並推送；工作流程會建構並建立一個草稿發布，附上 APK、社群伺服器 jar 和圖示庫工具（`hometint-libtools.jar`，名稱固定不變：工具的指南連結到這個檔案）。
   沒有簽署密鑰時，工作流程不附上任何檔案（其 APK 未簽署）：請以 `gh release create` 建立發布，並附上以 `keystore.properties` 在本機建構的相同檔案。

## LSPosed 模組存放庫（modules.lsposed.org）

套件名稱 `moe.shiomi.hometint` 位於作者的網域 shiomi.moe 之下。該存放庫在核准提交之前要求證明網域所有權：在根網域（shiomi.moe，而非子網域）上新增一筆 TXT 記錄，值為 `lsposed-modules-repo-verification=ShiomiMio`（提交所用的 GitHub 使用者名稱）。請在第 1 步之前於網域的 DNS 服務商完成設定。

1. 首次：在 `Xposed-Modules-Repo/submission` 中建立標題為 `[submission] moe.shiomi.hometint` 的 issue。機器人會建立 `Xposed-Modules-Repo/moe.shiomi.hometint`，並邀請你成為維護者。
2. 在該存放庫中（不存放原始碼）：
   - `SUMMARY` 和 `README.md`：從 [docs/lsposed-repo](docs/lsposed-repo) 複製。
   - Description 填 `HomeTint`，Home page 填 `https://github.com/ShiomiMio/HomeTint`（兩者都須在瀏覽器中設定，API 無法修改）。
   - 網站讀取的其他中繼資料檔案列在提交說明 README 所連結的範例存放庫中；建立存放庫時請查看。
3. 每次發布：建立一個發布，標籤為 `<versionCode>-<versionName>`（取自 `gradle.properties`），標題為版本名稱，內文為發布內文（`tools/release_notes.py release`），並附上 GitHub 發布中已簽署的 LSPosed 版 APK（`HomeTint-v<version>.apk`，不是 `-noroot` 那個）。建立發布時即附上 APK：機器人只會取用建立時已附帶 APK 的發布。

## 應用程式商店（免 root 版）

- 商店介紹文字：`fastlane/metadata/android/<locale>/`（`title.txt`、`short_description.txt`、`full_description.txt`；en-US、zh-CN、zh-TW），即 F-Droid、IzzyOnDroid 和 fastlane 讀取的目錄結構。
- 螢幕截圖：在 HomeTint_API37 模擬器上執行 `PACK=<一個已安裝的 HomeTint 圖示包> tools/store_shots.sh`，為每種介紹語言向 `fastlane/metadata/android/<locale>/images/phoneScreenshots/` 寫入六張截圖（1080 × 2160：商店最多接受 2:1；使用 System UI 示範模式讓狀態列保持整齊）。請在裝有真實圖示和圖示包的模擬器上執行：截圖顯示模擬器上已有的應用程式、規則和圖示包。
- App Bundle：`./gradlew :app:bundleNorootRelease`（以發布金鑰簽署）→ `app/build/outputs/bundle/norootRelease/app-noroot-release.aab`。
- 隱私權政策網址：公開存放庫中的 docs/PRIVACY.md（zh-CN 介紹用 docs/PRIVACY.zh-Hans.md，zh-TW 用 docs/PRIVACY.zh-Hant.md）。
- 無論來自哪個管道，兩個版本都必須以同一把金鑰簽署：它們宣告了同一項簽章權限（`moe.shiomi.hometint.permission.MOVE_SETTINGS`），而某項權限已由另一個簽章不同的應用程式宣告時，Android 會拒絕安裝宣告該權限的應用程式。以商店自有金鑰簽署的商店（F-Droid 的一般建構）會導致另一個版本無法安裝：請選擇按原樣發布正式版 APK 的商店（IzzyOnDroid），或保留開發者簽章的 F-Droid 可重現建構。
- 發布管道：GitHub Releases、F-Droid / IzzyOnDroid 及其他應用程式商店，均按原樣使用 APK。
- F-Droid：中繼資料為 [docs/fdroid/moe.shiomi.hometint.noroot.yml](docs/fdroid/moe.shiomi.hometint.noroot.yml)，透過合併請求以 `metadata/moe.shiomi.hometint.noroot.yml` 加入 gitlab.com/fdroid/fdroiddata。F-Droid 建置標籤對應的程式碼，自己的未簽署建置與發布中的 `-noroot` APK 逐位元組相同時發布該 APK（`Binaries`）；之後的版本依標籤自動找到。發布建置在任何地方都得到相同的位元組（不含 git 版本資訊，zip 時間不受時區影響，沒有發布金鑰時不簽署）。打標籤前，在另一個不含 `keystore.properties` 的檢出中建置 `:app:assembleNorootRelease`，與移除簽署區塊的已簽署 APK 比較。
