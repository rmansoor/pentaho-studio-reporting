# Report Designer corpus

The `.prpt` samples and templates shipped with Pentaho Report Designer 11.0.0.1-259
(`design-tools/report-designer/samples` and `templates`), unchanged. The designer's round-trip tests (RD-0.1, RD-0.2,
RD-0.7) read every file here. The tests don't run the reports, so the samples' JNDI data sources (SampleData) aren't
needed.
