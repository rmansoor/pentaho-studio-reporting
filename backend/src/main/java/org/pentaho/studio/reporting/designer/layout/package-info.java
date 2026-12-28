/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
/**
 * The web report designer's layout service. {@link org.pentaho.studio.reporting.designer.layout.DesignLayout} lays a
 * report out in design mode and answers each band's and element's box keyed by the designer document's ids;
 * {@link org.pentaho.studio.reporting.designer.layout.DesignerLayoutResource} serves it over REST and
 * {@link org.pentaho.studio.reporting.designer.layout.ReportCache} keeps parsed reports between requests. The design
 * layout itself is computed by the classes in {@code com.crosswalkdata.studio.reporting.designer.layout}.
 */
package org.pentaho.studio.reporting.designer.layout;
