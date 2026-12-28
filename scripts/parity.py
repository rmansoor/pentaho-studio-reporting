#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""
Studio Reporting output parity suite (CWBA-92).

Renders every saved report (.xtable) on a Pentaho server twice: through the pre-engine table renderer
(POST report/table, the ReportExecutor that dashboards still use) and through the Pentaho Reporting engine
(POST report/render/{csv,xlsx,html,pdf}). For each engine format it checks, against the old renderer:

  * the group headers, in order ("Territory: APAC", then "Country: Australia", ...)
  * every data row, cell by cell (numbers compared as numbers, dates as dates)
  * the grand total (columns the old renderer totals: SUM, AVERAGE, COUNT)

Rows only the engine produces (per-group summary rows) are expected from the report spec and skipped.
PDF is checked as text: every group header, data row and grand-total value must appear, in order.

A failure prints the report, the format and the first differing row; the exit code is 1.

    python3 scripts/parity.py                      # all saved reports on http://localhost:8090/pentaho
    python3 scripts/parity.py --server URL --folder "/home/admin/Studio split test" -v

Credentials: --user (default admin) and the PENTAHO_PASSWORD environment variable (default "password",
the sample server's). Standard library only; PDF needs `pdftotext` (poppler) and is skipped without it.
"""
import argparse
import base64
import csv
import datetime as dt
import html
import html.parser
import http.cookiejar
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import zipfile

FORMATS = ["csv", "xlsx", "html", "pdf"]
ENGINE_SUMMARIES = {"SUM", "AVERAGE", "COUNT", "COUNT_DISTINCT", "MINIMUM", "MAXIMUM"}


# ----------------------------------------------------------------------------------------------- server

class Server:
    def __init__(self, base, user, password):
        self.base = base.rstrip("/")
        self.auth = "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.csrf = None

    def _req(self, method, path, body=None, ctype=None, accept=None):
        h = {"Authorization": self.auth}
        if ctype:
            h["Content-Type"] = ctype
        if accept:
            h["Accept"] = accept
        if method != "GET":
            h.update(self._csrf(path))
        r = urllib.request.Request(self.base + path, data=body, method=method, headers=h)
        with self.http.open(r, timeout=300) as resp:
            return resp.read()

    def _csrf(self, path):
        if self.csrf is None:
            r = urllib.request.Request(self.base + "/api/csrf/token?url=" + urllib.parse.quote(self.base + path),
                                       headers={"Authorization": self.auth})
            try:
                with self.http.open(r, timeout=60) as resp:
                    n, t = resp.headers.get("X-CSRF-HEADER"), resp.headers.get("X-CSRF-TOKEN")
                    self.csrf = {n: t} if n and t else {}
            except urllib.error.HTTPError:
                self.csrf = {}
        return self.csrf

    def get(self, path, accept=None):
        return self._req("GET", path, accept=accept)

    def post_json(self, path, obj):
        return self._req("POST", path, json.dumps(obj).encode(), "application/json")


def repo_id(path):
    return urllib.parse.quote(path.replace("/", ":"), safe=":")


def saved_reports(srv, folder):
    tree = json.loads(srv.get(f"/api/repo/files/{repo_id(folder)}/tree?depth=-1&showHidden=false&filter=*.xtable",
                              accept="application/json"))
    out = []

    def walk(n):
        f = n.get("file", {})
        if f.get("name", "").endswith(".xtable"):
            out.append(f["path"])
        for c in n.get("children") or []:
            walk(c)

    walk(tree)
    return sorted(out)


# ------------------------------------------------------------------------------------------ normalizing

NUM = re.compile(r"^[-+(]?[$€£¥]?\s*[-+]?[\d,]*\.?\d+(?:[eE][-+]?\d+)?\s*%?\)?[KMB]?$")
DATE_FORMATS = ["%Y-%m-%d", "%Y-%m-%dT%H:%M:%S", "%m/%d/%Y", "%B %d, %Y", "%b %d, %Y", "%Y-%m-%d %H:%M:%S", "%d.%m.%Y"]


def text(v):
    return re.sub(r"\s+", " ", str(v if v is not None else "")).replace("​", "").strip()


def as_number(s):
    s = text(s)
    if not s or not NUM.match(s):
        return None
    neg = s.startswith("(") and s.endswith(")") or s.startswith("-")
    core = re.sub(r"[^\d.eE+-]", "", s.replace("-", "", 1) if s.startswith("-") else s)
    try:
        n = float(core)
    except ValueError:
        return None
    if s.endswith("%"):
        n /= 100.0
    return -n if neg else n


def as_date(s):
    s = text(s)
    for f in DATE_FORMATS:
        try:
            return dt.datetime.strptime(s, f).date()
        except ValueError:
            pass
    return None


def same(old, new, data_type=""):
    """Old renderer cell vs engine cell."""
    a, b = text(old), text(new)
    if a == b:
        return True
    if data_type == "DATE" or (as_date(a) and as_date(b)):
        da, db = as_date(a), as_date(b)
        if da and db:
            return da == db
    na, nb = as_number(a), as_number(b)
    if na is not None and nb is not None:
        # half a unit of the precision the old renderer shows (0.18 stands for 0.175..0.185), at least 0.005
        m = re.search(r"\.(\d+)", a.replace(",", ""))
        shown = 0.5 * 10 ** -len(m.group(1)) if m else 0.005
        tol = max(0.005, shown, abs(na) * 1e-9) + 1e-9
        # the old renderer shows percents as 12.5% (value 0.125); xlsx keeps the raw 0.125
        return abs(na - nb) <= tol or abs(na * 100 - nb) <= tol or abs(na - nb * 100) <= tol
    return False


# ----------------------------------------------------------------------------------- engine row readers

def rows_from_csv(data):
    return [r for r in csv.reader(io.StringIO(data.decode("utf-8-sig")))]


def rows_from_xlsx(data, date_cols):
    z = zipfile.ZipFile(io.BytesIO(data))
    shared = []
    if "xl/sharedStrings.xml" in z.namelist():
        for si in re.findall(r"<si>(.*?)</si>", z.read("xl/sharedStrings.xml").decode(), re.S):
            shared.append(html.unescape("".join(re.findall(r"<t[^>]*>([^<]*)</t>", si))))
    sheet = z.read("xl/worksheets/sheet1.xml").decode()
    rows = []
    for r in re.findall(r"<row[^>]*>(.*?)</row>", sheet, re.S):
        cells = {}
        for ref, attrs, body in re.findall(r'<c r="([A-Z]+)\d+"([^>]*?)(?:/>|>(.*?)</c>)', r, re.S):
            v = re.search(r"<v>([^<]*)</v>", body or "")
            inline = re.findall(r"<t[^>]*>([^<]*)</t>", body or "")
            if 't="s"' in attrs and v:
                val = shared[int(v.group(1))]
            elif inline:
                val = html.unescape("".join(inline))
            else:
                val = v.group(1) if v else ""
            cells[col_index(ref)] = val
        rows.append([cells.get(i, "") for i in range(max(cells) + 1)] if cells else [])
    return rows, date_cols


def col_index(letters):
    n = 0
    for ch in letters:
        n = n * 26 + ord(ch) - 64
    return n - 1


class _HtmlTable(html.parser.HTMLParser):
    def __init__(self):
        super().__init__()
        self.rows, self.row, self.cell, self.span, self.skip = [], None, None, 1, 0

    def handle_starttag(self, tag, attrs):
        if tag in ("style", "script", "head"):
            self.skip += 1
        elif tag == "tr":
            self.row = []
        elif tag in ("td", "th") and self.row is not None:
            self.cell, self.span = [], int(dict(attrs).get("colspan") or 1)
        elif tag == "br" and self.cell is not None:
            self.cell.append(" ")

    def handle_endtag(self, tag):
        if tag in ("style", "script", "head"):
            self.skip -= 1
        elif tag in ("td", "th") and self.cell is not None and self.row is not None:
            self.row.append(text("".join(self.cell).replace("\xa0", " ")))
            self.row.extend([""] * (self.span - 1))
            self.cell = None
        elif tag == "tr" and self.row is not None:
            self.rows.append(self.row)
            self.row = None

    def handle_data(self, d):
        if self.cell is not None and not self.skip:
            self.cell.append(d)


def rows_from_html(data):
    p = _HtmlTable()
    p.feed(data.decode("utf-8", "replace"))
    return p.rows


# ----------------------------------------------------------------------------------------- comparison

class Mismatch(Exception):
    pass


def expected_rows(spec, old):
    """
    The engine row sequence implied by the old renderer's output and the report spec:
    ("header", level, label) / ("data", cells) / ("summary", level) / ("grand", raw totals).
    """
    groups = spec.get("groups", [])
    cols = spec.get("columns", [])
    has_summaries = any(c.get("summary", "NONE") in ENGINE_SUMMARIES for c in cols)
    show = [g.get("showSummary", True) and has_summaries for g in groups]
    out, prev = [], None

    def close(from_level):
        for lvl in range(len(groups) - 1, from_level - 1, -1):
            if show[lvl]:
                out.append(("summary", lvl))

    for r in old["rows"]:
        if r["kind"] == "GROUP":
            parts = r["cells"][0].split("  ·  ")
            changed = 0
            if prev is not None:
                while changed < len(parts) and changed < len(prev) and parts[changed] == prev[changed]:
                    changed += 1
                close(changed)
            for lvl in range(changed, len(parts)):
                out.append(("header", lvl, parts[lvl]))
            prev = parts
        elif r["kind"] == "DATA":
            out.append(("data", r["cells"]))
        elif r["kind"] == "TOTAL":
            if prev is not None:
                close(0)
                prev = None
            out.append(("grand", r["raw"], r["cells"]))
    if prev is not None:
        close(0)
    total_rows = [r for r in old["rows"] if r["kind"] == "TOTAL"]
    if not total_rows and spec.get("options", {}).get("showGrandTotal", True) and has_summaries and old["rows"]:
        out.append(("grand", None, None))  # engine-only grand total (MIN/MAX/COUNT_DISTINCT): position check only
    return out


def column_positions(rows, spec):
    """Find the header row; map each report column (and the row-number column) to its grid position."""
    caps = [text(c.get("caption", "")).lower() for c in spec.get("columns", [])]
    for i, r in enumerate(rows):
        lower = [text(c).lower() for c in r]
        if caps and all(c in lower for c in caps):
            return i, [lower.index(c) for c in caps], (lower.index("#") if "#" in lower else None)
    raise Mismatch("header row with the column captions not found")


def compare_rows(spec, old, rows, fmt, date_xlsx=False):
    header_at, pos, rownum_pos = column_positions(rows, spec)
    header = [text(c).lower() for c in rows[header_at]]
    body = [r for r in rows[header_at + 1:]
            if any(text(c) for c in r) and [text(c).lower() for c in r] != header]
    exp = expected_rows(spec, old)
    cols = spec.get("columns", [])
    for n, e in enumerate(exp):
        if n >= len(body):
            raise Mismatch(f"row {n + 1}: expected {describe(e)}, but the {fmt} output ended after {len(body)} rows")
        got = body[n]
        cells = lambda: [got[p] if p < len(got) else "" for p in pos]  # noqa: E731
        if e[0] == "header":
            first = next((text(c) for c in got if text(c)), "")
            if first != text(e[2]):
                raise Mismatch(f"row {n + 1}: expected group header {e[2]!r}, got {first!r}")
        elif e[0] == "data":
            vals = cells()
            for i, (o, v) in enumerate(zip(e[1], vals)):
                v = xlsx_date(v) if date_xlsx and cols[i].get("dataType") == "DATE" else v
                if not same(o, v, cols[i].get("dataType", "")):
                    raise Mismatch(f"row {n + 1} (data), column {cols[i].get('caption')!r}: old {o!r}, engine {v!r}\n"
                                   f"      old row:    {e[1]}\n      engine row: {vals}")
        elif e[0] == "grand" and e[1] is not None:
            vals = cells()
            for i, raw in enumerate(e[1]):
                if raw is not None and not same(e[2][i], vals[i]):
                    raise Mismatch(f"row {n + 1} (grand total), column {cols[i].get('caption')!r}: old {e[2][i]!r}, "
                                   f"engine {vals[i]!r}")
    if len(body) > len(exp):
        raise Mismatch(f"row {len(exp) + 1}: unexpected extra {fmt} row {[text(c) for c in body[len(exp)] if text(c)]}")


def xlsx_date(v):
    n = as_number(v)
    if n is None or not (1 < n < 100000):
        return v
    return (dt.date(1899, 12, 30) + dt.timedelta(days=int(n))).isoformat()


def compare_pdf(spec, old, data):
    with tempfile.NamedTemporaryFile(suffix=".pdf") as f:
        f.write(data)
        f.flush()
        txt = subprocess.run(["pdftotext", "-layout", f.name, "-"], capture_output=True, text=True, check=True).stdout
    flat = text(txt)
    at = 0
    for n, e in enumerate(expected_rows(spec, old)):
        if e[0] == "summary" or (e[0] == "grand" and e[1] is None):
            continue
        if e[0] == "header":
            tokens = [e[2]]
        elif e[0] == "data":
            # Text cells wrap inside their column in the PDF, so match each text cell's first word and every
            # number (numbers never wrap); in row order.
            tokens = []
            cols = spec.get("columns", [])
            for i, c in enumerate(text(c) for c in e[1]):
                if c:
                    col = cols[i] if i < len(cols) else {}
                    if col.get("dataType") == "DATE" and as_date(c):
                        tokens.append(pdf_date(as_date(c), (col.get("format") or {}).get("date")))
                        continue
                    tokens.append(c if as_number(c) is not None else c.split(" ")[0])
        else:
            tokens = [text(c) for i, c in enumerate(e[2]) if e[1][i] is not None]
        for t in tokens:
            m = re.compile(token_pattern(t)).search(flat, at)
            if not m:
                raise Mismatch(f"row {n + 1} ({e[0]}): {t!r} not found in the PDF text after position {at}")
            at = m.end()


def pdf_date(d, style):
    """A date as the engine prints it for the column's date style (ReportCompiler.dataFormat)."""
    if style == "short":
        return f"{d.month}/{d.day}/{d.year}"
    if style == "long":
        return f"{d.strftime('%B')} {d.day}, {d.year}"
    return d.isoformat()


def token_pattern(t):
    """Regex for a cell's text in PDF text: numbers match with or without thousands separators."""
    if as_number(t) is not None:
        return re.escape(t).replace(",", ",?").replace(r"\,", ",?")
    return re.escape(t)


def describe(e):
    return {"header": lambda: f"group header {e[2]!r}", "data": lambda: f"data row {e[1]}",
            "summary": lambda: f"a level-{e[1] + 1} group summary row", "grand": lambda: "the grand total"}[e[0]]()


# ----------------------------------------------------------------------------------------------- main

def compare_crosstab(old, rows):
    """Each pivot row of the table renderer matches the engine row with the same row key, cell for cell (the engine
    prints a combination without rows as 0, the table renderer leaves it empty)."""
    engine = [[c for c in r if c != ""] for r in rows]
    for r in old["rows"]:
        cells, raw = r["cells"], r["raw"]
        # the row key: the leading text cells, up to the first number (or empty cell)
        nkeys = next((i for i, v in enumerate(raw) if isinstance(v, (int, float)) and not isinstance(v, bool) or v is None), len(raw))
        key = cells[:nkeys]
        match = [e for e in engine if e[:nkeys] == key]
        if not match:
            raise Mismatch(f"crosstab row {key} missing from the engine output")
        got, want = match[0][nkeys:], cells[nkeys:]
        if len(got) != len(want) or not all(same(w if w != "" else "0", g) for w, g in zip(want, got)):
            raise Mismatch(f"crosstab row {key}: expected {want}, engine {got}")


def check_report(srv, path, formats, verbose):
    spec = json.loads(srv.get(f"/api/repo/files/{repo_id(path)}"))
    if not spec.get("columns") or not spec.get("exec", {}).get("query"):
        return [(path, "-", "SKIP", "no columns or saved query")]
    old = json.loads(srv.post_json("/plugin/studio-reporting/api/report/table", {"file": spec}))
    results = []
    if spec.get("subreports"):
        # CWBA-102: sub-report rows exist only in the engine output (the table renderer does not embed them)
        return [(path, f, "SKIP", "has sub-reports (engine-only content)") for f in formats]
    if (spec.get("options") or {}).get("layout") == "crosstab":
        # CWBA-100: compare the pivot cells (CSV); the other formats lay the crosstab out the same way
        try:
            data = srv.post_json("/plugin/studio-reporting/api/report/render/csv", {"file": spec, "params": {}})
            compare_crosstab(old, rows_from_csv(data))
            results.append((path, "csv", "PASS", f"{len(old['rows'])} crosstab rows"))
        except Mismatch as m:
            results.append((path, "csv", "FAIL", str(m)))
        return results + [(path, f, "SKIP", "crosstab: compared in CSV") for f in formats if f != "csv"]
    for fmt in formats:
        try:
            data = srv.post_json(f"/plugin/studio-reporting/api/report/render/{fmt}", {"file": spec, "params": {}})
            if fmt == "csv":
                compare_rows(spec, old, rows_from_csv(data), fmt)
            elif fmt == "xlsx":
                rows, _ = rows_from_xlsx(data, None)
                compare_rows(spec, old, rows, fmt, date_xlsx=True)
            elif fmt == "html":
                compare_rows(spec, old, rows_from_html(data), fmt)
            elif fmt == "pdf":
                compare_pdf(spec, old, data)
            ndata = sum(1 for r in old["rows"] if r["kind"] == "DATA")
            results.append((path, fmt, "PASS", f"{ndata} data rows"))
        except Mismatch as m:
            results.append((path, fmt, "FAIL", str(m)))
        except urllib.error.HTTPError as e:
            results.append((path, fmt, "FAIL", f"HTTP {e.code}: {e.read()[:200]!r}"))
    return results


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[1], formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--server", default=os.environ.get("PENTAHO_URL", "http://localhost:8090/pentaho"))
    ap.add_argument("--user", default=os.environ.get("PENTAHO_USER", "admin"))
    ap.add_argument("--folder", default="/", help="repository folder to search for .xtable files (default: whole repository)")
    ap.add_argument("--format", action="append", choices=FORMATS, help="formats to check (default: all)")
    ap.add_argument("report", nargs="*", help="specific .xtable paths (default: every saved report under --folder)")
    ap.add_argument("-v", "--verbose", action="store_true")
    a = ap.parse_args()
    formats = a.format or FORMATS
    if "pdf" in formats and not shutil.which("pdftotext"):
        print("note: pdftotext not found; skipping PDF", file=sys.stderr)
        formats = [f for f in formats if f != "pdf"]
    srv = Server(a.server, a.user, os.environ.get("PENTAHO_PASSWORD", "password"))
    reports = a.report or saved_reports(srv, a.folder)
    if not reports:
        print(f"No saved reports under {a.folder}")
        return 1
    failed = 0
    print(f"Parity: old table renderer vs Pentaho Reporting engine, {len(reports)} report(s), formats {', '.join(formats)}\n")
    for path in reports:
        for rep, fmt, status, msg in check_report(srv, path, formats, a.verbose):
            failed += status == "FAIL"
            if status != "PASS" or a.verbose:
                print(f"{status:4}  {rep}  [{fmt}]  {msg}")
    passed = len(reports) * len(formats) - failed
    print(f"\n{'OK' if not failed else 'FAILED'}: {passed} passed, {failed} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
