#!/usr/bin/env python3
"""Generate the Rusted Warfare mod-code completion table for endmce.

Source: the "单位代码" sheet of the NDT-CT code table (xlsx).  The built-in
game-code audit lives in `tools/rw_apk_audit.py`.

Output: app/src/main/assets/rw_codes.tsv

TSV columns (no header, tabs escaped):
  kind   k = property key (inserts "key: ")
         e = logic expression / function (inserts as-is, "()" with caret inside when it takes args)
         v = special value keyword (inserts as-is, e.g. IGNORE / damagingBorder)
         s = section header (inserts "[name]")
  code   text shown in the popup and matched against what the user typed
  insert text inserted into the document
  cursor caret offset (UTF-16 units) from the start of `insert`
  trans  Chinese translation
  type   value type column
  desc   full description (not truncated; enum checks read option lists from it)
  scope  optional `|`-separated section templates the key belongs to
         (e.g. `core`, `action_NAME|hiddenAction_NAME`, `leg_#|arm_#`).
         Empty means global / any section.

Keys that exist in several sections with different types (for example
`drawType` is integer in [projectile_1] but enum in [effect_x], `isLocked` is
boolean in [core] but LogicBoolean in actions) are kept once per scope so the
validator can resolve the right type for the current section.

Usage:  python tools/gen_rw_completion.py "<NDT-CT.xlsx>" app/src/main/assets/rw_codes.tsv
"""
import re
import sys

import openpyxl


def clean_cell(v):
    if v is None:
        return ""
    s = str(v).replace("\r", "\n")
    s = re.sub(r"[ \t]+", " ", s)
    return s.strip()


def clean_tsv(s):
    return re.sub(r"\s+", " ", s or "").replace("\t", " ").strip()


def clean_multiline(s):
    """Collapse spaces/tabs but keep intentional newlines in descriptions."""
    s = (s or "").replace("\r", "\n")
    s = re.sub(r"[ \t]+", " ", s)
    s = re.sub(r"\n+", "\n", s)
    return s.strip()


def clean_insert(s):
    """Like clean_tsv but keeps intentional trailing spaces (`key: `, `if `)."""
    return re.sub(r"[ \t]+", " ", (s or "").replace("\r", " ").replace("\n", " ")).lstrip()


def strip_cn_paren(s):
    """Remove full-width parenthetical notes like （非必要请填1-31的数字）."""
    return re.sub(r"（[^（）]*）", "", s or "").strip()


def normalize_section_tag(tag):
    inner = strip_cn_paren(tag).strip()
    if inner.startswith("[") and inner.endswith("]"):
        inner = inner[1:-1]
    inner = inner.replace(" ", "")
    if "(" in inner:
        inner = inner.split("(", 1)[0]
    return inner


