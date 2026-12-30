/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
/**
 * Design-mode layout for the web report designer. The report is laid out by the reporting engine with no data: no
 * query runs, each root-level band is laid out once, in report order, and nothing is paginated. The result is one
 * logical page box whose bands and elements carry the positions and sizes the designer's canvas draws.
 * <p>
 * Use: create a {@link com.crosswalkdata.studio.reporting.designer.layout.DesignerOutputProcessorMetaData} and
 * initialise it from the report's configuration, then a
 * {@link com.crosswalkdata.studio.reporting.designer.layout.DesignerRenderComponentFactory} and a
 * {@link com.crosswalkdata.studio.reporting.designer.layout.DesignerOutputProcessor} from it, run a
 * {@link com.crosswalkdata.studio.reporting.designer.layout.DesignerReportProcessor} and read the page from the
 * output processor. Banded sub-reports appear as placeholder boxes at least 10 points high, and fields keep their
 * design text on one line.
 * <p>
 * The service: {@link com.crosswalkdata.studio.reporting.designer.layout.DesignLayout} lays a report out in design
 * mode and answers each band's and element's box keyed by the designer document's ids;
 * {@link com.crosswalkdata.studio.reporting.designer.layout.DesignerLayoutResource} serves it over REST and
 * {@link com.crosswalkdata.studio.reporting.designer.layout.ReportCache} keeps parsed reports between requests.
 */
package com.crosswalkdata.studio.reporting.designer.layout;
