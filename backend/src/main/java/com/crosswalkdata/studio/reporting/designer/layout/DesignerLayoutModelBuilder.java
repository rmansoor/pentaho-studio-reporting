/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.filter.types.DateFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.ResourceFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.bands.SubReportType;
import org.pentaho.reporting.engine.classic.core.layout.TextProducer;
import org.pentaho.reporting.engine.classic.core.layout.build.DefaultLayoutModelBuilder;
import org.pentaho.reporting.engine.classic.core.layout.build.RenderNodeFactory;
import org.pentaho.reporting.engine.classic.core.layout.model.BlockRenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.context.StaticBoxLayoutProperties;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessorFeature;
import org.pentaho.reporting.engine.classic.core.layout.style.SimpleStyleSheet;
import org.pentaho.reporting.engine.classic.core.layout.style.SubReportStyleSheet;
import org.pentaho.reporting.engine.classic.core.metadata.ElementType;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.style.StyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextWrap;

import java.util.Map;

/**
 * Builds the layout model for the design view. It differs from the engine's builder in three ways: a banded
 * sub-report becomes a placeholder box at least {@value #SUBREPORT_MIN_HEIGHT} points high; a field's design text is
 * laid out on one line; and the text producer is the one shared by every builder of the same layout.
 */
class DesignerLayoutModelBuilder extends DefaultLayoutModelBuilder {
  /** The smallest height of a banded sub-report's placeholder, in points. */
  static final float SUBREPORT_MIN_HEIGHT = 10f;
  /** The name of a banded sub-report's placeholder box; a named sub-report adds {@code ": name=<name>"}. */
  static final String SUBREPORT_BOX_NAME = "Banded-SubReport-Section";

  private static final Map<StyleKey, Object> ONE_LINE =
    Map.of( TextStyleKeys.TEXT_WRAP, TextWrap.NONE, TextStyleKeys.WORDBREAK, Boolean.FALSE );

  private final TextProducer sharedTextProducer;

  DesignerLayoutModelBuilder( final String name, final TextProducer sharedTextProducer ) {
    super( name );
    if ( sharedTextProducer == null ) {
      throw new NullPointerException( "sharedTextProducer" );
    }
    this.sharedTextProducer = sharedTextProducer;
  }

  @Override
  protected TextProducer createTextProducer() {
    return sharedTextProducer;
  }

  /** A banded sub-report becomes a block placeholder box; the sub-report itself is left as it is. */
  @Override
  public void startSubFlow( final ReportElement element ) {
    final StyleSheet computed = element.getComputedStyle();
    final RenderNodeFactory nodes = getRenderNodeFactory();
    final Float minHeight = placeholderMinHeight( computed );

    final RenderBox box;
    if ( getMetaData().isFeatureSupported( OutputProcessorFeature.STRICT_COMPATIBILITY ) ) {
      final StyleSheet breaksOnly = new SubReportStyleSheet(
        computed.getBooleanStyleProperty( BandStyleKeys.PAGEBREAK_BEFORE ),
        computed.getBooleanStyleProperty( BandStyleKeys.PAGEBREAK_AFTER ) );
      final SimpleStyleSheet style =
        new SimpleStyleSheet( new OverrideStyleSheet( breaksOnly, Map.of( ElementStyleKeys.MIN_HEIGHT, minHeight ) ) );
      box = new BlockRenderBox( style, element.getObjectID(), nodes.getBoxDefinition( style ), SubReportType.INSTANCE,
        element.getAttributes(), null );
    } else {
      final StyleSheet style = new OverrideStyleSheet( computed, Map.of( ElementStyleKeys.MIN_HEIGHT, minHeight ) );
      box = nodes.produceRenderBox( element, style, BandStyleKeys.LAYOUT_BLOCK, getStateKey() );
    }
    box.getStaticBoxLayoutProperties().setPlaceholderBox( StaticBoxLayoutProperties.PlaceholderType.SECTION );
    final String name = element.getName();
    box.setName( name != null ? SUBREPORT_BOX_NAME + ": name=" + name : SUBREPORT_BOX_NAME );
    pushBoxToContext( box, false );
  }

  /** At least {@value #SUBREPORT_MIN_HEIGHT} points; a larger minimum height of the sub-report's own wins. */
  static Float placeholderMinHeight( final StyleSheet subReportStyle ) {
    final Object own = subReportStyle.getStyleProperty( ElementStyleKeys.MIN_HEIGHT, null );
    if ( own instanceof Number && ( (Number) own ).floatValue() > SUBREPORT_MIN_HEIGHT ) {
      return ( (Number) own ).floatValue();
    }
    return SUBREPORT_MIN_HEIGHT;
  }

  /**
   * A field's design text (its field's id) is laid out on one line, without wrapping or breaking inside a word. The
   * element's computed style is swapped for a one-line style of its own only while the text is laid out, and put back
   * afterwards, also when laying out fails.
   */
  @Override
  protected void processText( final ReportElement element, final String computedValue, final Object rawValue ) {
    if ( !isField( element ) ) {
      super.processText( element, computedValue, rawValue );
      return;
    }
    final SimpleStyleSheet original = element.getComputedStyle();
    if ( original == null ) {
      super.processText( element, computedValue, rawValue );
      return;
    }
    element.setComputedStyle( new SimpleStyleSheet( new OverrideStyleSheet( original, ONE_LINE ) ) );
    try {
      super.processText( element, computedValue, rawValue );
    } finally {
      element.setComputedStyle( original );
    }
  }

  /** Text, number, date and resource fields; an element whose type can't be read is not a field. */
  static boolean isField( final ReportElement element ) {
    final ElementType type;
    try {
      type = element.getElementType();
    } catch ( RuntimeException e ) {
      return false;
    }
    return type instanceof TextFieldType || type instanceof NumberFieldType || type instanceof DateFieldType
      || type instanceof ResourceFieldType;
  }
}
