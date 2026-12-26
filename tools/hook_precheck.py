# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
"""
Checks HomeTint's hook targets against a launcher APK before the launcher is restarted with a new build or after the
launcher updated: `python -I tools/hook_precheck.py <launcher.apk> [--launcher coloros|pixel|oneui|vivo|auto]`.

The targets (every class, method and field the code in app/src/main/java/moe/shiomi/hometint/hook looks up, required
or optional, with the alternatives the code tries in order) are in tools/hook_targets.json. The APK's dex files are
unpacked into a temporary directory outside the project and read with the SDK's dexdump; each target is reported as

  OK         found, and a hook target can be hooked
  ABSTRACT   the method the code would hook is abstract (or an interface method without a body): LSPosed refuses it
  MISSING    a required target is not in this launcher: the module would not start
  missing-optional  the code skips this one and logs it (expected on some launchers)
  n/a        not used on this launcher (another launcher profile)

Exit status: 0 when every required target resolves and nothing the code would hook is abstract; 1 otherwise (also when
an optional target's candidates are all abstract: the hook would be left out silently); 2 when the check couldn't run.
Python 3 standard library only; dexdump comes from --dexdump, $DEXDUMP, or the newest build-tools in the Android SDK.
`--dump <class>` prints what this launcher declares in a class (and its superclasses), for updating the targets.
"""
import argparse
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_TARGETS = os.path.join(HERE, "hook_targets.json")
# The repository root: the temporary directory must not end up inside it.
REPO = os.path.dirname(HERE)

ACC_PUBLIC, ACC_PRIVATE, ACC_PROTECTED, ACC_STATIC, ACC_FINAL = 0x1, 0x2, 0x4, 0x8, 0x10
ACC_BRIDGE, ACC_NATIVE, ACC_INTERFACE, ACC_ABSTRACT, ACC_SYNTHETIC = 0x40, 0x100, 0x200, 0x400, 0x1000
MAX_DEX_BYTES = 512 << 20

PRIMITIVES = {"void": "V", "boolean": "Z", "byte": "B", "char": "C", "short": "S", "int": "I", "long": "J",
              "float": "F", "double": "D"}
PRIMITIVE_NAMES = {v: k for k, v in PRIMITIVES.items()}


# ---------------------------------------------------------------------------------------------------------- types

def descriptor(name):
    """Dex descriptor for a Java name ("int", "java.lang.String[]", "a.B$C") or a descriptor given as is."""
    name = name.strip()
    dims = 0
    while name.endswith("[]"):
        dims += 1
        name = name[:-2].strip()
    if name in PRIMITIVES:
        d = PRIMITIVES[name]
    elif name.startswith("[") or (name.startswith("L") and name.endswith(";")) or (len(name) == 1 and name in PRIMITIVE_NAMES):
        d = name
    else:
        d = "L" + name.replace(".", "/") + ";"
    return "[" * dims + d


def split_params(desc):
    """'ILjava/lang/String;[B' -> ['I', 'Ljava/lang/String;', '[B']."""
    out, i = [], 0
    while i < len(desc):
        j = i
        while desc[j] == "[":
            j += 1
        if desc[j] == "L":
            j = desc.index(";", j)
        out.append(desc[i:j + 1])
        i = j + 1
    return out


def java_name(desc, short=True):
    """Readable name for a descriptor; launcher classes keep their package, framework ones lose it when short."""
    dims = 0
    while desc.startswith("["):
        dims += 1
        desc = desc[1:]
    if desc in PRIMITIVE_NAMES:
        n = PRIMITIVE_NAMES[desc]
    else:
        n = desc[1:-1].replace("/", ".")
        if short and n.startswith(("java.", "android.")):
            n = n.rsplit(".", 1)[-1]
    return n + "[]" * dims


def proto_params(proto):
    return proto[1:proto.index(")")]


def signature(cls, name, params_desc):
    return "%s.%s(%s)" % (java_name(cls), name, ", ".join(java_name(p) for p in split_params(params_desc)))


