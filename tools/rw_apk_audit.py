#!/usr/bin/env python3
"""Audit the game-code content inside a Rusted Warfare APK against rw_codes.tsv.

Reads (without extracting to disk) the built-in unit/template/mod-info files
from `assets/units/` and `assets/builtin_mods/`, parses their sections, keys,
macros and comment sections, and resolves every key with the same
section-aware rules as the app's RwValidator (including old-style action_N_* /
canBuild_N_* / animation_TYPE_* keys, placeholders and optional effect index).

Usage:
  python tools/rw_apk_audit.py <RustedWarfare.apk> [--tsv path/to/rw_codes.tsv]

Exits 0 when every official section/key is covered by the table, 1 otherwise.
"""
import argparse
import re
import sys
import zipfile
from collections import Counter

SECTION_RE = re.compile(r"^\s*\[([^\[\]]*)]\s*$")
TRIPLE = '"""'


def clean_tsv_cell(v):
    return re.sub(r"\s+", " ", v or "").strip()


class Table:
    def __init__(self, tsv_path):
        self.sections = []
        self.section_regex = []
        self.keys = []            # (code_lower, scope, type, code_original)
        self.exact = {}           # code_lower -> [entry]
        self.templates = []       # (regex, entry)
        with open(tsv_path, encoding="utf-8") as fh:
            for line in fh:
                line = line.rstrip("\n")
                if not line:
                    continue
                c = line.split("\t")
                if len(c) < 7:
                    continue
                kind, code, _insert, _cursor, _trans, typ, _desc = c[:7]
                scope = c[7].strip() if len(c) > 7 else ""
                if kind == "s":
                    inner = code[1:-1] if code.startswith("[") and code.endswith("]") else code
                    self.sections.append(inner)
                    self.section_regex.append(self.template_regex(inner))
                elif kind == "k":
                    entry = (code.lower(), scope, typ, code)
                    self.keys.append(entry)
                    self.exact.setdefault(code.lower(), []).append(entry)
                    if ("[" in code) or ("#" in code) or ("NAME" in code.upper()) or ("TYPE" in code.upper()) or ("_name" in code):
                        self.templates.append((self.template_regex(code, key_template=True), entry))

    @staticmethod
    def template_regex(template, key_template=False):
        # `effect#_[time]（#处可以为空）` -> the index is optional.
        optional_hash = key_template and template.lower().startswith("effect#_")
        sb = ["^"]
        i = 0
        n = len(template)
        while i < n:
            c = template[i]
            if c == "[":
                j = template.find("]", i + 1)
                if j > i:
                    sb.append(".*")
                    i = j + 1
                    continue
            if c == "#":
                sb.append(r"\d*" if optional_hash else r"\d+")
                i += 1
                continue
            if template[i:i + 4].upper() == "NAME":
                sb.append(".*")
                i += 4
                continue
            if template[i:i + 4].upper() == "TYPE":
                sb.append(".*")
                i += 4
                continue
            if template[i:i + 4].upper() == "NAME" and (i == 0 or template[i - 1] == "_"):
                sb.append(".*")
                i += 4
                continue
            if key_template and template[i:i + 4].lower() == "name" and (i == 0 or template[i - 1] == "_"):
                sb.append(".*")
                i += 4
                continue
            sb.append(re.escape(c))
            i += 1
        sb.append("$")
        return re.compile("".join(sb), re.I)

    def scope_matches(self, scope, section):
        for part in scope.split("|"):
            p = part.strip()
            if p and self.template_regex(p).match(section):
                return True
        return False

    def has_section(self, inner):
        return any(rx.match(inner) for rx in self.section_regex)

    def lookup_key(self, key, section):
        k = key.lower()
        exact = self.exact.get(k)
        if exact:
            for e in exact:
                if e[1] and self.scope_matches(e[1], section):
                    return e
            for e in exact:
                if not e[1]:
                    return e
            return exact[0]
        for rx, e in self.templates:
            if e[1] and self.scope_matches(e[1], section) and rx.match(k):
                return e
        for rx, e in self.templates:
            if rx.match(k):
                return e
        return None


def iter_code_files(apk_path):
    with zipfile.ZipFile(apk_path) as zf:
        for info in sorted(zf.infolist(), key=lambda i: i.filename):
            name = info.filename
            if info.is_dir():
                continue
            low = name.lower()
            if low.startswith("assets/units/") and low.endswith((".ini", ".template", ".txt")):
                yield name, zf.read(info)
            elif low.startswith("assets/builtin_mods/") and (
                low.endswith(".ini") or low.endswith(".template") or low.endswith("/mod-info.txt")
            ):
                yield name, zf.read(info)


