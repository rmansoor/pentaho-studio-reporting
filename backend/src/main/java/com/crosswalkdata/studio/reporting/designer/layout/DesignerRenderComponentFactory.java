/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.layout.DefaultRenderComponentFactory;
import org.pentaho.reporting.engine.classic.core.layout.TextProducer;
import org.pentaho.reporting.engine.classic.core.layout.build.LayoutModelBuilder;

/**
 * Creates the design layout's model builders. One text producer is made per layout, from the output metadata, and
 * every builder this factory creates shares it.
 */
public class DesignerRenderComponentFactory extends DefaultRenderComponentFactory {
  private final TextProducer textProducer;

  public DesignerRenderComponentFactory( final DesignerOutputProcessorMetaData metaData ) {
    if ( metaData == null ) {
      throw new NullPointerException( "metaData" );
    }
    this.textProducer = new TextProducer( metaData );
  }

  @Override
  public LayoutModelBuilder createLayoutModelBuilder( final String name ) {
    return new DesignerLayoutModelBuilder( name, textProducer );
  }

  /** The text producer shared by this layout's builders. */
  TextProducer getTextProducer() {
    return textProducer;
  }
}
