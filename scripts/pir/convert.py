# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-86 spike: prototype .prpti (Pentaho Interactive Reporting) -> .xtable (Studio report) converter.
Reads the bundle (wizard specification, PMD/MQL query, parameter definitions, layout), maps onto the Studio spec and
records every PIR feature it cannot map. Usage: convert(path, models, model_meta) -> (spec, report)."""
import zipfile, re, html, json
import xml.etree.ElementTree as ET

try:  # a .prpti may come from anywhere: parse it without DTDs or entities
    from defusedxml.ElementTree import fromstring as _safe_fromstring
except ImportError:  # defusedxml not installed: refuse what it would refuse
    _safe_fromstring = None


def parse_xml(data):
    """XML from a bundle, refusing DOCTYPEs and entity declarations (billion laughs, external entities)."""
    if _safe_fromstring is not None:
        return _safe_fromstring(data)
    head = data if isinstance(data, str) else data.decode("utf-8", "replace")
    if re.search(r"<!\s*(DOCTYPE|ENTITY)", head, re.I):
        raise ValueError("refusing XML with a DOCTYPE or entity declaration")
    return ET.fromstring(data)

W = "{http://reporting.pentaho.org/namespaces/engine/classic/bundle/wizard-specification/1.0}"
SUMMARY = {"ItemSumFunction": "SUM", "ItemAvgFunction": "AVERAGE", "ItemCountFunction": "COUNT", "CountDistinctFunction": "COUNT_DISTINCT",
           "ItemMinFunction": "MINIMUM", "ItemMaxFunction": "MAXIMUM"}
TEMPLATES = {"crystal": "clean", "jade": "banded", "pentaho": "corporate", "classic": "clean", "cobalt": "banded", "dashboard": "compact"}
FN_OPS = {"EQUALS": "EQUAL", "IN": "IN", "CONTAINS": "CONTAINS", "BEGINSWITH": "BEGINS_WITH", "ENDSWITH": "ENDS_WITH", "ISNA": "IS_NULL", "LIKE": "CONTAINS"}
NOT_OPS = {"IN": "NOT_IN", "EQUALS": "NOT_EQUAL", "CONTAINS": "NOT_CONTAINS", "ISNA": "NOT_NULL"}
INFIX = {">=": "GTE", "<=": "LTE", "<>": "NOT_EQUAL", ">": "GT", "<": "LT", "=": "EQUAL"}

def split_args(s):
    out, depth, cur, q = [], 0, "", False
    for ch in s:
        if ch == '"': q = not q
        if not q and ch in "([": depth += 1
        if not q and ch in ")]": depth -= 1
        if not q and depth == 0 and ch == ";":
            out.append(cur.strip()); cur = ""; continue
        cur += ch
    if cur.strip(): out.append(cur.strip())
    return out

def parse_condition(cond, params, report):
    """A PIR MQL condition -> list of Studio filters (AND of simple conditions)."""
    c = cond.strip()
    m = re.fullmatch(r"(AND|OR)\((.*)\)", c, re.S)
    if m:
        out = []
        for part in split_args(m.group(2)):
            fs = parse_condition(part, params, report)
            for f in fs:
                f["combine"] = m.group(1)
            out += fs
        return out
    neg = False
    m = re.fullmatch(r"NOT\((.*)\)", c, re.S)
    if m:
        neg, c = True, m.group(1).strip()
    m = re.fullmatch(r"([A-Z]+)\((.*)\)", c, re.S)
    if m:
        fn, args = m.group(1), split_args(m.group(2))
        op = (NOT_OPS if neg else FN_OPS).get(fn)
        col = args[0] if args else ""
        rest = args[1:]
    else:
        m = re.fullmatch(r"(\[[^\]]+\])\s*(>=|<=|<>|>|<|=)\s*(.+)", c, re.S)
        if not m:
            report["unmapped"].append(f"filter condition: {cond}")
            return []
        col, op, rest = m.group(1), INFIX[m.group(2)], [m.group(3)]
        if neg:
            op = {"EQUAL": "NOT_EQUAL"}.get(op)
    if not op:
        report["unmapped"].append(f"filter operator: {cond}")
        return []
    cm = re.fullmatch(r"\[([^.\]]+)\.([^.\]]+)(?:\.([A-Z_]+))?\]", col)
    if not cm:
        report["unmapped"].append(f"filter column: {cond}")
        return []
    agg = cm.group(3)  # a filter on a total, e.g. [cat.col.AVERAGE] >= x -> Studio aggregate filter (CWBA-175)
    if agg and op not in ("EQUAL", "NOT_EQUAL", "GT", "GTE", "LT", "LTE", "BETWEEN"):
        report["unmapped"].append(f"filter on {agg} of {cm.group(2)} with operator {op}: {cond}")
        return []
    values, param = [], None
    for a in rest:
        pm = re.fullmatch(r"\[param:([^\]]+)\]?", a.strip())
        if pm:
            param = pm.group(1)
            values += params.get(param, {}).get("defaults", [])
        else:
            values.append(a.strip().strip('"'))
    f = {"id": "f_" + re.sub(r"[^A-Za-z0-9_]", "_", param or cm.group(2)), "column": cm.group(2), "category": cm.group(1), "op": op, "values": values, "combine": "AND", **({"aggregation": agg} if agg else {})}
    if param:
        p = params.get(param, {})
        f["prompt"] = {"label": p.get("label") or param, "multi": op in ("IN", "NOT_IN") and p.get("multi", True)}
        if p.get("type") == "DATE":
            f["prompt"]["control"] = "date"
        if p.get("mandatory"):
            f["prompt"]["validation"] = {"required": True}
        f["_param"] = param
    return [f]

def number_format(fmt, report, field):
    if not fmt:
        return None
    if re.fullmatch(r"[#0,.]+", fmt):
        dec = len(fmt.split(".")[1]) if "." in fmt else 0
        return {"category": "number", "decimals": dec}
    if re.fullmatch(r"\$[#0,.]+", fmt):
        dec = len(fmt.split(".")[1]) if "." in fmt else 0
        return {"category": "currency", "decimals": dec}
    if re.fullmatch(r"[#0,.]+%", fmt):
        dec = len(fmt.rstrip("%").split(".")[1]) if "." in fmt else 0
        return {"category": "percent", "decimals": dec}
    if fmt == "#":
        return {"category": "number", "decimals": 0}
    if re.fullmatch(r"[yMdHhmsaE/ .:-]+", fmt):
        report["partial"].append(f"date format '{fmt}' on {field} -> nearest Studio date style")
        return {"category": "default", "decimals": 0, "date": "iso" if fmt.startswith("yyyy") else "short"}
    report["partial"].append(f"number format '{fmt}' on {field} kept as default")
    return None

def convert(path, models, meta_of):
    z = zipfile.ZipFile(path)
    report = {"file": path.split("/")[-1], "mapped": [], "partial": [], "unmapped": []}
    pmd = html.unescape(z.read("datasources/pmd-ds.xml").decode("utf-8"))
    mql = re.search(r"<mql>(.*?)</mql>", pmd, re.S).group(1)
    model_id = re.search(r"<model_id>([^<]*)</model_id>", mql).group(1).strip()
    domain_raw = (re.search(r"<domain_id>([^<]*)</domain_id>", mql) or re.search(r'domain="([^"]*)"', pmd)).group(1).strip()
    cands = [m["domain"] for m in models if m["model"] == model_id]
    pick = [d for d in cands if d.split(".")[0] == domain_raw.split("/")[0].split(".")[0]] or cands
    if not pick:
        report["unmapped"].append(f"data model {domain_raw}/{model_id} not on this server")
        return None, report
    domain = pick[0]
    report["mapped"].append(f"data model {domain_raw or '(empty)'}/{model_id} -> {domain}")
    meta = meta_of(domain, model_id)
    dtype = {c["id"]: c["dataType"] for cat in meta["categories"] for c in cat["columns"]}
    catof = {c["id"]: c["category"] for cat in meta["categories"] for c in cat["columns"]}
    sel = re.findall(r"<column>([^<]*)</column>\s*<aggregation>([^<]*)</aggregation>", mql)
    agg = {}
    for col, a in sel:
        agg.setdefault(col, a)
    orders = {c: d for d, c in re.findall(r"<direction>(\w+)</direction>\s*<view_id>[^<]*</view_id>\s*<column_id>([^<]*)</column_id>", mql)}
    distinct = "<disable_distinct>true" not in mql
    # parameters: MQL defaults + data definition (label, list/plain, multi, mandatory)
    params = {}
    for name, typ, dv in [(m.group(2), m.group(3), m.group(1)) for m in re.finditer(r'<parameter defaultValue="([^"]*)" name="([^"]*)" type="([^"]*)"', mql)]:
        params[name] = {"type": typ, "defaults": [v.strip('"') for v in html.unescape(dv).split("|") if v != ""]}
    dd = z.read("datadefinition.xml").decode("utf-8")
    for m in re.finditer(r'<(plain|list)-parameter ([^>]*)>(.*?)</\1-parameter>', dd, re.S):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', m.group(2)))
        p = params.setdefault(attrs.get("name"), {"defaults": []})
        lab = re.search(r'name="label"[^>]*>([^<]*)<', m.group(3))
        p["label"] = html.unescape(lab.group(1)) if lab else attrs.get("name")
        p["multi"] = attrs.get("allow-multi-selection") == "true"
        p["mandatory"] = attrs.get("mandatory") == "true"
        if re.search(r'name="parameter-render-type"[^>]*>([^<]*)<', m.group(3)):
            rt = re.search(r'name="parameter-render-type"[^>]*>([^<]*)<', m.group(3)).group(1)
            p["render"] = rt
            if rt not in ("dropdown", "list", "multi-list", "textbox", "datepicker", "radio", "checkbox", "togglebutton"):
                report["partial"].append(f"prompt control '{rt}' for {p['label']}")
    # wizard spec
    ws = parse_xml(z.read("wizard-specification.xml"))
    columns, groups = [], []
    any_summary = False
    for i, d in enumerate(ws.iter(W + "detail-field")):
        a = d.attrib
        f = a["field"]
        fn = (a.get("aggregation-function") or "").split(".")[-1]
        summary = SUMMARY.get(fn, "NONE")
        if fn and summary == "NONE":
            report["unmapped"].append(f"summary function {fn} on {f}")
        any_summary |= summary != "NONE"
        col = {"id": f"c{i}", "column": f, "category": catof.get(f, ""), "caption": a.get("display-name", f), "dataType": dtype.get(f, "STRING"),
               "aggregation": agg.get(f, "NONE"), "summary": summary}
        nf = number_format(a.get("data-format"), report, f)
        if nf: col["format"] = nf
        style = {}
        if a.get("bold") == "true": style["bold"] = True
        if a.get("italic") == "true": style["italic"] = True
        if a.get("font-color") and a.get("font-color").lower() not in ("#464f57", "#000000"): style["color"] = a["font-color"]
        if a.get("background-color"): style["background"] = a["background-color"]
        if a.get("underline") == "true" or a.get("strikethrough") == "true": report["partial"].append(f"underline/strikethrough on {f} (not in Studio)")
        if a.get("font-name") and a.get("font-name") not in ("Arial", "SansSerif"): report["partial"].append(f"font '{a['font-name']}' on {f} (Studio uses the template font)")
        if style: col["style"] = style
        if orders.get(f): col["sort"] = orders[f]
        if a.get("only-show-changing-values") == "true": col["hideRepeated"] = True
        columns.append(col)
    for i, g in enumerate(ws.iter(W + "group-definition")):
        a = g.attrib
        if a.get("group-type", "RELATIONAL") != "RELATIONAL":
            report["unmapped"].append(f"{a.get('group-type')} group on {a['field']} (crosstab groups)")
            continue
        grp = {"id": f"g{i}", "column": a["field"], "category": catof.get(a["field"], ""), "caption": a.get("display-name", a["field"]),
               "dataType": dtype.get(a["field"], "STRING"), "sort": orders.get(a["field"], "ASC"), "showSummary": any_summary}
        if a.get("group-totals-label"): grp["footerLabel"] = a["group-totals-label"].replace("$(" + a["field"] + ")", "{value}")
        groups.append(grp)
    if ws.find(W + "watermark-specification") is not None and ws.find(W + "watermark-specification").attrib.get("visible") == "true":
        if ws.find(W + "watermark-specification").attrib.get("source"):
            report["unmapped"].append("watermark image")
    # filters from the MQL constraints
    filters = []
    for cond in re.findall(r"<condition><!\[CDATA\[(.*?)\]\]></condition>", mql, re.S):
        if cond.strip() and not re.fullmatch(r"[\w./-]+", cond.strip()):
            filters += parse_condition(cond, params, report)
    for f in filters:
        f["caption"] = next((c["caption"] for c in columns if c["column"] == f["column"]), f["column"])
        f["dataType"] = dtype.get(f["column"], "STRING") if f.get("aggregation") in (None, "MINIMUM", "MAXIMUM") else "NUMERIC"
    # layout: template, title, page
    lay = z.read("layout.xml").decode("utf-8")
    tm = re.search(r'wizard:template="([^"]*)"', lay)
    tname = tm.group(1) if tm else ""
    template = next((v for k, v in TEMPLATES.items() if k in tname), "clean")
    if tname: report["partial"].append(f"template '{tname}' -> Studio template '{template}' (look approximated)")
    title = re.search(r"<report-header>.*?<core:value>([^<]*)</core:value>", lay, re.S)
    title = html.unescape(title.group(1)) if title else report["file"].rsplit(".", 1)[0]
    # $(x) placeholders -> Studio title values (CWBA-176): a PIR parameter -> its prompt, a report field -> the field
    fields = {c["column"] for c in columns} | {g["column"] for g in groups}
    def placeholder(m):
        name = m.group(1)
        f = next((f for f in filters if f.get("_param") == name), None)
        if f and f.get("prompt"):
            return "{prompt:" + f["id"] + "}"
        if name in fields:
            return "{field:" + name + "}"
        report["partial"].append(f"title placeholder $({name}) is neither a prompt nor a field -> left as text")
        return m.group(0)
    if "$(" in title:
        title = re.sub(r"\$\(([^)]+)\)", placeholder, title)
        report["mapped"].append(f"title placeholders -> '{title}'")
    page = {}
    pd = re.search(r'<page-definition[^>]*', lay)
    if re.search(r'orientation="landscape"|pageformat="[A-Z0-9]+"', lay):
        pf = re.search(r'pageformat="([A-Z0-9]+)"', lay)
        page = {"size": (pf.group(1) if pf else "LETTER"), "orientation": "landscape" if 'orientation="landscape"' in lay else "portrait"}
    for t in ("report-footer", "page-header", "page-footer"):
        if re.search(rf"<{t}>.*?<(label|message)\b", lay, re.S) and t != "page-header":
            report["partial"].append(f"{t} labels -> Studio header/footer bands (re-check)")
    if re.search(r"CalculatedField|formula-expression", lay) or "expressions" in z.namelist():
        report["unmapped"].append("calculated fields (PIR expressions) - map to Studio calculated columns by hand")
    spec = {"version": 1, "kind": "report", "title": title, "domain": domain, "model": model_id, "modelName": meta.get("name", model_id),
            "columns": columns, "groups": groups, "filters": [{k: v for k, v in f.items() if not k.startswith("_")} for f in filters],
            "options": {"distinct": distinct, "rowLimit": 1000, "pageSize": 50, "template": template, "showGrandTotal": any_summary, "showRowNumbers": False,
                        "bands": {"title": True},  # PIR reports print their title
                        **({"page": page} if page else {})}}
    # exec snapshot as the editor writes it (reportExec)
    qcols = [{"column": g["column"], "aggregation": "NONE"} for g in groups] + [{"column": c["column"], "aggregation": c["aggregation"]} for c in columns]
    sorts = [{"column": g["column"], "aggregation": "NONE", "dir": g["sort"]} for g in groups] + [{"column": c["column"], "aggregation": c["aggregation"], "dir": c["sort"]} for c in columns if c.get("sort")]
    qf = [{"column": f["column"], "op": f["op"], "values": f["values"], "combine": f.get("combine", "AND"), **({"aggregation": f["aggregation"]} if f.get("aggregation") else {}), **({"param": f["id"]} if f["op"] not in ("IS_NULL", "NOT_NULL") else {})} for f in spec["filters"]]
    spec["exec"] = {"query": {"domain": domain, "model": model_id, "distinct": distinct, "limit": 1000, "columns": qcols, "filters": qf, "sorts": sorts},
                    "params": [{"name": f["id"], "label": f.get("prompt", {}).get("label", f["caption"]), "op": f["op"], "column": f["column"], "values": [{"u": v, "c": v} for v in f["values"]]} for f in spec["filters"] if f["op"] not in ("IS_NULL", "NOT_NULL")]}
    report["mapped"] += [f"{len(columns)} columns (captions, aggregations, summaries, formats, styles, widths)", f"{len(groups)} groups",
                         f"{len(spec['filters'])} filters ({', '.join(sorted({f['op'] for f in spec['filters']})) or 'none'})",
                         f"{sum(1 for f in spec['filters'] if f.get('prompt'))} prompts", f"distinct={distinct}"]
    return spec, report
