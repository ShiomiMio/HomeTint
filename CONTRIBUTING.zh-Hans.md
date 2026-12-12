# 贡献指南

[English](CONTRIBUTING.md) · **简体中文** · [繁體中文](CONTRIBUTING.zh-Hant.md) · [日本語](CONTRIBUTING.ja.md)

- **先讨论。** 除小修复外，请先开 issue（或在已有 issue 下留言）再动手。
- **构建与测试。** 见 [README › 构建](README.zh-Hans.md#构建)。`./gradlew verify`（单元测试和 Android Lint，与 CI 相同）必须通过，且没有编译器或 Lint 警告。
- **界面。** 使用官方 Material 3 Expressive 组件（Compose Material 3）及其默认样式，不要为其添加自定义颜色、形状或间距，也不要模仿其他应用的外观。
- **文字。** 界面文字只在 `tools/i18n/<语言>.json` 中修改（以 `en.json` 为准），然后运行 `python tools/strings_gen.py`。不要直接修改生成的 `strings.xml`。请遵循 `tools/i18n/NOTES.md` 和 `tools/i18n/GLOSSARY.md`，术语可用 `python tools/glossary_check.py` 检查。
- **文档。** 每份文档都有英语、简体中文、繁体中文和日语四个版本。修改其中一份时，请在同一个 PR 中修改全部四份；不会写其中某种语言时，请在 PR 中说明。
- **Pull Request。** 每个 PR 只做一项改动，并说明测试方式：设备或模拟器、Android 版本和桌面。
- **许可。** HomeTint 采用 GPL-3.0-or-later，图标包模板（`iconpack/`）采用 Apache-2.0。贡献按所修改文件的许可证接受。新文件须带有与同目录文件相同的 SPDX 头。
