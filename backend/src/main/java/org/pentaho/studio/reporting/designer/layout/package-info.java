/**
 * Report Designer's design-view layout, run on the server for the web designer (RD-1.1, CWBA-230).
 * <p>
 * The Designer* classes are Report Designer's own (pentaho-reporting, designer/report-designer, package
 * {@code org.pentaho.reporting.designer.core.editor.report.layouting}, at 697d592cd), copied with only the package
 * renamed; they depend on the engine alone. The prototype (CWBA-230, docs/spikes/prd-replacement.md section 8)
 * showed they give the same box for every element as Report Designer 11 on the 35 samples it could run.
 * {@link org.pentaho.studio.reporting.designer.layout.DesignLayout} is the web designer's part.
 */
package org.pentaho.studio.reporting.designer.layout;
