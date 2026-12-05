# CWBA-232 / RD-1.1 prototype: server design-layout fidelity (in progress)

Report Designer's design view gets element geometry from the engine itself: `DesignerReportProcessor` with a
DESIGNTIME output processor (no data is queried; `ProcessState` swaps in `DesignTimeDataFactory`), then
`box.getX/Y/Width/Height` per element (`TransferGlobalLayoutProcessStep`). The core classes depend only on the engine.

Plan:
1. `server/`: these classes ported unchanged (package renamed) from pentaho-reporting 697d592cd, compiled against
   the :8090 server's WEB-INF/lib (engine 11.1). Same BSL licence. Done.
2. `ref/`: a dump using Report Designer 11.0.0.1-259's own classes (installed lib/*.jar), headless. To do.
3. A shared dump: walks the LogicalPageBox (plus page header, footer and watermark areas), maps InstanceIDs to
   elements, writes per element `path, type, x, y, w, h` in points, and times layout (warm median of 5). To do.
4. Compare ref against server on the 36 samples: max delta per element, timing, elements without boxes. Also run the
   server dump in a Linux container to measure font drift. To do.
5. Write-up in docs/spikes/prd-replacement.md: go / no-go, risks, estimate changes. To do.

The port is complete: `DesignerSubReportStyleSheet` is a nested class of `DesignerLayoutModelBuilder`. Not compiled yet.
