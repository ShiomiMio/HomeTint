# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
"""
Each release's short notes, written once in fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt (the
place F-Droid reads them from), made into what else shows them:

  python -I tools/release_notes.py app OUT_DIR
      OUT_DIR/<language>.md for the app's update page (https://shiomi.moe/hometint/changelog/<language>.md): a
      "## <version> (<date>)" section per release with notes, newest first.
  python -I tools/release_notes.py release VERSION
      The GitHub release's text for VERSION: the English and Simplified Chinese notes and the full changelogs.

Versions and dates come from CHANGELOG.md's headings, version codes from each version's tag (v<version>), or from
gradle.properties for the version it names. The full history stays in CHANGELOG.md and CHANGELOG.zh-Hans.md.
"""
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
METADATA = ROOT / "fastlane" / "metadata" / "android"
# The app's changelog languages (AppUpdates.CHANGELOG_LANGUAGES) and the fastlane locale each is written in.
LANGUAGES = {"en": "en-US", "zh-Hans": "zh-CN", "zh-Hant": "zh-TW", "ja": "ja-JP"}
REPO = "https://github.com/ShiomiMio/HomeTint"


def properties(text):
    return dict(re.findall(r"^\s*([\w.]+)\s*=\s*(.*?)\s*$", text, re.M))


def releases():
    """(version, date, versionCode) of each dated version in CHANGELOG.md, newest first."""
    current = properties((ROOT / "gradle.properties").read_text(encoding="utf-8"))
    out = []
    for version, date in re.findall(r"^## (\S+) \((\d{4}-\d{2}-\d{2})\)", (ROOT / "CHANGELOG.md").read_text(encoding="utf-8"), re.M):
        if version == current.get("hometint.versionName"):
            code = current["hometint.versionCode"]
        else:
            shown = subprocess.run(["git", "-C", str(ROOT), "show", f"v{version}:gradle.properties"], capture_output=True)
            if shown.returncode != 0:
                continue
            code = properties(shown.stdout.decode("utf-8")).get("hometint.versionCode")
        if code:
            out.append((version, date, int(code)))
    return out


def notes(locale, code):
    f = METADATA / locale / "changelogs" / f"{code}.txt"
    return f.read_text(encoding="utf-8").strip() if f.is_file() else None


def app(out_dir):
    out = pathlib.Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    for language, locale in LANGUAGES.items():
        parts = ["# HomeTint"]
        for version, date, code in releases():
            text = notes(locale, code)
            if text:
                parts.append(f"## {version} ({date})\n\n{text}")
        (out / f"{language}.md").write_text("\n\n".join(parts) + "\n", encoding="utf-8", newline="\n")
        print(out / f"{language}.md")


def release(version):
    found = [r for r in releases() if r[0] == version]
    if not found:
        sys.exit(f"{version}: not a dated version in CHANGELOG.md")
    code = found[0][2]
    en, zh = notes("en-US", code), notes("zh-CN", code)
    if not en or not zh:
        sys.exit(f"{version}: no notes in fastlane/metadata/android/{{en-US,zh-CN}}/changelogs/{code}.txt")
    print(f"{en}\n\n{zh}\n\nFull changelog: {REPO}/blob/main/CHANGELOG.md\n完整更新日志：{REPO}/blob/main/CHANGELOG.zh-Hans.md")


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "app":
        app(sys.argv[2])
    elif len(sys.argv) == 3 and sys.argv[1] == "release":
        release(sys.argv[2])
    else:
        sys.exit(__doc__)
