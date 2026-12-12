# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
"""
Compares the UI pieces HomeTint and NavTint share (listed below; the design-sync notes in docs/design-sync/ stay local) as code, so neither drifts without the
other knowing:

    python -I tools/design_sync.py --navtint ../MD3ETab            # every shared piece: same, or how it differs
    python -I tools/design_sync.py --navtint ../MD3ETab EmptyState # one of them
    python -I tools/design_sync.py --navtint ../MD3ETab --accept   # the differences now are known and fine

Each declaration (a function, or an object with all it holds) is found by name in either app's Compose sources, then
compared with comments, imports, visibility modifiers and the two apps' own names (package, spacing tokens) taken out:
what is left is what the user sees and does. Differences looked at and kept (each app's own way of writing the same
thing) are recorded with --accept in tools/design_sync_accepted.json; a piece is reported again as soon as either app
changes it. Reads the other repository only. Exit status 1 when a piece differs in a way not accepted, or is missing.
"""
import argparse
import difflib
import hashlib
import json
import os
import pathlib
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ACCEPTED = os.path.join(HERE, "design_sync_accepted.json")
HOMETINT_UI = os.path.join(ROOT, "app", "src", "main", "java", "moe", "shiomi", "hometint", "app", "ui")
NAVTINT_UI = os.path.join("app", "src", "main", "java", "moe", "shiomi", "navtint", "ui")

# The shared pieces, by declaration name, "HomeTint name=NavTint name" where they differ (docs/design-sync/shared.md says
# what each one is). Embedding.kt is shared too but holds each app's own page rules: compared by eye.
SHARED = ["EmptyState", "ChoiceRow", "ChoiceGroup", "BackButton=LeadingButton", "listItemAlignment", "secondaryClick",
          "segmentedColors=segmentedItemColors",
          # About: the app header, the author card and its avatar, the ways to support the author.
          "AboutHeader", "AuthorCard", "LayeredAvatar", "MorphShape", "SupportSheet", "SupportItem", "ltr"]

# Each app's own names for the same thing: (pattern, replacement) applied to both sides.
NAMES = [
    (r"\bSpace\.s(\d+)\b", r"Spacing.Space\1"),
    (r"\bmoe\.shiomi\.(?:navtint|hometint)(?:\.app)?\b", "PKG"),
    (r"\b(?:NavTint|HomeTint)\b", "APP"),
]


def strip_comments(src):
    """Kotlin source without comments; string literals kept as they are."""
    out, i, n = [], 0, len(src)
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            while i < n and src[i] != "\n":
                i += 1
        elif src.startswith("/*", i):
            depth = 0
            while i < n:
                if src.startswith("/*", i):
                    depth += 1
                    i += 2
                elif src.startswith("*/", i):
                    depth -= 1
                    i += 2
                    if depth == 0:
                        break
                else:
                    i += 1
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append(src[i:j])
            i = j
        elif c == '"':
            j = i + 1
            while j < n and src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1])
            i = j + 1
        elif c == "'":
            j = i + 1
            while j < n and src[j] != "'":
                j += 2 if src[j] == "\\" else 1
            out.append(src[i:j + 1])
            i = j + 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def block_end(src, start):
    """Index just past the declaration starting at [start]: its braces matched (strings skipped), or its line."""
    i, n, depth, seen = start, len(src), 0, False
    while i < n:
        c = src[i]
        if c == '"':
            if src.startswith('"""', i):
                j = src.find('"""', i + 3)
                i = n if j < 0 else j + 3
                continue
            j = i + 1
            while j < n and src[j] != '"':
                j += 2 if src[j] == "\\" else 1
            i = j + 1
            continue
        if c == "{":
            depth += 1
            seen = True
        elif c == "}":
            depth -= 1
            if seen and depth == 0:
                return i + 1
        elif c == "\n" and not seen and depth == 0:
            # An expression body ("fun x() = …") ends at the first line that is not a continuation.
            rest = src[i + 1:]
            if not re.match(r"\s*[.?:=)+\-*/|&]", rest) and not src[start:i].rstrip().endswith(("=", "(", ",")):
                return i
        i += 1
    return n


