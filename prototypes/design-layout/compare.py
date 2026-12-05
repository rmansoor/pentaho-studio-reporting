"""CWBA-232: compare two layout dumps (ref = Report Designer 11, other = the server port). Usage: compare.py <ref-dir> <other-dir> [tolerance-pt]"""
import json, os, sys, collections
ref, oth = sys.argv[1], sys.argv[2]
tol = float(sys.argv[3]) if len(sys.argv) > 3 else 1.0
def load(path):
    t, els, err = None, {}, None
    if not os.path.exists(path): return None, {}, 'missing dump'
    for line in open(path, encoding='utf-8'):
        o = json.loads(line)
        if 'timing' in o: t = o['timing']
        elif 'error' in o: err = o['error']
        else: els[o['path']] = o
    return t, els, err
rows = []; unboxed_types = collections.Counter(); totals = collections.Counter()
for f in sorted(os.listdir(ref)):
    if not f.endswith('.jsonl'): continue
    rt, re_, rerr = load(os.path.join(ref, f)); ot, oe, oerr = load(os.path.join(oth, f))
    name = f[:-6]
    if rerr or oerr:
        rows.append((name, None, None, None, None, rt and rt['medianUs'], ot and ot['medianUs'], (rerr or oerr)[:90])); totals['errors'] += 1; continue
    maxd, within, compared, only = 0.0, 0, 0, []
    for p, r in re_.items():
        o = oe.get(p)
        if o is None: only.append(p); continue
        if r['box'] is None or o['box'] is None:
            if (r['box'] is None) != (o['box'] is None): only.append(p + ' (boxed in one only)')
            else: unboxed_types[r['type']] += 1
            continue
        d = max(abs(a - b) for a, b in zip(r['box'], o['box']))
        compared += 1; maxd = max(maxd, d); within += d <= tol
    totals['compared'] += compared; totals['within'] += within; totals['mismatch_presence'] += len(only)
    rows.append((name, compared, within, maxd, len(only), rt['medianUs'], ot['medianUs'], ''))
print(f"{'sample':48} {'boxes':>5} {'≤tol':>5} {'max Δpt':>8} {'diff':>4} {'ref ms':>7} {'srv ms':>7}  note")
for n, c, w, m, d, rm, om, note in rows:
    fmt = lambda v: f"{v/1000:7.1f}" if v is not None else "      -"
    print(f"{n[:48]:48} {'' if c is None else c:>5} {'' if w is None else w:>5} {'' if m is None else f'{m:8.3f}':>8} {'' if d is None else d:>4} {fmt(rm)} {fmt(om)}  {note}")
print('\ntotals:', dict(totals))
print('unboxed (in both) by type:', dict(unboxed_types.most_common()))
