# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
import re, glob, os, html, collections, json
D = os.path.dirname(os.path.abspath(__file__))
def cells(path):
    t = open(path, encoding="utf-8", errors="replace").read()
    out = []
    for c in re.findall(r"<td[^>]*>(.*?)</td>", t, re.S):
        v = html.unescape(re.sub(r"<[^>]+>", " ", c)).replace("​", "").replace("\xa0", " ")
        v = re.sub(r"\s+", " ", v).strip()
        if v: out.append(v)
    return out
def norm(v):
    n = v.replace("$", "").replace(",", "").strip()
    try: return ("n", round(float(n), 2))
    except ValueError: return ("t", v.lower())
res = {}
for orig in sorted(glob.glob(os.path.join(D, "../prdcheck/pir_*.html"))):
    name = os.path.basename(orig)[4:-5]
    conv = os.path.join(D, f"out/{name}.studio.html")
    a = collections.Counter(map(norm, cells(orig))); b = collections.Counter(map(norm, cells(conv)))
    common = sum((a & b).values())
    an = collections.Counter({k: v for k, v in a.items() if k[0] == "n"}); bn = collections.Counter({k: v for k, v in b.items() if k[0] == "n"})
    cn = sum((an & bn).values())
    only_a = [k[1] for k in (a - b)][:8]; only_b = [k[1] for k in (b - a)][:8]
    res[name] = {"orig_cells": sum(a.values()), "studio_cells": sum(b.values()), "cells_in_both_pct": round(100 * common / max(1, sum(a.values())), 1),
                 "numbers_in_both_pct": round(100 * cn / max(1, sum(an.values())), 1), "only_original": only_a, "only_studio": only_b}
    r = res[name]
    print(f"{name}: original {r['orig_cells']} cells, studio {r['studio_cells']}; original cells also in studio {r['cells_in_both_pct']}%, numbers {r['numbers_in_both_pct']}%")
    print("   only in original:", r["only_original"]); print("   only in studio:  ", r["only_studio"])
json.dump(res, open(os.path.join(D, "out/compare.json"), "w"), indent=1)