def extract(xlsx_path):
    wb = openpyxl.load_workbook(xlsx_path, read_only=True, data_only=True)
    ws = wb["单位代码"]
    rows = list(ws.iter_rows(min_row=1, max_row=1418, values_only=True))

    def g(r, c):
        return clean_cell(r[c - 1]) if c - 1 < len(r) else ""

    sections = []
    entries = []
    seen = set()
    skipped = []
    cur_tags = []
    subsection = ""
    special_units = False

    def add(kind, code, insert, cursor, trans, typ, desc, scope="", example=""):
        key = (kind, code.lower(), scope.lower())
        if not code or key in seen:
            return
        seen.add(key)
        entries.append(
            dict(
                kind=kind,
                code=code,
                insert=insert,
                cursor=cursor,
                trans=trans,
                typ=typ,
                desc=desc,
                scope=scope,
                example=example,
            )
        )

    def add_section(tag_raw, title, desc):
        tag = strip_cn_paren(tag_raw).strip().replace(" ", "")
        if not tag.startswith("["):
            tag = "[" + tag + "]"
        inner = tag[1:-1]
        if not inner or ("s", inner.lower(), "") in seen:
            return
        seen.add(("s", inner.lower(), ""))
        sections.append(
            dict(kind="s", code=tag, insert=tag, cursor=len(tag), trans=title, typ="节", desc=desc)
        )

    for n in range(1, 1419):
        r = rows[n - 1]
        b, c, d, e, f, h = g(r, 2), g(r, 3), g(r, 4), g(r, 5), g(r, 6), g(r, 8)
        if not b and not c and not d:
            continue
        # Sub-section separator rows: B..F are "++++++++++", title sits in D.
        if b == "++++++++++":
            subsection = d
            special_units = subsection == "特殊单位"
            continue
        if b in ("键", "代码") or f == "值类型":
            continue
        if b.startswith("-") or b.startswith("====") or "备注" in b:
            continue
        if b in ("地图", "压根没有这个节", "啥都不是的玩意儿"):
            continue

        # Section definitions: `[graphics]`, `[turret_NAME] / [action_NAME]`, `[mod]` ...
        is_sec = (c == "Section") or ("section" in c.lower()) or (
            d.startswith("[") and f == "" and "]" in d
        )
        if is_sec and b:
            tags = re.findall(r"\[[^\[\]]+\]", strip_cn_paren(d))
            if tags:
                cur_tags = []
                for t in tags:
                    add_section(t, b, d)
                    inner = normalize_section_tag(t)
                    if inner:
                        cur_tags.append(inner)
                special_units = False
                continue

        # Logic / expression reference block (rows 1048..1212). Some entries there
        # have no value type (self.* helpers), so handle this block first.
        if 1048 <= n <= 1212:
            key = strip_cn_paren(b)
            if not re.search(r"[A-Za-z_]", key) or key == "()":
                continue
            parts = []
            if ", " in key and "(" in key and key.count("(") == key.count(")"):
                cand = [p.strip() for p in key.split(", ")]
                if all("(" in p for p in cand):
                    parts = cand
            if not parts and "/" in key and "(" not in key:
                cand = [p.strip() for p in key.split("/")]
                if all(re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", p) for p in cand):
                    parts = cand
            if not parts:
                parts = [key]
            for p in parts:
                if "(" in p:
                    base = p[: p.index("(")].strip()
                    if not re.fullmatch(r"[A-Za-z_@][A-Za-z0-9_.]*", base):
                        continue
                    inside = p[p.index("(") + 1 : p.rindex(")")] if ")" in p else ""
                    insert = base + "()"
                    cursor = len(insert) - 1 if inside.strip() else len(insert)
                    add("e", p, insert, cursor, c, f or "logic", d)
                else:
                    if not re.fullmatch(r"[A-Za-z_@][A-Za-z0-9_.]*", p):
                        continue
                    if p == "if":
                        add("e", p, "if ", 3, c, f or "logic", d)
                    else:
                        add("e", p, p, len(p), c, f or "logic", d)
            continue

        # Rows without a value type: global directives/syntax and special values.
        if not f:
            if b.startswith("@copyFrom"):
                add("k", b, b + ": ", len(b) + 2, c, "特殊键", d, scope="")
                continue
            if b == "IGNORE" or (special_units and re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", b)):
                add("v", b, b, len(b), c, "特殊值", d)
                continue
            if cur_tags and re.search(r"[A-Za-z_]", b):
                skipped.append((n, b, c, d[:30], f))
            continue

        # Regular property keys ("key: ...").
        key = strip_cn_paren(b).strip()
        if not key or key.startswith("["):
            if key.startswith("[") and f:
                skipped.append((n, b, c, d[:30], f))
            continue
        if re.search(r"[\u4e00-\u9fff\s]", key) or not re.search(r"[A-Za-z@]", key):
            skipped.append((n, b, c, d[:30], f))
            continue
        if not re.fullmatch(r"[@A-Za-z_][A-Za-z0-9_.$#\[\]\-]*", key):
            skipped.append((n, b, c, d[:30], f))
            continue
        insert = key + ": "
        add(
            "k",
            key,
            insert,
            len(insert),
            c,
            f,
            clean_multiline(d),
            scope="|".join(cur_tags),
            example=clean_multiline(e),
        )

    return sections, entries, skipped


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(1)
    xlsx_path, out_path = sys.argv[1], sys.argv[2]
    sections, entries, skipped = extract(xlsx_path)
    all_rows = sections + entries
    with open(out_path, "w", encoding="utf-8", newline="\n") as fh:
        for it in all_rows:
            cols = [
                it["kind"],
                clean_tsv(it["code"]),
                clean_insert(it["insert"]),
                str(it["cursor"]),
                clean_tsv(it["trans"]),
                clean_tsv(it["typ"]),
                clean_tsv(it["desc"]),
                it.get("scope", ""),
            ]
            fh.write("\t".join(cols) + "\n")
    kinds = {}
    for it in all_rows:
        kinds[it["kind"]] = kinds.get(it["kind"], 0) + 1
    scoped = sum(1 for it in all_rows if it["kind"] == "k" and it.get("scope"))
    print(f"wrote {len(all_rows)} entries -> {out_path}  ({kinds}, scoped keys={scoped})")
    print("sections:", ", ".join(s["code"] for s in sections))
    if skipped:
        print(f"skipped {len(skipped)} rows with non-key text (showing up to 12):")
        for s in skipped[:12]:
            print("  ", s)


if __name__ == "__main__":
    main()
