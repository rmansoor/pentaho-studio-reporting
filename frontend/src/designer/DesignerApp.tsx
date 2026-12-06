import { useQuery } from '@tanstack/react-query';
import { ChevronDown, ChevronRight, FilePlus2, FileText, FolderOpen, Lock, X } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { FileDialog } from '@studio/common/components/FileDialog';
import { Button, ErrorBox, Spinner, cx, toast } from '@studio/common/components/ui';
import { BAND_LABEL, bands, designerApi, designerUrl, openFromUrl, points, type DesignerDocument, type DesignerElement } from './designerApi';

/**
 * The web Report Designer's shell (RD-0.4, CWBA-226): open .prpt reports in tabs, create a new one, and see each
 * report's structure and bands. Editing arrives with the canvas (RD-1) and the property sheet (RD-2); the shell
 * already reads every report through the designer's document API (RD-0.1), so what it shows is what will be edited.
 */
export function DesignerApp() {
  const initial = useMemo(() => openFromUrl(window.location.search), []);
  const [paths, setPaths] = useState<string[]>(initial.paths);
  const [active, setActive] = useState<string | null>(initial.active);
  const [openDlg, setOpenDlg] = useState(false);
  const [newDlg, setNewDlg] = useState(false);

  // the address follows the open tabs (no history entries), so reload and bookmarks reopen them
  useEffect(() => {
    window.history.replaceState(window.history.state, '', designerUrl(paths, active ?? undefined));
  }, [paths, active]);

  const open = (p: string) => {
    setPaths((ps) => (ps.includes(p) ? ps : [...ps, p]));
    setActive(p);
  };
  const close = (p: string) => {
    const rest = paths.filter((x) => x !== p);
    setPaths(rest);
    if (active === p) setActive(rest[Math.max(0, paths.indexOf(p) - 1)] ?? null);
  };
  const create = (p: string) => {
    setNewDlg(false);
    designerApi.create(p).then((r) => open(r.path), (e) => toast((e as Error).message, 'error'));
  };

  return (
    <div className="flex h-full flex-col">
      <header className="flex h-12 shrink-0 items-center gap-2 border-b border-line bg-surface px-3">
        <span className="flex h-7 w-7 items-center justify-center rounded-md bg-accent text-white" aria-hidden="true"><FileText size={15} /></span>
        <span className="mr-2 text-sm font-semibold">Report Designer</span>
        <div role="tablist" aria-label="Open reports" className="flex min-w-0 flex-1 items-end gap-1 self-stretch overflow-x-auto">
          {paths.map((p) => (
            <div key={p} className={cx('group flex h-full items-center gap-1 border-b-2 px-2 text-sm', p === active ? 'border-accent text-ink' : 'border-transparent text-ink-soft hover:text-ink')}>
              <button role="tab" aria-selected={p === active} title={p} className="max-w-48 truncate" onClick={() => setActive(p)}>{fileName(p)}</button>
              <button aria-label={`Close ${fileName(p)}`} className="rounded p-0.5 text-ink-faint hover:bg-sunken hover:text-ink" onClick={() => close(p)}><X size={13} /></button>
            </div>
          ))}
        </div>
        <Button size="sm" variant="ghost" onClick={() => setNewDlg(true)}><FilePlus2 size={15} /> New</Button>
        <Button size="sm" variant="ghost" onClick={() => setOpenDlg(true)}><FolderOpen size={15} /> Open</Button>
      </header>
      {active ? <DocumentView key={active} path={active} /> : <Welcome onNew={() => setNewDlg(true)} onOpen={() => setOpenDlg(true)} />}
      <FileDialog open={openDlg} onOpenChange={setOpenDlg} mode="open" extensions={['prpt']} title="Open a report" onChoose={(p) => { setOpenDlg(false); open(p); }} />
      <FileDialog open={newDlg} onOpenChange={setNewDlg} mode="save" extensions={['prpt']} title="New report" defaultName="New report.prpt" onChoose={create} />
    </div>
  );
}

const fileName = (p: string) => p.split('/').pop()!.replace(/\.prpt$/i, '');