def declarations(folder):
    """name -> normalised text of every top-level fun/val/object/class in the folder's .kt files (and its file)."""
    found = {}
    for name in sorted(os.listdir(folder)):
        if not name.endswith(".kt"):
            continue
        path = os.path.join(folder, name)
        src = strip_comments(pathlib.Path(path).read_text(encoding="utf-8"))
        for m in re.finditer(r"^(?:@[\w.]+(?:\([^)]*\))?\s+)*(?:(?:internal|private|public|inline|data|enum)\s+)*"
                             r"(?P<kw>fun|val|object|class)\s+(?:<[^>]+>\s*)?(?:[\w.]+\.)?(\w+)", src, re.M):
            # (Annotations on lines of their own come along; the end is looked for from the keyword on.)
            end = block_end(src, m.start("kw"))
            found.setdefault(m.group(2), (normalise(src[m.start():end]), name))
    return found


def normalise(text):
    """The declaration as lines that don't depend on how it is wrapped: one per brace, qualified names shortened."""
    for pattern, repl in NAMES:
        text = re.sub(pattern, repl, text)
    text = re.sub(r"\b(?:internal|private|public)\s+", "", text)
    # (androidx.compose.material3.ListItemColors and an imported ListItemColors are the same.)
    text = re.sub(r"\b(?:androidx|android|kotlin|java)\.(?:[a-z]\w*\.)+(?=[A-Z])", "", text)
    text = re.sub(r"\s+", " ", text)
    text = re.sub(r",\s*([)\]}])", r"\1", text)
    text = re.sub(r"\(\s+", "(", text)
    text = re.sub(r"\s+\)", ")", text)
    text = text.replace("{", "{\n").replace("}", "\n}\n")
    return [line.strip() for line in text.splitlines() if line.strip()]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--navtint", required=True, help="NavTint's repository (read only)")
    ap.add_argument("--accept", action="store_true", help="record the differences found now as looked at and kept")
    ap.add_argument("names", nargs="*", help="shared pieces to compare (default: all)")
    a = ap.parse_args()
    accepted = json.loads(pathlib.Path(ACCEPTED).read_text(encoding="utf-8")) if os.path.isfile(ACCEPTED) else {}
    nav = os.path.join(a.navtint, NAVTINT_UI)
    if not os.path.isdir(nav):
        sys.exit("no NavTint UI sources in %s" % nav)
    home, other = declarations(HOMETINT_UI), declarations(nav)
    differ = 0
    entries = [e for e in SHARED if a.names == [] or e.partition("=")[0] in a.names]
    for entry in entries:
        name, _, nav_name = entry.partition("=")
        h, n = home.get(name), other.get(nav_name or name)
        if n is not None and nav_name:
            # (Compared under one name.)
            n = ([re.sub(r"\b%s\b" % nav_name, name, line) for line in n[0]], n[1])
        if h is None or n is None:
            differ += 1
            print("%-18s missing in %s" % (name, "HomeTint" if h is None else "NavTint"))
            continue
        if h[0] == n[0]:
            print("%-18s same (HomeTint %s, NavTint %s)" % (name, h[1], n[1]))
            continue
        diff = list(difflib.unified_diff(n[0], h[0], "NavTint/" + n[1], "HomeTint/" + h[1], n=1, lineterm=""))
        digest = hashlib.sha256("\n".join(diff[2:]).encode("utf-8")).hexdigest()[:16]
        lines = sum(1 for d in diff if d[:1] in "+-" and d[:3] not in ("+++", "---"))
        if a.accept:
            accepted[name] = digest
        if accepted.get(name) == digest:
            print("%-18s differs as accepted (%d lines)" % (name, lines))
            continue
        differ += 1
        print("%-18s differs (%d lines)%s" % (name, lines, ", changed since accepted" if name in accepted else ""))
        for line in diff:
            print("    " + line)
    if a.accept:
        with open(ACCEPTED, "w", encoding="utf-8", newline="\n") as f:
            json.dump(dict(sorted(accepted.items())), f, indent=1)
            f.write("\n")
    print("design sync: %d of %d shared pieces need a look" % (differ, len(entries)))
    sys.exit(1 if differ else 0)


if __name__ == "__main__":
    main()
