# 實機檢查清單（ColorOS）

[English](DEVICE_CHECKS.md) · [简体中文](DEVICE_CHECKS.zh-Hans.md) · **繁體中文** · [日本語](DEVICE_CHECKS.ja.md)

模擬器（Pixel 桌面）測不到 ColorOS 專屬的路徑。每次修改掛鉤程式碼或手機桌面更新後，依下列順序檢查。記錄能確認的項目只看記錄，不在手機上操作。

## 0. 準備

```sh
adb connect <手機位址>
python -I tools/hook_precheck.py <從手機取出的 OplusLauncher.apk>   # 重新啟動桌面之前先執行，見 RELEASING.md
```

模組記錄在 `/data/adb/lspd/log/modules_*.log`（需要 root）。ColorOS 上 HomeTint 的記錄不會進入 logcat。

```sh
adb shell su -c "grep -h 'moe.shiomi.hometint' /data/adb/lspd/log/modules_*.log | grep -v 'Loading\|Loaded' | tail -40"
```

## 1. 只看記錄就能確認的

| 項目 | 記錄中應有 | 不應有 |
|---|---|---|
| 掛鉤全部裝上 | `hooks installed for com.android.launcher, v… (<版本號>…)` | `install failed`、`skip hook` |
| 啟動成功 | `launcher started, crash streak cleared` | `crash counted` |
| 動畫中的 Monet 圖示 | `themed bitmaps active for animations`、`themed bitmaps: N built in M ms` | `themed bitmap failed` |
| 依應用程式記錄圖示狀態 | `icon cache state: per app (…)` | `whole config`、`no config stamp` |
| 彩色圖示（有圖示庫帶彩色圖示時） | `colour icons active (…)` | `colour icon failed`、`colour file … missing` |
| 修改設定後重新整理 | `config changed (stamp …), refreshing icons` | `icon refresh failed` |
| 設定應用程式能連上模組 | （無 `status bridge unavailable`） | `status bridge unavailable` |

首頁狀態卡：`已啟用` 表示狀態通道正常。若顯示「HomeTint 無法在桌面中啟動」，狀態卡上的「匯出記錄」會附上錯誤詳情。

## 2. 需要看一眼的（幾分鐘）

1. 主畫面：修改一個應用程式的 Monet 圖示（應用程式圖示 › 某個應用程式），返回桌面，只有這個應用程式的圖示變化，其他圖示不閃爍。
2. 應用程式匣和搜尋：彩色圖示（如果使用了帶彩色圖示的圖示庫）在應用程式匣、搜尋、最近使用的應用程式中顯示，「裁剪為系統圖示形狀」時形狀和系統圖示一致。
3. 系統介面彩色圖示（圖示效果 › 在系統介面使用彩色圖示，已開啟時）：設定中的應用程式清單、分享選單中顯示彩色圖示。
4. 應用程式圖示 › 格狀檢視：切換到「彩色圖示」，沒有彩色圖示的應用程式顯示桌面上原本的圖示（ART+），形狀和桌面一致。
5. 圖示包：新增一個圖示包，在它的頁面中「在桌面中使用」有「系統桌面」，輕觸它進入主題編輯器，桌面 › 圖示中能選到這個包（只預覽，不必套用）。
6. 首頁狀態卡在桌面重新啟動後幾秒內變為「已啟用」。

## 3. 出問題時

- 先匯出記錄（設定 › 疑難排解 › 匯出記錄，或狀態卡上的按鈕）。
- `install failed` 後面的例外指明了掛鉤；用 `tools/hook_precheck.py` 對照桌面的安裝檔，確認目標是缺失還是抽象方法。
- 不要刪除 `app_icons.db`；`/data/oplus/uxicons` 只在確認後、先備份再寫入。

## 4. HyperOS（以主題圖示的形式寫入系統圖示）

1. LSPosed：HomeTint 的範圍包含「系統框架」（開啟開關時會申請）；重新啟動後 logcat 有 `theme guard: N check(s) in system_server`，N ≥ 1。
2. 圖示效果 › 在系統介面使用彩色圖示：說明行沒有提示問題；`/data/system/theme/icons` 中有 `META-INF/hometint.properties` 和 `res/drawable-xxhdpi/<套件名稱>.png`；桌面和設定顯示這些圖示。
3. 等過主題校驗（開機 30 分鐘後，之後每 8 小時）：圖示保持不變。
4. 更換桌布：圖示在一分鐘內跟著變化。切換深色模式：圖示重新寫入後幾秒內變化（HyperOS 4 的桌面本身沒有深色圖示）。正在使用其他應用程式時，圖示在離開該應用程式後 15 秒內變化（最晚一小時後），該應用程式不會被重建。
5. 使用帶時鐘或日曆的圖示庫或桌面圖示包：圖示隨時間走動（圖示檔案中的 `layer_animating_icons/<套件名稱>/`）；HomeTint 沒有接管的應用程式保留主題的動態圖示。
6. 圖示為分層圖片的主題（`res/drawable-xxhdpi/<套件名稱>/0.png`、`1.png`）：HomeTint 沒有繪製圖示的應用程式保留主題的圖示。
7. 重新啟動手機且不開啟 HomeTint：圖示仍跟隨深色模式。中國大陸版系統上，開關開啟期間 HomeTint 的「自啟動」權限為開啟狀態。
8. 關閉開關：還原原本的圖示，`/data/system/theme/.runtime/hometint` 被刪除。
