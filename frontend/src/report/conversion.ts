import { getJson, pluginApi, postJson } from '@studio/common/lib/api';

/** CWBA-262: a saved Quick report converted to a new .prpt for the web Report Designer. */
const url = () => `${pluginApi('report')}/quick-report/conversion`;
export const conversionApi = {
  /** What the converted report won't keep of the saved Quick report; asking changes nothing. */
  notes: (path: string) => getJson<{ notes: string[] }>(`${url()}?path=${encodeURIComponent(path)}`).then((r) => r.notes),
  convert: (path: string, target: string) => postJson<{ path: string }>(url(), { path, target }),
};

/** Where the .prpt goes by default: next to the .xtable, same name. */
export const prptPathFor = (xtablePath: string) => xtablePath.replace(/\.xtable$/i, '') + '.prpt';
export const isPrptPath = (path: string) => /^\/.+\.prpt$/i.test(path.trim());
