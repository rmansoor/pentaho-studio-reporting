# CWBA-230 / RD-1.1 prototype: server design-layout fidelity

Report Designer's design view gets element geometry from the engine itself: `DesignerReportProcessor` with a
DESIGNTIME output processor (no data is queried; `ProcessState` swaps in `DesignTimeDataFactory`), then
`box.getX/Y/Width/Height` per element (`TransferGlobalLayoutProcessStep`). The core classes depend only on the engine.

Done; results in docs/spikes/prd-replacement.md, section 8. To rerun:

    # compile (Report Designer's jars for ref, the server's WEB-INF/lib for server)
    javac -d build/ref -cp "$PRD/lib/*" ref/src/proto/Dump.java
    javac -d build/server -cp "$SRV_LIB/*" $(find server/src -name '*.java')
    # one sample path per line in samples.txt
    ./run.sh ref out/ref samples.txt
    ./run.sh server out/server samples.txt
    python3 compare.py out/ref out/server 1.0

`ref/src` and `server/src` Dump.java are generated from `common/Dump.java.in` (the import package differs).
The 7 classes in server/src are from pentaho-reporting 697d592cd (same BSL licence), package renamed only.
