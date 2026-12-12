# 貢獻指南

[English](CONTRIBUTING.md) · [简体中文](CONTRIBUTING.zh-Hans.md) · **繁體中文** · [日本語](CONTRIBUTING.ja.md)

- **先討論。** 除了小修正之外，請先開 issue（或在既有的 issue 下留言）再動手。
- **建構與測試。** 見 [README › 建構](README.zh-Hant.md#建構)。`./gradlew verify`（單元測試和 Android Lint，與 CI 相同）必須通過，且沒有編譯器或 Lint 警告。
- **介面。** 使用官方 Material 3 Expressive 元件（Compose Material 3）及其預設樣式，不要為其加上自訂的顏色、形狀或間距，也不要模仿其他應用程式的外觀。
- **文字。** 介面文字只在 `tools/i18n/<語言>.json` 中修改（以 `en.json` 為準），然後執行 `python tools/strings_gen.py`。不要直接修改產生的 `strings.xml`。請遵循 `tools/i18n/NOTES.md` 和 `tools/i18n/GLOSSARY.md`，術語可用 `python tools/glossary_check.py` 檢查。
- **文件。** 每份文件都有英文、簡體中文、繁體中文和日文四個版本。修改其中一份時，請在同一個 PR 中修改全部四份；不會寫其中某種語言時，請在 PR 中說明。
- **Pull Request。** 每個 PR 只做一項變更，並說明測試方式：裝置或模擬器、Android 版本和桌面。
- **授權。** HomeTint 採用 GPL-3.0-or-later，圖示包範本（`iconpack/`）採用 Apache-2.0。貢獻依所修改檔案的授權條款接受。新檔案須帶有與同一目錄中檔案相同的 SPDX 標頭。
