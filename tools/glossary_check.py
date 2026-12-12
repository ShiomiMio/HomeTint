# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
"""
Finds words the shared glossary (tools/i18n/GLOSSARY.md, "Words not to use") says to avoid, in HomeTint's text
(tools/i18n/*.json) and, with --res, in another app's Android string resources (NavTint's res folders):

    python tools/glossary_check.py
    python tools/glossary_check.py --res ../MD3ETab/app/src/main/res

Exits 1 when it finds any, printing language, key, the word and what to use instead.
"""
import argparse
import json
import os
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
I18N = os.path.join(HERE, "i18n")
GLOSSARY = os.path.join(I18N, "GLOSSARY.md")


def rules():
    """language -> [(regex, use instead)] from the glossary's "Words not to use" table."""
    text = pathlib.Path(GLOSSARY).read_text(encoding="utf-8")
    part = text.split("## Words not to use", 1)
    if len(part) < 2:
        sys.exit("GLOSSARY.md has no 'Words not to use' section")
    out = {}
    for line in part[1].splitlines():
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) < 3 or cells[0] in ("Language", "") or set(cells[0]) <= {"-"}:
            continue
        lang, pattern, instead = cells[0], cells[1].strip("`"), cells[2]
        out.setdefault(lang, []).append((re.compile(pattern), instead))
    return out


def folder_tag(folder):
    """values-zh-rCN -> zh-CN, values-in -> id, values -> en."""
    q = folder[len("values"):].lstrip("-")
    if not q:
        return "en"
    parts = q.split("-r")
    lang = "id" if parts[0] == "in" else parts[0]
    return lang + ("-" + parts[1] if len(parts) > 1 else "")


def texts_from_json():
    for name in sorted(os.listdir(I18N)):
        if not name.endswith(".json"):
            continue
        tag = name[:-5]
        d = json.loads(pathlib.Path(I18N, name).read_text(encoding="utf-8"))
        for k, v in d.get("strings", {}).items():
            yield tag, "HomeTint:" + k, v
        for k, forms in d.get("plurals", {}).items():
            for q, v in forms.items():
                yield tag, "HomeTint:%s/%s" % (k, q), v


def texts_from_res(res):
    for folder in sorted(os.listdir(res)):
        f = os.path.join(res, folder, "strings.xml")
        if not folder.startswith("values") or not os.path.isfile(f):
            continue
        tag = folder_tag(folder)
        for e in ET.parse(f).getroot():
            if e.tag == "string" and e.text:
                yield tag, "res:" + e.get("name"), e.text
            elif e.tag == "plurals":
                for item in e:
                    if item.text:
                        yield tag, "res:%s/%s" % (e.get("name"), item.get("quantity")), item.text


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--res", action="append", default=[], help="an Android res folder to check as well")
    a = ap.parse_args()
    table = rules()
    sources = [texts_from_json()] + [texts_from_res(r) for r in a.res]
    found = 0
    for src in sources:
        for tag, key, text in src:
            # (en-GB inherits the English rules.)
            for lang in {tag, tag.split("-")[0]} | ({"en"} if tag == "en-GB" else set()):
                for pattern, instead in table.get(lang, []):
                    m = pattern.search(text)
                    if m:
                        found += 1
                        print("%s %s: \"%s\" -> %s" % (tag, key, m.group(0), instead))
    print("glossary check: %d finding(s)" % found)
    sys.exit(1 if found else 0)


if __name__ == "__main__":
    main()