function Welcome({ onNew, onOpen }: { onNew: () => void; onOpen: () => void }) {
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-3 text-center">
      <h1 className="text-xl font-semibold">Report Designer on the web</h1>
      <p className="max-w-md text-sm text-ink-soft">Open a Pentaho Report Designer report (.prpt) or start a new one. Several reports can be open at once, each in its own tab.</p>
      <div className="flex gap-2">
        <Button onClick={onNew}><FilePlus2 size={15} /> New report</Button>
        <Button variant="ghost" onClick={onOpen}><FolderOpen size={15} /> Open…</Button>
      </div>
    </div>
  );
}

function DocumentView({ path }: { path: string }) {
  const doc = useQuery({ queryKey: ['designerDocument', path], queryFn: () => designerApi.document(path), staleTime: 60_000 });
  const [selected, setSelected] = useState<string>('r');
  if (doc.isLoading) return <div className="flex flex-1 items-center justify-center"><Spinner label="Opening report…" /></div>;
  if (doc.error) return <div className="p-6"><ErrorBox error={doc.error} /></div>;
  const d = doc.data!;
  const sel = find(d.report, selected) ?? d.report;
  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div role="status" className="flex items-center gap-2 border-b border-line bg-sunken px-4 py-1.5 text-xs text-ink-soft">
        <Lock size={13} aria-hidden="true" />
        This first version opens and shows reports; editing them on the web comes in the next releases.
      </div>
      <div className="flex min-h-0 flex-1">
        <aside aria-label="Structure" className="w-72 shrink-0 overflow-auto border-r border-line bg-surface py-2">
          <div className="px-3 pb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Structure</div>
          <TreeNode el={d.report} depth={0} selected={selected} onSelect={setSelected} />
        </aside>
        <main className="min-w-0 flex-1 overflow-auto bg-canvas p-6">
          <BandOutline doc={d} selected={selected} onSelect={setSelected} />
        </main>
        <aside aria-label="Details" className="w-80 shrink-0 overflow-auto border-l border-line bg-surface p-4 text-sm">
          <Details doc={d} el={sel} />
        </aside>
      </div>
    </div>
  );
}

function find(e: DesignerElement, id: string): DesignerElement | null {
  if (e.id === id) return e;
  for (const c of [...(e.children ?? []), ...(e.subreports ?? [])]) {
    const f = find(c, id);
    if (f) return f;
  }
  return null;
}

function label(e: DesignerElement): string {
  const base = BAND_LABEL[e.type] ?? e.type;
  if (e.type === 'relational-group') return `Group: ${(e.fields ?? []).join(', ') || e.name || '(no fields)'}`;
  return e.name && !e.name.startsWith('anonymous') ? `${base}  ${e.name}` : base;
}

function TreeNode({ el, depth, selected, onSelect }: { el: DesignerElement; depth: number; selected: string; onSelect: (id: string) => void }) {
  const kids = [...(el.children ?? []), ...(el.subreports ?? [])];
  const [open, setOpen] = useState(depth < 2);
  return (
    <div>
      <div className={cx('flex items-center gap-1 py-0.5 pr-2 text-[13px]', selected === el.id ? 'bg-accent-soft text-accent-strong' : 'hover:bg-sunken')} style={{ paddingLeft: 8 + depth * 14 }}>
        {kids.length > 0 ? (
          <button aria-label={open ? 'Collapse' : 'Expand'} className="text-ink-faint" onClick={() => setOpen(!open)}>{open ? <ChevronDown size={13} /> : <ChevronRight size={13} />}</button>
        ) : <span className="w-[13px]" />}
        <button className="min-w-0 flex-1 truncate text-left" onClick={() => onSelect(el.id)}>{label(el)}</button>
      </div>
      {open && kids.map((k) => <TreeNode key={k.id} el={k} depth={depth + 1} selected={selected} onSelect={onSelect} />)}
    </div>
  );
}