def flags_text(access, method=True):
    names = []
    for bit, n in ((ACC_PUBLIC, "public"), (ACC_PRIVATE, "private"), (ACC_PROTECTED, "protected"),
                   (ACC_STATIC, "static"), (ACC_FINAL, "final"), (ACC_ABSTRACT, "abstract"), (ACC_NATIVE, "native"),
                   (ACC_SYNTHETIC, "synthetic")):
        if access & bit:
            names.append(n)
    if method and access & ACC_BRIDGE:
        names.append("bridge")
    return " ".join(names) or "package-private"


# ---------------------------------------------------------------------------------------------------- dex reading

class DexClass:
    __slots__ = ("desc", "access", "superclass", "interfaces", "fields", "methods", "dex")

    def __init__(self, desc, dex):
        self.desc = desc
        self.access = 0
        self.superclass = None
        self.interfaces = []
        # name -> [(type, access, static)]
        self.fields = {}
        # (name, proto, access, direct) in declaration order: direct methods first, then virtual ones (as ART lists them)
        self.methods = []
        self.dex = dex


RE_DESC = re.compile(r"^  Class descriptor  : '(.*)'$")
RE_ACCESS = re.compile(r"^  Access flags      : 0x([0-9a-fA-F]+)")
RE_SUPER = re.compile(r"^  Superclass        : '(.*)'$")
RE_IFACE = re.compile(r"^    #\d+\s*: '(.*)'$")
RE_NAME = re.compile(r"^      name          : '(.*)'$")
RE_TYPE = re.compile(r"^      type          : '(.*)'$")
RE_MACCESS = re.compile(r"^      access        : 0x([0-9a-fA-F]+)")
SECTIONS = {"  Interfaces        -": "iface", "  Static fields     -": "sfield", "  Instance fields   -": "ifield",
            "  Direct methods    -": "dmethod", "  Virtual methods   -": "vmethod"}


def read_dex(dexdump, path, classes, err_path):
    """Adds the classes in one dex file (dexdump's plain layout without debug info) to classes; first one wins."""
    dex = os.path.basename(path)
    with open(err_path, "wb") as err:
        p = subprocess.Popen([dexdump, "-n", path], stdout=subprocess.PIPE, stderr=err)
    cur, section, name, typ = None, None, None, None
    for raw in p.stdout:
        line = raw.decode("utf-8", "replace").rstrip("\r\n")
        if line.startswith("       ") or not line:
            continue
        if line.startswith("Class #"):
            cur, section = None, None
            continue
        if line.startswith("  "):
            if not line.startswith("    "):
                m = RE_DESC.match(line)
                if m:
                    cur = DexClass(m.group(1), dex)
                    section = None
                    if m.group(1) not in classes:
                        classes[m.group(1)] = cur
                    continue
                if cur is None:
                    continue
                if line in SECTIONS:
                    section = SECTIONS[line]
                    continue
                m = RE_ACCESS.match(line)
                if m:
                    cur.access = int(m.group(1), 16)
                    continue
                m = RE_SUPER.match(line)
                if m:
                    cur.superclass = m.group(1)
                    continue
                if line.startswith("  source_file_idx"):
                    section = None
                continue
            if cur is None:
                continue
            if section == "iface":
                m = RE_IFACE.match(line)
                if m:
                    cur.interfaces.append(m.group(1))
                continue
            m = RE_NAME.match(line)
            if m:
                name, typ = m.group(1), None
                continue
            m = RE_TYPE.match(line)
            if m:
                typ = m.group(1)
                continue
            m = RE_MACCESS.match(line)
            if m and name is not None and typ is not None:
                access = int(m.group(1), 16)
                if section in ("sfield", "ifield"):
                    cur.fields.setdefault(name, []).append((typ, access, section == "sfield"))
                elif section in ("dmethod", "vmethod"):
                    cur.methods.append((name, typ, access, section == "dmethod"))
                name, typ = None, None
    p.stdout.close()
    if p.wait() != 0:
        with open(err_path, "rb") as f:
            tail = f.read()[-2000:].decode("utf-8", "replace")
        raise RuntimeError("dexdump failed on %s (exit %d):\n%s" % (dex, p.returncode, tail))