def analyze(apk_path, tsv_path):
    table = Table(tsv_path)
    files = 0
    lines = 0
    section_occ = Counter()
    key_occ = Counter()
    unknown_sections = Counter()
    unknown_keys = Counter()
    comment_sections = 0
    macros = 0
    global_macros = 0
    copy_directives = 0
    legacy_keys = 0
    triple_files = 0
    macro_refs = 0
    empty_values = Counter()

    legacy_actions = re.compile(r"^action_\d+_.+", re.I)
    legacy_canbuild = re.compile(r"^canBuild_\d+_.+", re.I)
    legacy_anim = re.compile(r"^animation_.+_.+", re.I)

    for path, raw in iter_code_files(apk_path):
        if path.lower().endswith("do_not_put_your_modded_units_here.txt"):
            continue
        try:
            text = raw.decode("utf-8-sig")
        except UnicodeDecodeError:
            text = raw.decode("utf-8", "replace")
        if path.lower().endswith(".txt") and not path.lower().endswith("mod-info.txt"):
            # Only validate regular .txt files when they contain a known section.
            has_known = any(
                (m := SECTION_RE.match(line.strip())) and table.has_section(m.group(1).strip())
                for line in text.splitlines()
            )
            if not has_known:
                continue
        files += 1
        if TRIPLE in text:
            triple_files += 1
        section = ""
        in_comment = False
        in_triple = False
        for line in text.splitlines():
            lines += 1
            t = line.strip()
            if in_triple:
                if TRIPLE in t:
                    in_triple = False
                continue
            if t.startswith(TRIPLE):
                if TRIPLE not in t[3:]:
                    in_triple = True
                continue
            if t.startswith("["):
                m = SECTION_RE.match(t)
                if m:
                    inner = m.group(1).strip()
                    section = inner
                    in_comment = inner.lower().startswith("comment_")
                    section_occ[inner] += 1
                    if not table.has_section(inner):
                        unknown_sections[inner] += 1
                    if in_comment:
                        comment_sections += 1
                continue
            if in_comment or not t or t.startswith(("#", ";", "//")):
                continue
            if t.startswith("@define"):
                macros += 1
                continue
            if t.startswith("@global"):
                macros += 1
                global_macros += 1
                continue
            if t.startswith("@copyFrom"):
                copy_directives += 1
            if "$" in t:
                macro_refs += len(re.findall(r"\$\{", t))
            if ":" not in line:
                continue
            key = line.split(":", 1)[0].strip()
            if key.startswith("@"):
                continue
            rest = line.split(":", 1)[1]
            val = rest.split("#", 1)[0].strip() if "#" not in rest.strip()[:1] else rest.strip()
            key_occ[key] += 1
            if val == "":
                empty_values[key] += 1
            if legacy_actions.match(key) or legacy_canbuild.match(key) or legacy_anim.match(key):
                legacy_keys += 1
            if table.lookup_key(key, section) is None:
                unknown_keys[key] += 1

    print(f"APK: {apk_path}")
    print(f"Code files parsed: {files} ({lines} lines)")
    print(f"Sections: {len(section_occ)} unique / {sum(section_occ.values())} occurrences "
          f"(comment sections: {comment_sections})")
    print(f"Keys: {len(key_occ)} unique / {sum(key_occ.values())} occurrences")
    print(f"Macros: {macros} definitions ({global_macros} @global), {macro_refs} ${{...}} refs")
    print(f"Directives: {copy_directives} @copyFrom*, legacy inline keys: {legacy_keys}")
    print(f"Files containing triple quotes: {triple_files}")
    print(f"Table: {len(table.sections)} sections, {len(table.exact)} unique key names")
    print(f"Unknown sections: {len(unknown_sections)} {dict(unknown_sections)}")
    print(f"Unknown keys: {len(unknown_keys)} {dict(unknown_keys)}")
    if empty_values:
        print("Empty-valued keys (allowed for string/reference types): "
              + ", ".join(f"{k}×{v}" for k, v in sorted(empty_values.items())))
    return 0 if not unknown_sections and not unknown_keys else 1


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("apk")
    ap.add_argument("--tsv", default="app/src/main/assets/rw_codes.tsv")
    args = ap.parse_args()
    sys.exit(analyze(args.apk, args.tsv))


if __name__ == "__main__":
    main()
