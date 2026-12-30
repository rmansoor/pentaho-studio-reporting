/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.NumberFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.TextFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.layout.TextProducer;
import org.pentaho.reporting.engine.classic.core.layout.build.DefaultRenderNodeFactory;
import org.pentaho.reporting.engine.classic.core.layout.model.BlockRenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderNode;
import org.pentaho.reporting.engine.classic.core.layout.output.DefaultProcessingContext;
import org.pentaho.reporting.engine.classic.core.layout.output.OutputProcessorFeature;
import org.pentaho.reporting.engine.classic.core.layout.style.SimpleStyleSheet;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementDefaultStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.style.StyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextWrap;
import org.pentaho.reporting.engine.classic.core.util.InstanceID;
import org.pentaho.reporting.engine.classic.core.util.geom.StrictGeomUtility;
import org.pentaho.reporting.libraries.base.config.ModifiableConfiguration;
import com.crosswalkdata.studio.reporting.designer.DocumentIO;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;

import javax.swing.table.TableModel;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1238: the rules of the design-mode layout classes (spec CWBA-1237). */
class DesignerLayoutTest {
  private static final String STRICT = "org.pentaho.reporting.engine.classic.core.legacy.StrictCompatibility";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  // ---------- helpers ----------

  static List<RenderBox> boxes( final LogicalPageBox page ) {
    final List<RenderBox> out = new ArrayList<>();
    collect( page, out );
    collect( page.getHeaderArea(), out );
    collect( page.getFooterArea(), out );
    collect( page.getRepeatFooterArea(), out );
    collect( page.getWatermarkArea(), out );
    return out;
  }

  private static void collect( final RenderNode n, final List<RenderBox> out ) {
    if ( !( n instanceof RenderBox ) ) {
      return;
    }
    final RenderBox b = (RenderBox) n;
    out.add( b );
    for ( RenderNode c = b.getFirstChild(); c != null; c = c.getNext() ) {
      collect( c, out );
    }
  }

  static List<RenderBox> named( final LogicalPageBox page, final String prefix ) {
    final List<RenderBox> out = new ArrayList<>();
    for ( final RenderBox b : boxes( page ) ) {
      if ( b.getName() != null && b.getName().startsWith( prefix ) ) {
        out.add( b );
      }
    }
    return out;
  }

  static long countById( final LogicalPageBox page, final InstanceID id ) {
    return boxes( page ).stream().filter( b -> id.equals( b.getNodeLayoutProperties().getInstanceId() ) ).count();
  }

  static double pt( final long internal ) {
    return StrictGeomUtility.toExternalValue( internal );
  }

  static Element label( final String text, final float x, final float y ) {
    final LabelElementFactory f = new LabelElementFactory();
    f.setText( text );
    f.setX( x );
    f.setY( y );
    f.setMinimumWidth( 100f );
    f.setMinimumHeight( 12f );
    return f.createElement();
  }

  static MasterReport withSubReport( final SubReport sub ) {
    final MasterReport r = new MasterReport();
    r.getReportHeader().addElement( label( "before", 0, 0 ) );
    r.getReportHeader().addSubReport( sub );
    return r;
  }

  // ---------- 1. metadata ----------

  @Test
  void theOutputIsDesignTimeFromTheStartAndDeclaresItsFeaturesAfterInitialize() {
    final DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    assertTrue( md.isFeatureSupported( OutputProcessorFeature.DESIGNTIME ), "design time before initialize" );
    md.initialize( ClassicEngineBoot.getInstance().getGlobalConfig() );
    for ( final OutputProcessorFeature.BooleanOutputProcessorFeature f : List.of( OutputProcessorFeature.FAST_FONTRENDERING,
      OutputProcessorFeature.BACKGROUND_IMAGE, OutputProcessorFeature.SPACING_SUPPORTED,
      OutputProcessorFeature.WATERMARK_SECTION, OutputProcessorFeature.PAGE_SECTIONS,
      OutputProcessorFeature.DIRECT_RICHTEXT_RENDERING, OutputProcessorFeature.DESIGNTIME ) ) {
      assertTrue( md.isFeatureSupported( f ), f.toString() );
    }
    assertEquals( "pageable/report-designer", md.getExportDescriptor() );
  }

