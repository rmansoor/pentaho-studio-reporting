/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.layout.output.AbstractOutputProcessorMetaData;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessorFeature;
import org.pentaho.reporting.libraries.base.config.Configuration;

/**
 * The output description for the designer's design-mode layout: a pageable output of its own kind that measures text
 * with the JVM's AWT fonts and lays the report out without data.
 */
public class DesignerOutputProcessorMetaData extends AbstractOutputProcessorMetaData {
  /** The export descriptor of the design-mode layout. */
  public static final String EXPORT_DESCRIPTOR = "pageable/report-designer";

  /** Fonts come from the AWT font registry; design time is declared straight away, before any configuration. */
  public DesignerOutputProcessorMetaData() {
    super();
    addFeature( OutputProcessorFeature.DESIGNTIME );
  }

  @Override
  public void initialize( final Configuration configuration ) {
    super.initialize( configuration );
    addFeature( OutputProcessorFeature.FAST_FONTRENDERING );
    addFeature( OutputProcessorFeature.BACKGROUND_IMAGE );
    addFeature( OutputProcessorFeature.SPACING_SUPPORTED );
    addFeature( OutputProcessorFeature.WATERMARK_SECTION );
    addFeature( OutputProcessorFeature.PAGE_SECTIONS );
    addFeature( OutputProcessorFeature.DIRECT_RICHTEXT_RENDERING );
    addFeature( OutputProcessorFeature.DESIGNTIME );
  }

  @Override
  public String getExportDescriptor() {
    return EXPORT_DESCRIPTOR;
  }
}
