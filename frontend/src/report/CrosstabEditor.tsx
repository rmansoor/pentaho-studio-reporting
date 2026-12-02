import { Field, Select, Toggle, cx } from '@studio/common/components/ui';
import type { ReportCrosstab, ReportSpec } from '@studio/common/lib/types';

/** CWBA-100: Table / Crosstab switch and the crosstab's fields (General panel). */
export function LayoutEditor({ spec, onChange }: { spec: ReportSpec; onChange: (p: Partial<ReportSpec>) => void }) {
  const layout = spec.options.layout ?? 'table';
  const usable = spec.columns.filter((c) => !c.calc); // the engine crosstab cannot use calculated columns
  const text = usable.filter((c) => c.dataType !== 'NUMERIC' || c.aggregation === 'NONE');
  const numbers = usable.filter((c) => c.dataType === 'NUMERIC');
  const x: ReportCrosstab = spec.crosstab ?? {
    rows: text.slice(0, 1).map((c) => c.column),
    columns: text.slice(1, 2).map((c) => c.column),
    measures: numbers.filter((c) => c.aggregation !== 'NONE').slice(0, 1).map((c) => c.column),
    totals: true,
  };
  const setX = (p: Partial<ReportCrosstab>) => onChange({ crosstab: { ...x, ...p } });
  const role = (f: string) => (x.rows.includes(f) ? 'rows' : x.columns.includes(f) ? 'columns' : x.measures.includes(f) ? 'measures' : '');
  const assign = (f: string, r: string) => {
    const strip = (l: string[]) => l.filter((v) => v !== f);
    const next = { rows: strip(x.rows), columns: strip(x.columns), measures: strip(x.measures) };
    if (r) next[r as 'rows' | 'columns' | 'measures'].push(f);
    setX(next);
  };
  return (
    <div className="mt-3">
      <Field label="Layout">
        <Select value={layout} onChange={(v) => onChange({ options: { ...spec.options, layout: v === 'table' ? undefined : 'crosstab' }, ...(v === 'crosstab' && !spec.crosstab ? { crosstab: x } : {}) })} options={[{ value: 'table', label: 'Table' }, { value: 'crosstab', label: 'Crosstab' }]} />
      </Field>
      {layout === 'crosstab' && (
        <div className="space-y-1 text-xs">
          {usable.map((c) => (
            <div key={c.id} className="flex items-center gap-1">
              <span className={cx('min-w-0 flex-1 truncate', !role(c.column) && 'text-ink-faint')}>{c.caption}</span>
              <Select
                className="w-28"
                value={role(c.column)}
                onChange={(r) => assign(c.column, r)}
                options={[{ value: '', label: '—' }, { value: 'rows', label: 'Rows' }, { value: 'columns', label: 'Columns' }, ...(c.dataType === 'NUMERIC' ? [{ value: 'measures', label: 'Measure (sum)' }] : [])]}
              />
            </div>
          ))}
          <Toggle label="Total column" checked={x.totals !== false} onChange={(v) => setX({ totals: v })} />
          <p className="text-ink-faint">Rows and columns are ordered by their values. The total row for the outermost row field is not available in this engine.</p>
        </div>
      )}
    </div>
  );
}
