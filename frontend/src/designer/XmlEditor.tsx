import { useEffect, useState } from 'react';
import { Button, Modal, cx, toast } from '@studio/common/components/ui';
import { afterEdit } from './dataChange';
import type { DataSource, DesignerDocument } from './designerApi';
import type { Op, Edited } from './ops';
import { newXmlSource, sqlEditOp, xmlPathReason } from './dataSources';

const field = 'h-8 w-full rounded border px-2 text-sm';

/**
 * The XML data source editor (RD-13.2, CWBA-275): the XML file (one of the report's files, or a repository file by its
 * absolute path) and each query's XPath expression. The server reads the file only from the report or the
 * repository, as the signed-in user, and refuses a file with a document type declaration.
 */
export function XmlEditor({ doc, sourceId, edit, onClose }: {
  doc: DesignerDocument;
  sourceId: string | null;
  edit: (op: Op) => Edited;
  onClose: () => void;
}) {
  const r = doc.report;
  const [src, setSrc] = useState<DataSource | null>(null);
  const [active, setActive] = useState('');
  useEffect(() => {
    if (!sourceId) return;
    const s = sourceId === 'new' ? newXmlSource('', (r.dataSources ?? []).flatMap((x) => x.queries)) : structuredClone((r.dataSources ?? []).find((x) => x.id === sourceId) ?? null);
    setSrc(s);
    setActive(s?.queries.find((q) => q === r.query) ?? s?.queries[0] ?? '');
  }, [sourceId]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!sourceId || !src?.xml) return null;
  const xml = src.xml;
  const q = xml.queries[active] ?? { xpath: '', legacy: false };
  const setQ = (next: { xpath: string; legacy: boolean }) => setSrc({ ...src, xml: { ...xml, queries: { ...xml.queries, [active]: next } } });
  const why = xmlPathReason(xml.file);
  const apply = () => {
    if (why) return toast(why, 'error');
    for (const name of src.queries) {
      if (!(xml.queries[name]?.xpath ?? '').trim()) {
        setActive(name);
        return toast(`${name}: write its XPath expression.`, 'error');
      }
    }
    afterEdit(edit(sqlEditOp(r, { ...src, xml: { ...xml, file: xml.file.trim() } }, {})), onClose);
  };
  return (
    <Modal open onOpenChange={(o) => { if (!o) onClose(); }} title={sourceId === 'new' ? 'New XML data source' : `XML data source: ${src.label}`} width={720}
      description="Rows from an XML file, chosen with XPath. The file is one of the report's files or a repository file; web addresses aren't read."
      footer={<><Button variant="ghost" onClick={onClose}>Cancel</Button><Button onClick={apply}>Apply</Button></>}>
      <label className="mb-1 block text-xs font-medium" htmlFor="xml-file">XML file</label>
      <input id="xml-file" aria-invalid={!!why} className={cx(field, why ? 'border-danger' : 'border-line')} value={xml.file} placeholder="/public/data/customers.xml"
        onChange={(e) => setSrc({ ...src, xml: { ...xml, file: e.target.value } })} />
      <p className={cx('mb-3 mt-1 text-[11px]', why ? 'text-danger' : 'text-ink-faint')}>{why ?? 'A path starting with / is a repository file, read as you; any other path is one of the report\'s files.'}</p>
      {src.queries.length > 1 && (
        <div role="tablist" aria-label="Queries" className="mb-2 flex flex-wrap gap-1">
          {src.queries.map((name) => (
            <button key={name} role="tab" aria-selected={name === active} onClick={() => setActive(name)}
              className={cx('rounded px-2 py-1 text-xs', name === active ? 'bg-accent-soft font-medium text-accent-strong' : 'hover:bg-sunken')}>{name}</button>
          ))}
        </div>
      )}
      <label className="mb-1 block text-xs font-medium" htmlFor="xml-xpath">XPath of {active}</label>
      <textarea id="xml-xpath" className="h-28 w-full rounded border border-line p-2 font-mono text-xs" value={q.xpath} spellCheck={false}
        onChange={(e) => setQ({ ...q, xpath: e.target.value })} />
      <p className="mt-1 text-[11px] text-ink-faint">Each node it selects is a row; a row's child elements are its columns. Report parameters are $name.</p>
      <label className="mt-2 flex items-center gap-2 text-xs">
        <input type="checkbox" checked={q.legacy} onChange={(e) => setQ({ ...q, legacy: e.target.checked })} />
        Older query style (as reports from earlier versions use)
      </label>
    </Modal>
  );
}