def dex_names(zf):
    """classes.dex, classes2.dex, ... in the order the class loader reads them."""
    names = [n for n in zf.namelist() if re.fullmatch(r"classes(\d*)\.dex", n)]
    return sorted(names, key=lambda n: int(re.fullmatch(r"classes(\d*)\.dex", n).group(1) or "1"))


def find_dexdump(given):
    if given:
        return given
    if os.environ.get("DEXDUMP"):
        return os.environ["DEXDUMP"]
    exe = "dexdump.exe" if os.name == "nt" else "dexdump"
    roots = [os.environ.get(k) for k in ("ANDROID_HOME", "ANDROID_SDK_ROOT")]
    if os.environ.get("LOCALAPPDATA"):
        roots.append(os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk"))
    home = os.path.expanduser("~")
    roots += [os.path.join(home, "Android", "Sdk"), os.path.join(home, "Library", "Android", "sdk")]
    for root in roots:
        bt = os.path.join(root, "build-tools") if root else None
        if not bt or not os.path.isdir(bt):
            continue

        def version(v):
            return [int(x) if x.isdigit() else -1 for x in re.split(r"[.-]", v)]

        for v in sorted(os.listdir(bt), key=version, reverse=True):
            path = os.path.join(bt, v, exe)
            if os.path.isfile(path):
                return path
    return shutil.which("dexdump")


# ---------------------------------------------------------------------------------- package name (binary manifest)

def manifest_package(zf):
    """The package attribute of the APK's binary AndroidManifest.xml, or None."""
    try:
        data = zf.read("AndroidManifest.xml")
    except KeyError:
        return None
    try:
        strings = []
        pos = struct.unpack_from("<H", data, 2)[0]
        while pos + 8 <= len(data):
            ctype, hsize, csize = struct.unpack_from("<HHI", data, pos)
            if csize < 8:
                return None
            if ctype == 0x0001:
                count, _, flags, start, _ = struct.unpack_from("<IIIII", data, pos + 8)
                utf8 = bool(flags & 0x100)
                offsets = struct.unpack_from("<%dI" % count, data, pos + hsize)
                for off in offsets:
                    s = pos + start + off
                    if utf8:
                        n = data[s]
                        s += 2 if n & 0x80 else 1
                        n = data[s]
                        if n & 0x80:
                            n = ((n & 0x7F) << 8) | data[s + 1]
                            s += 2
                        else:
                            s += 1
                        strings.append(data[s:s + n].decode("utf-8", "replace"))
                    else:
                        n = struct.unpack_from("<H", data, s)[0]
                        s += 2
                        if n & 0x8000:
                            n = ((n & 0x7FFF) << 16) | struct.unpack_from("<H", data, s)[0]
                            s += 2
                        strings.append(data[s:s + 2 * n].decode("utf-16-le", "replace"))
            elif ctype == 0x0102:
                ext = pos + hsize
                _, name, astart, asize, acount = struct.unpack_from("<IIHHH", data, ext)
                if strings[name] == "manifest":
                    for i in range(acount):
                        a = ext + astart + i * asize
                        _, aname, raw = struct.unpack_from("<IIi", data, a)
                        if strings[aname] == "package" and raw >= 0:
                            return strings[raw]
                    return None
            pos += csize
    except (struct.error, IndexError, ValueError):
        return None
    return None


# ----------------------------------------------------------------------------------------------------- resolution

class Index:
    def __init__(self, classes):
        self.classes = classes
        self._by_simple = None
        self._by_sig = None

    def get(self, desc):
        return self.classes.get(desc)

    def chain(self, desc):
        """The class and its superclasses that are in the APK; plus the first one outside it (or None)."""
        out, seen = [], set()
        while desc and desc not in seen:
            seen.add(desc)
            c = self.classes.get(desc)
            if c is None:
                return out, desc
            out.append(c)
            desc = c.superclass
        return out, None

    def classes_named(self, desc):
        """Other classes with the same simple name (where a class might have moved)."""
        if self._by_simple is None:
            self._by_simple = {}
            for d in self.classes:
                self._by_simple.setdefault(simple(d), []).append(d)
        return [d for d in self._by_simple.get(simple(desc), []) if d != desc]

    def declarers(self, name, params_desc):
        """Classes declaring a method with this name and these parameters."""
        if self._by_sig is None:
            self._by_sig = {}
            for d, c in self.classes.items():
                for (n, proto, _, _) in c.methods:
                    self._by_sig.setdefault((n, proto_params(proto)), []).append(d)
        return self._by_sig.get((name, params_desc), [])


def simple(desc):
    n = desc[1:-1]
    n = n.rsplit("/", 1)[-1]
    return n.rsplit("$", 1)[-1]


def reflect_pick(matches):
    """
    The one ART's Class.getDeclaredMethod returns among same-name, same-parameter methods (a bridge and the real one
    differ in return type): a non-synthetic virtual method first, then any virtual one, then direct ones.
    """
    for want in ((False, False), (False, True), (True, False), (True, True)):
        for m in matches:
            if m[3] == want[0] and bool(m[2] & ACC_SYNTHETIC) == want[1]:
                return m
    return None


class Resolved:
    """What one candidate came to: found (with its class and member), or why not."""

    def __init__(self, ok, text, owner=None, member=None, note=None):
        self.ok = ok
        self.text = text
        self.owner = owner
        self.member = member
        self.note = note


def resolve_class(index, spec):
    """
    A class spec: a name; a list of specs (the first one the launcher has, as the code's Ref.find chains do); or
    {"return_of": {class, name, params}} / {"type_of_field": {class, name}}: the class of the object the code gets from
    that method or field (its declared type). Returns (descriptor or None, text).
    """
    if isinstance(spec, str):
        d = descriptor(spec)
        return (d, java_name(d)) if index.get(d) else (None, "class %s missing" % java_name(d))
    if isinstance(spec, list):
        tried = []
        for s in spec:
            d, text = resolve_class(index, s)
            if d:
                return d, text
            tried.append(text)
        return None, "; ".join(tried)
    if isinstance(spec, dict) and ("return_of" in spec or "type_of_field" in spec):
        r = spec.get("return_of") or spec["type_of_field"]
        owner, text = resolve_class(index, r["class"])
        if not owner:
            return None, text
        if "return_of" in spec:
            m = find_method(index, owner, r["name"], r.get("params", []), "inherited")
            if not m.ok:
                return None, m.text
            d, text = m.member[1][m.member[1].index(")") + 1:], "return type of " + m.text
        else:
            f = find_field(index, owner, r["name"], "inherited")
            if not f.ok:
                return None, f.text
            d, text = f.member[0], "type of " + f.text
        if not index.get(d):
            return None, "%s: %s isn't a class in the APK" % (text, java_name(d, False))
        return d, "%s (%s)" % (java_name(d), text)
    raise ValueError("bad class spec: %r" % (spec,))


def find_method(index, owner, name, params, lookup):
    """
    One method the way the code looks it up: "declared" (Ref.declared, getDeclaredMethod on exactly that class),
    "firstParam" (Ref.firstParam: the first declared method of that name whose first parameter is params[0]),
    "inherited" (Ref.method: the class, then its superclasses) or "public" (getMethod: public, also interfaces).
    """
    pdesc = "".join(descriptor(p) for p in params)
    c = index.get(owner)
    if lookup == "firstParam":
        first = descriptor(params[0])
        hits = [m for m in c.methods if m[0] == name and split_params(proto_params(m[1]))[:1] == [first]]
        if not hits:
            return Resolved(False, "%s.%s(%s, ...) not declared" % (java_name(owner), name, java_name(first)),
                            note=elsewhere(index, owner, name, None))
        m = hits[0]
        note = None
        if len(hits) > 1:
            note = "%d overloads match; the code takes the first one ART lists: %s" % (
                len(hits), ", ".join(signature(owner, name, proto_params(h[1])) for h in hits))
        return Resolved(True, signature(owner, name, proto_params(m[1])), owner, m, note)
    if lookup == "declared":
        m = reflect_pick([m for m in c.methods if m[0] == name and proto_params(m[1]) == pdesc])
        if m:
            return Resolved(True, signature(owner, name, pdesc), owner, m)
        return Resolved(False, "%s not declared" % signature(owner, name, pdesc),
                        note=elsewhere(index, owner, name, pdesc))
    if lookup in ("inherited", "public"):
        chain, outside = index.chain(owner)
        for k in chain:
            m = reflect_pick([m for m in k.methods if m[0] == name and proto_params(m[1]) == pdesc
                              and (lookup != "public" or m[2] & ACC_PUBLIC)])
            if m:
                where = "" if k.desc == owner else " (in %s)" % java_name(k.desc)
                return Resolved(True, signature(owner, name, pdesc) + where, k.desc, m)
        if lookup == "public":
            for k in chain:
                for iface in all_interfaces(index, k.desc):
                    ic = index.get(iface)
                    m = reflect_pick([m for m in ic.methods if m[0] == name and proto_params(m[1]) == pdesc
                                      and m[2] & ACC_PUBLIC]) if ic else None
                    if m:
                        return Resolved(True, signature(owner, name, pdesc) + " (interface %s)" % java_name(iface),
                                        iface, m)
        note = outside_note(outside) or elsewhere(index, owner, name, pdesc)
        return Resolved(False, "%s not in the class or its superclasses" % signature(owner, name, pdesc), note=note)
    raise ValueError("bad lookup %r" % lookup)


def outside_note(outside):
    if outside and outside != "Ljava/lang/Object;":
        return "superclass %s is outside the APK (not checked)" % java_name(outside, False)
    return None


def all_interfaces(index, desc, seen=None):
    seen = set() if seen is None else seen
    c = index.get(desc)
    if c is None:
        return []
    out = []
    for i in c.interfaces:
        if i not in seen:
            seen.add(i)
            out.append(i)
            out += all_interfaces(index, i, seen)
    return out


def elsewhere(index, owner, name, pdesc):
    """Where a method the code expected on owner is declared instead (a superclass, or other classes)."""
    chain, _ = index.chain(owner)
    if pdesc is not None:
        for k in chain[1:]:
            if any(m[0] == name and proto_params(m[1]) == pdesc for m in k.methods):
                return "declared in superclass %s: a lookup of what %s itself declares doesn't find it" % (
                    java_name(k.desc), java_name(owner))
        others = [d for d in index.declarers(name, pdesc) if d != owner]
        if others:
            shown = ", ".join(java_name(d) for d in others[:4])
            return "declared in: " + shown + (" (+%d more)" % (len(others) - 4) if len(others) > 4 else "")
    same = sorted({signature(k.desc, m[0], proto_params(m[1])) for k in chain for m in k.methods if m[0] == name})
    if same:
        return "with that name: " + ", ".join(same[:4]) + (" (+%d more)" % (len(same) - 4) if len(same) > 4 else "")
    return None


def find_field(index, owner, name, lookup):
    """A field the way Ref.get/set look it up ("inherited": the class, then superclasses) or getDeclaredField."""
    full, outside = index.chain(owner)
    chain = full[:1] if lookup == "declared" else full
    for c in chain:
        if name in c.fields:
            typ, access, static = c.fields[name][0]
            where = "" if c.desc == owner else " (in %s)" % java_name(c.desc)
            return Resolved(True, "%s.%s : %s%s" % (java_name(owner), name, java_name(typ), where), c.desc,
                            (typ, access, static))
    note = None
    if lookup == "declared":
        for c in full[1:]:
            if name in c.fields:
                note = "declared in superclass %s; getDeclaredField on %s doesn't find it" % (
                    java_name(c.desc), java_name(owner))
    else:
        note = outside_note(outside)
    return Resolved(False, "%s.%s missing" % (java_name(owner), name), note=note)


# ------------------------------------------------------------------------------------------------------ checking

DEFAULT_LOOKUP = {"hook": "declared", "call": "inherited", "field": "inherited", "constructor": "declared"}


class Outcome:
    def __init__(self, target, status, lines, notes):
        self.target = target
        self.status = status  # OK | ABSTRACT | MISSING | missing-optional | framework | n/a
        self.lines = lines
        self.notes = notes


def is_abstract(member):
    """Abstract (interface methods without a body included: dex marks them abstract too)."""
    return bool(member[2] & ACC_ABSTRACT)


def resolve_candidate(index, target, cand):
    """(kind, Resolved) for one candidate; a candidate may name its own kind and lookup (a field or a getter)."""
    kind = cand.get("kind", target["kind"])
    lookup = cand.get("lookup", target.get("lookup", DEFAULT_LOOKUP.get(kind)))
    owner, text = resolve_class(index, cand["class"])
    if not owner:
        return kind, Resolved(False, text)
    if kind == "class":
        return kind, Resolved(True, text, owner)
    if kind == "field":
        return kind, find_field(index, owner, cand["name"], lookup)
    if kind == "constructor":
        return kind, find_method(index, owner, "<init>", cand.get("params", []), "declared")
    return kind, find_method(index, owner, cand["name"], cand.get("params", []), lookup)


def check(index, target, profile):
    if profile not in target["launchers"]:
        return Outcome(target, "n/a", [], [])
    if target.get("framework"):
        return Outcome(target, "framework", [target["what"]], [])
    pick = target.get("pick", "first")
    required = target.get("required", False)
    results = [resolve_candidate(index, target, c) for c in target["candidates"]]
    found = [(i, k, r) for i, (k, r) in enumerate(results) if r.ok]
    notes, lines = [], []
    n = len(results)

    def label(i):
        return "  [candidate %d of %d]" % (i + 1, n) if n > 1 else ""

    chosen = found[:1] if pick == "first" else found
    if not chosen:
        for i, (k, r) in enumerate(results):
            lines.append("- " + r.text)
            if r.note:
                lines.append("    " + r.note)
        return Outcome(target, "MISSING" if required else "missing-optional", lines, notes)
    abstract = []
    for i, kind, r in chosen:
        cand = target["candidates"][i]
        extra = ""
        if kind in ("hook", "call", "constructor"):
            extra = "  " + flags_text(r.member[2])
            if kind == "hook" and is_abstract(r.member):
                abstract.append(r)
                extra += "  <- ABSTRACT"
            if kind == "call" and is_abstract(r.member):
                notes.append("abstract in %s: called on the launcher's object, so the body of its class runs"
                             % java_name(r.owner))
        elif kind == "field":
            typ, access, static = r.member
            extra = "  " + flags_text(access, method=False)
            want = cand.get("type", target.get("type"))
            if want and descriptor(want) != typ:
                notes.append("%s: the code expects %s" % (r.text, java_name(descriptor(want))))
            static_wanted = cand.get("static", target.get("static", False))
            if bool(static) != bool(static_wanted):
                notes.append("%s is %s, the code expects %s" % (r.text, "static" if static else "an instance field",
                                                                "a static one" if static_wanted else "an instance field"))
            if cand.get("write", target.get("write")) and access & ACC_FINAL:
                notes.append("%s is final: the code writes it by reflection (ART allows that today)" % r.text)
        lines.append(r.text + extra + label(i))
        if r.note:
            notes.append(r.note)
    if pick == "first":
        i0 = chosen[0][0]
        if abstract:
            for i, kind, r in found:
                if i > i0 and not (kind == "hook" and is_abstract(r.member)):
                    notes.append("candidate %d (%s) would do, but the code stops at the first one the launcher has"
                                 % (i + 1, r.text))
    else:
        for i, (k, r) in enumerate(results):
            if not r.ok:
                lines.append("- " + r.text + label(i))
    if abstract:
        refused = target.get("abstract", "refused") == "refused"
        if pick == "each" and refused and len(abstract) < len(chosen):
            notes.append("the code leaves the abstract one(s) out and hooks the rest")
            return Outcome(target, "OK", lines, notes)
        if refused:
            notes.append("an abstract method can't be hooked; the code leaves it out" +
                         (" although it is required: the module would run without this hook" if required else ""))
        else:
            notes.append("an abstract method can't be hooked; this code hands it to LSPosed, so the install fails")
        return Outcome(target, "ABSTRACT", lines, notes)
    return Outcome(target, "OK", lines, notes)


# ---------------------------------------------------------------------------------------------------------- main

def dump_class(index, name):
    d = descriptor(name)
    chain, outside = index.chain(d)
    if not chain:
        print("%s: not in this APK" % java_name(d, False))
        others = index.classes_named(d)
        if others:
            print("  same simple name: " + ", ".join(java_name(o, False) for o in others[:10]))
        return
    for c in chain:
        kind = "interface" if c.access & ACC_INTERFACE else "class"
        print("%s %s %s (%s)" % (flags_text(c.access & ~ACC_INTERFACE, method=False), kind, java_name(c.desc, False), c.dex))
        if c.interfaces:
            print("  implements " + ", ".join(java_name(i, False) for i in c.interfaces))
        for fname, entries in sorted(c.fields.items()):
            for typ, access, static in entries:
                print("  field  %-28s %s  [%s]" % (fname, java_name(typ, False), flags_text(access, method=False)))
        for (mname, proto, access, _) in c.methods:
            ret = proto[proto.index(")") + 1:]
            print("  method %s(%s) %s  [%s]" % (mname, ", ".join(java_name(p, False) for p in split_params(proto_params(proto))),
                                              java_name(ret, False), flags_text(access)))
    if outside:
        print("(superclass %s is outside the APK)" % java_name(outside, False))


def main(argv):
    ap = argparse.ArgumentParser(description="Checks HomeTint's hook targets against a launcher APK.")
    ap.add_argument("apk", help="the launcher APK (adb shell pm path <package>, then adb pull)")
    ap.add_argument("--launcher", default="auto",
                    help="launcher profile from hook_targets.json (coloros, pixel, oneui, vivo; 'colors' = coloros) or auto (by the "
                         "APK's package name)")
    ap.add_argument("--targets", default=DEFAULT_TARGETS, help="targets file (default: tools/hook_targets.json)")
    ap.add_argument("--dexdump", help="dexdump binary (default: $DEXDUMP, else the newest SDK build-tools)")
    ap.add_argument("--dump", action="append", metavar="CLASS", help="print a class's members and stop (repeatable)")
    ap.add_argument("--quiet", action="store_true", help="print only problems and the result")
    args = ap.parse_args(argv)

    with open(args.targets, encoding="utf-8") as f:
        spec = json.load(f)
    profiles = spec["launchers"]
    aliases = {a: p for p, v in profiles.items() for a in v.get("aliases", [])}

    dexdump = find_dexdump(args.dexdump)
    if not dexdump or not os.path.isfile(dexdump):
        print("dexdump not found: pass --dexdump or set DEXDUMP (it is in the SDK's build-tools)", file=sys.stderr)
        return 2
    try:
        zf = zipfile.ZipFile(args.apk)
    except (OSError, zipfile.BadZipFile) as e:
        print("can't open %s: %s" % (args.apk, e), file=sys.stderr)
        return 2
    with zf:
        package = manifest_package(zf)
        names = dex_names(zf)
        if not names:
            print("%s has no classes*.dex (a system build may keep its code only in oat/*.vdex next to the APK)"
                  % args.apk, file=sys.stderr)
            return 2
        tmp = tempfile.mkdtemp(prefix="hometint_precheck_")
        if os.path.normcase(os.path.abspath(tmp)).startswith(os.path.normcase(os.path.abspath(REPO)) + os.sep):
            shutil.rmtree(tmp, ignore_errors=True)
            print("the temporary directory would be inside the project (%s): set TMP/TMPDIR elsewhere" % tmp,
                  file=sys.stderr)
            return 2
        classes = {}
        try:
            for n in names:
                info = zf.getinfo(n)
                if info.file_size > MAX_DEX_BYTES:
                    raise RuntimeError("%s is %d bytes, more than a dex file should be" % (n, info.file_size))
                out = os.path.join(tmp, n)
                with zf.open(info) as src, open(out, "wb") as dst:
                    shutil.copyfileobj(src, dst, 1 << 20)
                read_dex(dexdump, out, classes, os.path.join(tmp, n + ".err"))
        except (RuntimeError, OSError, zipfile.BadZipFile) as e:
            print(str(e), file=sys.stderr)
            return 2
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
    index = Index(classes)

    if args.dump:
        for c in args.dump:
            dump_class(index, c)
        return 0

    by_package = {pkg: p for p, v in profiles.items() for pkg in v.get("packages", [])}
    if args.launcher == "auto":
        profile = by_package.get(package)
        if profile is None:
            print("package %s isn't one HomeTint hooks (%s): pass --launcher %s" % (
                package, ", ".join(sorted(by_package)), "|".join(profiles)), file=sys.stderr)
            return 2
    else:
        profile = aliases.get(args.launcher, args.launcher)
        if profile not in profiles:
            print("unknown launcher profile %r (%s)" % (args.launcher, ", ".join(profiles)), file=sys.stderr)
            return 2

    print("HomeTint hook precheck: %s" % os.path.basename(args.apk))
    print("  package %s, profile %s (%s)" % (package, profile, profiles[profile].get("code", "")))
    if package and by_package.get(package, profile) != profile:
        print("  note: the module uses profile %s for this package" % by_package[package])
    print("  %d dex file(s), %d classes, dexdump %s" % (len(names), len(classes), dexdump))
    print()

    outcomes = [check(index, t, profile) for t in spec["targets"]]
    counts = {}
    width = max(len(o.target["id"]) for o in outcomes)
    for o in outcomes:
        counts[o.status] = counts.get(o.status, 0) + 1
        if o.status in ("n/a", "framework"):
            continue
        if args.quiet and o.status == "OK":
            continue
        tag = "req" if o.target.get("required") else "opt"
        head = "%-16s %s %-*s" % (o.status, tag, width, o.target["id"])
        first = o.lines[0] if o.lines else ""
        print("%s  %s" % (head, first))
        pad = " " * (len(head) + 2)
        for line in o.lines[1:]:
            print(pad + line)
        for note in o.notes:
            print(pad + "note: " + note)
        if o.status != "OK" and o.target.get("note"):
            print(pad + "why: " + o.target["note"])
    framework = [o for o in outcomes if o.status == "framework" and profile in o.target.get("launchers", [profile])]
    if framework and not args.quiet:
        print()
        print("not checked here (framework, not in the launcher APK): " + "; ".join(o.lines[0] for o in framework))

    failed = counts.get("MISSING", 0) + counts.get("ABSTRACT", 0)
    print()
    summary = ", ".join("%d %s" % (counts[k], k) for k in ("OK", "missing-optional", "MISSING", "ABSTRACT") if counts.get(k))
    print("%s: %s (%d not for this launcher)" % ("FAIL" if failed else "PASS", summary, counts.get("n/a", 0)))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
