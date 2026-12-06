import type { DesignerElement, DesignerMetadata, DocValue } from './designerApi';
import { MORPHABLE, type Op } from './ops';

/**
 * Morph (RD-1.6, CWBA-235), as Report Designer's MorphAction: an element becomes another basic type in place. It keeps
 * its name, styles and the attributes the new type also has; the others (and their expressions) are dropped. A message
 * becoming a field takes its first field (for a date or number field, the first date or number field with its format);
 * a field becoming a message gets "$(FIELD, date|number, format)".
 */
const CORE = 'http://reporting.pentaho.org/namespaces/engine/attributes/core';

/** A Report Designer message's fields: "$(NAME)" or "$(NAME, date|number|..., format)". */
export function messageFields(message: string): { field: string; type?: string; format?: string }[] {
  const out: { field: string; type?: string; format?: string }[] = [];
  for (const m of message.matchAll(/\$\(\s*([^,)]+?)\s*(?:,\s*([^,)]+?)\s*(?:,\s*([^)]*?))?)?\s*\)/g)) {
    out.push({ field: m[1], type: m[2]?.toLowerCase(), format: m[3]?.trim() || undefined });
  }
  return out;
}

/** Java MessageFormat's style names: a format that is one of these isn't a pattern to keep. */
const STYLES = new Set(['short', 'medium', 'long', 'full', 'integer', 'currency', 'percent']);

export function morphOps(el: DesignerElement, to: string, md: DesignerMetadata): Op[] {
  if (el.type === to || !MORPHABLE.has(el.type) || !MORPHABLE.has(to)) return [];
  const declared = (type: string) => new Set((md.elements.find((e) => e.name === type)?.attributes ?? []).map((a) => `${a.namespace}|${a.name}`));
  const from = declared(el.type);
  const target = declared(to);
  const ops: Op[] = [{ kind: 'retype', id: el.id, type: to }];
  const core = el.attributes[CORE] ?? {};
  const set = (name: string, value: DocValue | undefined) => ops.push({ kind: 'attribute', id: el.id, ns: CORE, name, value });
  const gone = new Set<string>();
  for (const [ns, attrs] of Object.entries(el.attributes)) {
    for (const name of Object.keys(attrs)) {
      if (from.has(`${ns}|${name}`) && !target.has(`${ns}|${name}`)) {
        ops.push({ kind: 'attribute', id: el.id, ns, name, value: undefined });
        gone.add(`${ns}|${name}`);
      }
    }
  }
  for (const [ns, attrs] of Object.entries(el.attributeExpressions)) {
    for (const name of Object.keys(attrs)) {
      if (from.has(`${ns}|${name}`) && !target.has(`${ns}|${name}`)) ops.push({ kind: 'attributeExpression', id: el.id, ns, name, value: undefined });
    }
  }
  if (el.type === 'message' && typeof core.value === 'string') {
    const message = core.value;
    const fields = messageFields(message);
    const pick = (kind: string) => fields.find((f) => f.type === kind);
    const f = to === 'date-field' ? pick('date') : to === 'number-field' ? pick('number') : fields[0];
    if (target.has(`${CORE}|field`) && f) {
      if (!gone.has(`${CORE}|value`)) set('value', undefined);
      set('field', f.field);
      if ((to === 'date-field' || to === 'number-field') && f.format && !STYLES.has(f.format.toLowerCase())) set('format-string', f.format);
    } else if (target.has(`${CORE}|value`)) {
      set('value', message);
    }
  } else if (to === 'message' && typeof core.field === 'string') {
    const kind = el.type === 'number-field' ? 'number' : el.type === 'date-field' ? 'date' : null;
    const fmt = typeof core['format-string'] === 'string' && core['format-string'] ? core['format-string'] : null;
    set('value', `$(${core.field}${kind ? `, ${kind}${fmt ? `, ${fmt}` : ''}` : ''})`);
  }
  return ops;
}

/** Types an element can be morphed into, from the metadata (with the engine's names). */
export function morphTargets(el: DesignerElement | null, md: DesignerMetadata | undefined): { name: string; label: string }[] {
  if (!el || !md || !MORPHABLE.has(el.type)) return [];
  return md.elements.filter((e) => MORPHABLE.has(e.name) && e.name !== el.type).sort((a, b) => (a.paletteOrder ?? 0) - (b.paletteOrder ?? 0));
}
