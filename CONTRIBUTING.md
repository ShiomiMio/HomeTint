# Contributing

**English** · [简体中文](CONTRIBUTING.zh-Hans.md) · [繁體中文](CONTRIBUTING.zh-Hant.md) · [日本語](CONTRIBUTING.ja.md)

- **Discuss first.** For anything beyond a small fix, open an issue (or comment on an existing one) before writing code.
- **Building and tests.** See [README › Building](README.md#building). `./gradlew verify` (unit tests and
  Android Lint, as CI runs them) must pass, with no compiler or Lint warnings.
- **Interface.** Use the official Material 3 Expressive components as they ship (Compose Material 3), with their
  default styles. Do not add custom colours, shapes or spacing to them, and do not copy the look of other apps.
- **Text.** Change interface text only in `tools/i18n/<language>.json` (`en.json` is the source), then run
  `python tools/strings_gen.py`. Never edit the generated `strings.xml` files. Follow `tools/i18n/NOTES.md` and
  `tools/i18n/GLOSSARY.md`; `python tools/glossary_check.py` checks the glossary.
- **Documentation.** Each document exists in English, Simplified Chinese, Traditional Chinese and Japanese. A change
  to one is made to all four in the same pull request; if you can't write one of the languages, say so in the pull
  request.
- **Pull requests.** One change per pull request. State how it was tested: device or emulator, Android version and
  launcher.
- **Licence.** HomeTint is GPL-3.0-or-later; the icon pack template (`iconpack/`) is Apache-2.0. Contributions are
  accepted under the licence of the files they change. New files carry the same SPDX header as the files next to them.