/** The report's bands top to bottom with their elements: a stand-in for the canvas (RD-1) that already uses the same document. */
function BandOutline({ doc, selected, onSelect }: { doc: DesignerDocument; selected: string; onSelect: (id: string) => void }) {
  return (
    <div className="mx-auto max-w-4xl rounded-xl border border-line bg-surface shadow-sm">
      {bands(doc.report).map(({ el, label: l, group }) => {
        const height = points(el.styles['min-height']);
        const hidden = el.styles.visible === 'false';
        return (
          <section key={el.id} aria-label={l} className={cx('border-b border-dashed border-line px-4 py-2 last:border-b-0', hidden && 'opacity-50', selected === el.id && 'bg-accent-soft')}>
            <button className="mb-1 flex w-full items-baseline gap-2 text-left text-xs font-semibold text-ink-soft" onClick={() => onSelect(el.id)}>
              {l}{group && <span className="font-normal">· {group}</span>}
              <span className="ml-auto font-normal text-ink-faint">{hidden ? 'hidden' : height != null ? `${height} pt` : ''}</span>
            </button>
            <div className="flex flex-wrap gap-1">
              {(el.children ?? []).length === 0 && <span className="text-xs text-ink-faint">empty</span>}
              {(el.children ?? []).map((c) => (
                <button key={c.id} onClick={() => onSelect(c.id)} className={cx('rounded border px-1.5 py-0.5 text-xs', selected === c.id ? 'border-accent bg-accent-soft text-accent-strong' : 'border-line bg-canvas hover:border-accent')}>
                  {c.type}{c.name && !c.name.startsWith('anonymous') ? ` · ${c.name}` : ''}{fieldOf(c) ? ` · ${fieldOf(c)}` : ''}
                </button>
              ))}
            </div>
          </section>
        );
      })}
    </div>
  );
}

const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';
const fieldOf = (e: DesignerElement) => {
  const f = e.attributes[CORE]?.field ?? e.attributes[CORE]?.value;
  return typeof f === 'string' ? (f.length > 32 ? `${f.slice(0, 30)}…` : f) : null;
};

function Details({ doc, el }: { doc: DesignerDocument; el: DesignerElement }) {
  const styles = Object.entries(el.styles);
  const attrs = Object.entries(el.attributes).flatMap(([ns, a]) => Object.entries(a).map(([k, v]) => [`${ns.split('/').pop()}:${k}`, v] as const));
  const exprs = Object.keys(el.styleExpressions).length + Object.values(el.attributeExpressions).reduce((n, a) => n + Object.keys(a).length, 0);
  return (
    <div className="flex flex-col gap-4">
      <div>
        <div className="text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{el.type}</div>
        <div className="font-semibold">{label(el)}</div>
        {exprs > 0 && <div className="text-xs text-ink-soft">{exprs} expression{exprs > 1 ? 's' : ''}</div>}
      </div>
      <Props title="Style" rows={styles} />
      <Props title="Attributes" rows={attrs} />
      {el.id === 'r' && (
        <div>
          <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">Data</div>
          {(el.dataSources ?? []).map((s, i) => (
            <div key={i} className="mb-1 text-xs"><span className="font-medium">{s.label}</span><span className="text-ink-soft"> · {s.queries.join(', ') || 'no queries'}</span></div>
          ))}
          <div className="text-xs text-ink-soft">{doc.parameters.length} parameter{doc.parameters.length === 1 ? '' : 's'} · {doc.bundle.length} files in the report bundle</div>
        </div>
      )}
    </div>
  );
}

function Props({ title, rows }: { title: string; rows: readonly (readonly [string, unknown])[] }) {
  if (!rows.length) return null;
  return (
    <div>
      <div className="mb-1 text-[11px] font-semibold uppercase tracking-wide text-ink-soft">{title}</div>
      <dl className="grid grid-cols-[minmax(0,1fr)_minmax(0,1fr)] gap-x-2 gap-y-0.5 text-xs">
        {rows.slice(0, 40).map(([k, v]) => (
          <div key={k} className="contents">
            <dt className="truncate text-ink-soft" title={k}>{k}</dt>
            <dd className="truncate" title={typeof v === 'string' ? v : JSON.stringify(v)}>{typeof v === 'string' ? v : <span className="italic text-ink-faint">structured</span>}</dd>
          </div>
        ))}
      </dl>
      {rows.length > 40 && <div className="mt-1 text-xs text-ink-faint">and {rows.length - 40} more</div>}
    </div>
  );
}