  @Test
  void theOutputProcessorHasNoPageBeforeProcessing() throws Exception {
    final DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( ClassicEngineBoot.getInstance().getGlobalConfig() );
    final DesignerOutputProcessor out = new DesignerOutputProcessor( md );
    assertNull( out.getLogicalPage() );
    assertTrue( out.isNeedAlignedPage() );
    assertNotNull( DesignLayout.page( new MasterReport() ) );
  }

  // ---------- 4. banded sub-report placeholders ----------

  @Test
  void aBandedSubReportWithoutMinimumHeightGetsATenPointPlaceholder() throws Exception {
    final List<RenderBox> placeholders =
      named( DesignLayout.page( withSubReport( new SubReport() ) ), DesignerLayoutModelBuilder.SUBREPORT_BOX_NAME );
    assertEquals( 1, placeholders.size() );
    assertEquals( 10, pt( placeholders.get( 0 ).getHeight() ), 0.01 );
  }

  @Test
  void aLargerMinimumHeightOfTheSubReportWins() throws Exception {
    final SubReport sub = new SubReport();
    sub.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 25f );
    final List<RenderBox> placeholders =
      named( DesignLayout.page( withSubReport( sub ) ), DesignerLayoutModelBuilder.SUBREPORT_BOX_NAME );
    assertEquals( 1, placeholders.size() );
    assertEquals( 25, pt( placeholders.get( 0 ).getHeight() ), 0.01 );
    assertEquals( 25f, sub.getStyle().getStyleProperty( ElementStyleKeys.MIN_HEIGHT ), "the sub-report's style is unchanged" );
  }

  @Test
  void aNamedSubReportsPlaceholderCarriesItsName() throws Exception {
    final SubReport sub = new SubReport();
    sub.setName( "orders" );
    final List<RenderBox> placeholders =
      named( DesignLayout.page( withSubReport( sub ) ), DesignerLayoutModelBuilder.SUBREPORT_BOX_NAME );
    assertEquals( 1, placeholders.size() );
    assertEquals( "Banded-SubReport-Section: name=orders", placeholders.get( 0 ).getName() );
  }

  @Test
  void nestedBandedSubReportsEachGetAPlaceholder() throws Exception {
    final SubReport inner = new SubReport();
    inner.setName( "inner" );
    final SubReport outer = new SubReport();
    outer.setName( "outer" );
    outer.getReportHeader().addElement( label( "outer header", 0, 0 ) );
    outer.getReportHeader().addSubReport( inner );
    final LogicalPageBox page = DesignLayout.page( withSubReport( outer ) );
    assertEquals( 1, named( page, "Banded-SubReport-Section: name=outer" ).size() );
    assertEquals( 1, named( page, "Banded-SubReport-Section: name=inner" ).size() );
  }

  @Test
  void inStrictCompatibilityThePlaceholderTakesOnlyThePageBreaksAndTheMinimumHeight() throws Exception {
    final SubReport sub = new SubReport();
    sub.getStyle().setStyleProperty( BandStyleKeys.PAGEBREAK_AFTER, Boolean.TRUE );
    sub.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, 123f );
    sub.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 25f );

    final MasterReport normal = withSubReport( sub );
    final StyleSheet loose = named( DesignLayout.page( normal ), DesignerLayoutModelBuilder.SUBREPORT_BOX_NAME ).get( 0 ).getStyleSheet();
    assertEquals( 123f, loose.getStyleProperty( ElementStyleKeys.MIN_WIDTH ), "the computed style otherwise" );

    final SubReport strictSub = (SubReport) sub.clone();
    final MasterReport strict = withSubReport( strictSub );
    ( (ModifiableConfiguration) strict.getReportConfiguration() ).setConfigProperty( STRICT, "true" );
    final RenderBox box = named( DesignLayout.page( strict ), DesignerLayoutModelBuilder.SUBREPORT_BOX_NAME ).get( 0 );
    final StyleSheet s = box.getStyleSheet();
    assertNotEquals( 123f, s.getStyleProperty( ElementStyleKeys.MIN_WIDTH ), "the sub-report's other styles are left out" );
    assertEquals( Boolean.TRUE, s.getStyleProperty( BandStyleKeys.PAGEBREAK_AFTER ) );
    assertEquals( Boolean.FALSE, s.getStyleProperty( BandStyleKeys.PAGEBREAK_BEFORE, Boolean.FALSE ) );
    assertEquals( 25f, ( (Number) s.getStyleProperty( ElementStyleKeys.MIN_HEIGHT ) ).floatValue(), 0.001 );
  }

  @Test
  void thePlaceholderMinimumHeightRule() {
    final SimpleStyleSheet none = new SimpleStyleSheet( new SubReport().getStyle() );
    assertEquals( 10f, DesignerLayoutModelBuilder.placeholderMinHeight( none ) );
    final SubReport tall = new SubReport();
    tall.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 25f );
    assertEquals( 25f, DesignerLayoutModelBuilder.placeholderMinHeight( new SimpleStyleSheet( tall.getStyle() ) ) );
    final SubReport small = new SubReport();
    small.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 4f );
    assertEquals( 10f, DesignerLayoutModelBuilder.placeholderMinHeight( new SimpleStyleSheet( small.getStyle() ) ) );
  }

  // ---------- 5. fields on one line ----------

  /** A text producer that records the style it is asked to lay text out with, and may fail. */
  static final class RecordingTextProducer extends TextProducer {
    final List<StyleSheet> computedDuring = new ArrayList<>();
    final List<StyleSheet> textStyles = new ArrayList<>();
    boolean fail;

    RecordingTextProducer( final DesignerOutputProcessorMetaData md ) {
      super( md );
    }

    @Override
    public RenderNode[] getRenderNodes( final ReportElement element, final StyleSheet elementStyle, final String text ) {
      computedDuring.add( element.getComputedStyle() );
      textStyles.add( elementStyle );
      if ( fail ) {
        throw new IllegalStateException( "text layout failed" );
      }
      return super.getRenderNodes( element, elementStyle, text );
    }
  }

  private static DesignerLayoutModelBuilder builder( final RecordingTextProducer text,
                                                     final DesignerOutputProcessorMetaData md ) throws Exception {
    final DesignerLayoutModelBuilder b = new DesignerLayoutModelBuilder( "test", text );
    final DefaultRenderNodeFactory nodes = new DefaultRenderNodeFactory();
    nodes.initialize( md );
    b.initialize( new DefaultProcessingContext( new MasterReport(), md ), new BlockRenderBox(), nodes );
    return b;
  }

  /** The element's local styles over the engine's element defaults, as a resolved (computed) style. */
  private static Element computed( final Element e ) {
    final Map<StyleKey, Object> local = new HashMap<>();
    for ( final StyleKey k : StyleKey.getDefinedStyleKeys() ) {
      final Object v = e.getStyle().isLocalKey( k ) ? e.getStyle().getStyleProperty( k ) : null;
      if ( v != null ) {
        local.put( k, v );
      }
    }
    e.setComputedStyle( new SimpleStyleSheet( new OverrideStyleSheet( ElementDefaultStyleSheet.getDefaultStyle(), local ) ) );
    return e;
  }

  @Test
  void aFieldIsLaidOutOnOneLineAndKeepsItsComputedStyle() throws Exception {
    final DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( ClassicEngineBoot.getInstance().getGlobalConfig() );
    final RecordingTextProducer text = new RecordingTextProducer( md );
    final DesignerLayoutModelBuilder b = builder( text, md );

    final NumberFieldElementFactory nf = new NumberFieldElementFactory();
    nf.setFieldname( "LONG_FIELD_ID" );
    final Element field = computed( nf.createElement() );
    final SimpleStyleSheet before = field.getComputedStyle();
    b.processContent( field, "LONG_FIELD_ID", null );
    assertSame( before, field.getComputedStyle(), "the computed style is put back" );
    assertEquals( 1, text.computedDuring.size() );
    final StyleSheet during = text.computedDuring.get( 0 );
    assertNotSame( before, during );
    assertNotEquals( before.getId(), during.getId(), "a style of its own identity" );
    assertEquals( TextWrap.NONE, during.getStyleProperty( TextStyleKeys.TEXT_WRAP ) );
    assertEquals( Boolean.FALSE, during.getStyleProperty( TextStyleKeys.WORDBREAK ) );
    assertEquals( TextWrap.NONE, text.textStyles.get( 0 ).getStyleProperty( TextStyleKeys.TEXT_WRAP ) );

    // a label wraps as it prints: its own style is used
    final Element label = computed( label( "some words", 0, 0 ) );
    b.processContent( label, "some words", null );
    assertSame( label.getComputedStyle(), text.computedDuring.get( 1 ) );
  }

  @Test
  void aFieldKeepsItsComputedStyleWhenLayingOutItsTextThrows() throws Exception {
    final DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( ClassicEngineBoot.getInstance().getGlobalConfig() );
    final RecordingTextProducer text = new RecordingTextProducer( md );
    text.fail = true;
    final DesignerLayoutModelBuilder b = builder( text, md );

    final TextFieldElementFactory tf = new TextFieldElementFactory();
    tf.setFieldname( "CUSTOMER" );
    final Element field = computed( tf.createElement() );
    final SimpleStyleSheet before = field.getComputedStyle();
    assertThrows( IllegalStateException.class, () -> b.processContent( field, "CUSTOMER", null ) );
    assertSame( before, field.getComputedStyle() );
    assertEquals( 1, text.computedDuring.size(), "the one-line style was in place while the text was laid out" );
    assertEquals( TextWrap.NONE, text.computedDuring.get( 0 ).getStyleProperty( TextStyleKeys.TEXT_WRAP ) );
  }

  @Test
  void anElementWhoseTypeCantBeReadIsNotAField() {
    final Element broken = new Element() {
      @Override
      public org.pentaho.reporting.engine.classic.core.metadata.ElementType getElementType() {
        throw new IllegalStateException( "no type" );
      }
    };
    assertFalse( DesignerLayoutModelBuilder.isField( broken ) );
    assertTrue( DesignerLayoutModelBuilder.isField( new NumberFieldElementFactory().createElement() ) );
    assertFalse( DesignerLayoutModelBuilder.isField( label( "x", 0, 0 ) ) );
  }

  // ---------- 6. shared text producer ----------

  @Test
  void everyBuilderOfALayoutSharesOneTextProducer() {
    final DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( ClassicEngineBoot.getInstance().getGlobalConfig() );
    final DesignerRenderComponentFactory f = new DesignerRenderComponentFactory( md );
    final DesignerLayoutModelBuilder a = (DesignerLayoutModelBuilder) f.createLayoutModelBuilder( "a" );
    final DesignerLayoutModelBuilder b = (DesignerLayoutModelBuilder) f.createLayoutModelBuilder( "b" );
    assertSame( f.getTextProducer(), a.createTextProducer() );
    assertSame( a.createTextProducer(), b.createTextProducer() );
    assertNotSame( f.getTextProducer(), new DesignerRenderComponentFactory( md ).getTextProducer(), "one per layout" );
  }

  // ---------- edge cases: no data ----------

  static final AtomicInteger CONNECTIONS = new AtomicInteger();
  static final AtomicInteger QUERIES = new AtomicInteger();

  /** A database that doesn't exist: connecting fails, and the test fails if anything tries. */
  static final class NoDatabase implements ConnectionProvider {
    @Override
    public Connection createConnection( final String user, final String password ) throws SQLException {
      CONNECTIONS.incrementAndGet();
      throw new SQLException( "no such database" );
    }

    @Override
    public Object getConnectionHash() {
      return "no-database";
    }
  }

  /** A JDBC data source that records being asked to query. */
  static final class FailingSqlDataFactory extends SQLReportDataFactory {
    FailingSqlDataFactory() {
      super( new NoDatabase() );
    }

    @Override
    public synchronized TableModel queryData( final String query, final DataRow parameters )
      throws ReportDataFactoryException {
      QUERIES.incrementAndGet();
      throw new ReportDataFactoryException( "queried in design mode: " + query );
    }
  }

  @Test
  void aReportWhoseDataSourceCantConnectLaysOutWithoutConnecting() throws Exception {
    CONNECTIONS.set( 0 );
    QUERIES.set( 0 );
    final MasterReport r = new MasterReport();
    final FailingSqlDataFactory df = new FailingSqlDataFactory();
    df.setQuery( "orders", "SELECT * FROM ORDERS" );
    r.setDataFactory( df );
    r.setQuery( "orders" );
    final RelationalGroup g = new RelationalGroup();
    g.addField( "CUSTOMER" );
    g.getHeader().addElement( label( "Customer", 0, 0 ) );
    r.addGroup( g );
    final TextFieldElementFactory tf = new TextFieldElementFactory();
    tf.setFieldname( "CUSTOMER" );
    tf.setMinimumWidth( 100f );
    tf.setMinimumHeight( 12f );
    r.getItemBand().addElement( tf.createElement() );

    final ObjectNode layout = DesignLayout.layout( r );
    assertTrue( layout.get( "elements" ).size() >= 2, layout.toString() );
    assertEquals( 0, QUERIES.get(), "no query in design mode" );
    assertEquals( 0, CONNECTIONS.get(), "no connection in design mode" );
  }

  @Test
  void aReportWithNoGroupsAndNoDataSourceLaysOut() throws Exception {
    final MasterReport r = new MasterReport();
    r.getReportHeader().addElement( label( "Title", 0, 0 ) );
    final Element title = r.getReportHeader().getElement( 0 );
    final LogicalPageBox page = DesignLayout.page( r );
    assertTrue( countById( page, title.getObjectID() ) >= 1, "the title has a box" );
  }

  @Test
  void anEmptyBandGetsNoBox() throws Exception {
    final MasterReport r = new MasterReport();
    r.getReportHeader().addElement( label( "Title", 0, 0 ) );
    final ObjectNode layout = DesignLayout.layout( r );
    // the empty report footer has no box: DesignLayout falls back to its style height
    final String footerId = "r." + indexOf( r, r.getReportFooter() );
    assertTrue( layout.at( "/bands/" + footerId + "/fromStyle" ).asBoolean(), layout.toString() );
  }

  private static int indexOf( final MasterReport r, final Element band ) {
    for ( int i = 0; i < r.getElementCount(); i++ ) {
      if ( r.getElement( i ) == band ) {
        return i;
      }
    }
    throw new AssertionError( "not a child of the report" );
  }

  // ---------- 3. no repeats ----------

  @Test
  void aRepeatingGroupHeaderIsLaidOutOnce() throws Exception {
    final MasterReport r = new MasterReport();
    final RelationalGroup outer = new RelationalGroup();
    outer.addField( "A" );
    outer.getHeader().addElement( label( "Group A", 0, 0 ) );
    outer.getHeader().getStyle().setStyleProperty( BandStyleKeys.REPEAT_HEADER, Boolean.TRUE );
    outer.getFooter().addElement( label( "Group A footer", 0, 0 ) );
    outer.getFooter().getStyle().setStyleProperty( BandStyleKeys.REPEAT_HEADER, Boolean.TRUE );
    r.addGroup( outer );
    r.getDetailsHeader().addElement( label( "Details", 0, 0 ) );
    r.getDetailsHeader().getStyle().setStyleProperty( BandStyleKeys.REPEAT_HEADER, Boolean.TRUE );
    r.getItemBand().addElement( label( "Item", 0, 0 ) );

    final LogicalPageBox page = DesignLayout.page( r );
    assertEquals( 1, countById( page, outer.getHeader().getObjectID() ), "one group header box" );
    assertEquals( 1, countById( page, outer.getFooter().getObjectID() ), "one group footer box" );
    assertEquals( 1, countById( page, r.getDetailsHeader().getObjectID() ), "one details header box" );
    assertEquals( 1, countById( page, r.getItemBand().getObjectID() ), "the item band once" );
  }

  @Test
  void bandsAreLaidOutInReportOrder() throws Exception {
    final MasterReport r = new MasterReport();
    final RelationalGroup g = new RelationalGroup();
    g.addField( "A" );
    g.getHeader().addElement( label( "GH", 0, 0 ) );
    g.getFooter().addElement( label( "GF", 0, 0 ) );
    r.addGroup( g );
    r.getReportHeader().addElement( label( "RH", 0, 0 ) );
    r.getDetailsHeader().addElement( label( "DH", 0, 0 ) );
    r.getItemBand().addElement( label( "IB", 0, 0 ) );
    r.getDetailsFooter().addElement( label( "DF", 0, 0 ) );
    r.getReportFooter().addElement( label( "RF", 0, 0 ) );
    final LogicalPageBox page = DesignLayout.page( r );
    final InstanceID[] order = { r.getReportHeader().getObjectID(), g.getHeader().getObjectID(),
      r.getDetailsHeader().getObjectID(), r.getItemBand().getObjectID(), r.getDetailsFooter().getObjectID(),
      g.getFooter().getObjectID(), r.getReportFooter().getObjectID() };
    long lastY = Long.MIN_VALUE;
    for ( final InstanceID id : order ) {
      final RenderBox box = boxes( page ).stream()
        .filter( b -> id.equals( b.getNodeLayoutProperties().getInstanceId() ) ).findFirst().orElseThrow();
      assertTrue( box.getY() > lastY, "in report order" );
      lastY = box.getY();
    }
  }

  @Test
  void aBandedSubReportsPageHeaderAndFooterAreLaidOutOnceInItsFlow() throws Exception {
    final SubReport sub = new SubReport();
    sub.getPageHeader().addElement( label( "sub page header", 0, 0 ) );
    sub.getPageFooter().addElement( label( "sub page footer", 0, 0 ) );
    sub.getReportHeader().addElement( label( "sub report header", 0, 0 ) );
    final MasterReport r = withSubReport( sub );
    final LogicalPageBox page = DesignLayout.page( r );
    assertEquals( 1, countById( page, sub.getPageHeader().getObjectID() ) );
    assertEquals( 1, countById( page, sub.getPageFooter().getObjectID() ) );
    // the master report gets no extra page header in its flow: only the one in the header area
    final Element masterHeader = label( "master page header", 0, 0 );
    r.getPageHeader().addElement( masterHeader );
    assertEquals( 1, countById( DesignLayout.page( r ), r.getPageHeader().getObjectID() ) );
  }

  // ---------- speed ----------

  /** Spec: a warm layout of the largest sample report stays under twice today's 80 ms. */
  @Test
  void aWarmLayoutOfEverySampleReportStaysUnder160Ms() throws Exception {
    final File samples = new File( "../samples" );
    assertTrue( samples.isDirectory(), samples.getAbsolutePath() );
    int reports = 0;
    double worst = 0;
    try ( Stream<Path> s = Files.walk( samples.toPath() ) ) {
      for ( final Path p : (Iterable<Path>) s.filter( x -> x.toString().endsWith( ".prpt" ) )::iterator ) {
        final MasterReport r = DocumentIO.parse( Files.readAllBytes( p ) );
        DesignLayout.layout( r );
        DesignLayout.layout( r );
        double best = Double.MAX_VALUE;
        for ( int i = 0; i < 3; i++ ) {
          best = Math.min( best, DesignLayout.layout( r ).get( "ms" ).asDouble() );
        }
        worst = Math.max( worst, best );
        reports++;
      }
    }
    assertTrue( reports > 0 );
    System.out.println( "designer layout: worst warm sample " + worst + " ms over " + reports + " reports" );
    assertTrue( worst < 160, "worst warm layout: " + worst + " ms" );
  }
}
