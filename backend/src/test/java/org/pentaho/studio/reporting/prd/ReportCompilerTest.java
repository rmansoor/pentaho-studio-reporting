package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.engine.classic.core.function.RowBandingFunction;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.studio.reporting.meta.MetadataResource;
import org.pentaho.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.util.Json;

import java.awt.Color;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportCompilerTest {
  private static final String COLUMNS = "\"columns\":["
    + "{\"column\":\"BC_PRODUCTS_PRODUCTLINE\",\"caption\":\"Product line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"column\":\"BC_ORDERDETAILS_QUANTITYORDERED\",\"caption\":\"Qty\",\"dataType\":\"NUMERIC\",\"summary\":\"COUNT\"},"
    + "{\"column\":\"BC_ORDERDETAILS_TOTAL\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\","
    + "\"width\":240,\"format\":{\"category\":\"currency\",\"decimals\":2,\"currencySymbol\":\"$\"}}]";

  private static final JsonNode FLAT = Json.parse( "{\"kind\":\"report\",\"title\":\"Flat\",\"groups\":[],"
    + COLUMNS + ",\"options\":{\"template\":\"clean\",\"showGrandTotal\":true,\"showRowNumbers\":true}}" );

  private static final JsonNode GROUPED = Json.parse( "{\"kind\":\"report\",\"title\":\"Sales by territory\","
    + "\"groups\":[{\"id\":\"g1\",\"column\":\"BC_CUSTOMER_W_TER_TERRITORY\",\"caption\":\"Territory\",\"showSummary\":true},"
    + "{\"id\":\"g2\",\"column\":\"BC_CUSTOMER_W_TER_COUNTRY\",\"caption\":\"Country\",\"showSummary\":false}],"
    + COLUMNS + ",\"options\":{\"template\":\"banded\",\"showGrandTotal\":false,\"showRowNumbers\":false}}" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private static MasterReport layout( JsonNode file ) {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, file );
    return r;
  }

  private static List<String> expressionNames( MasterReport r ) {
    List<String> out = new ArrayList<>();
    for ( Expression e : r.getExpressions().getExpressions() ) {
      out.add( e.getName() );
    }
    return out;
  }

  @Test
  void flatReportHasRowNumbersAndGrandTotal() {
    MasterReport r = layout( FLAT );
    assertEquals( 1, r.getGroupCount() ); // the default group only
    List<String> names = expressionNames( r );
    assertTrue( names.contains( ReportCompiler.ROW_NUMBER ) );
    assertTrue( names.contains( "studio_total_1_BC_ORDERDETAILS_QUANTITYORDERED" ) );
    assertTrue( names.contains( "studio_total_2_BC_ORDERDETAILS_TOTAL" ) );
    assertFalse( names.contains( "studio_total_0_BC_PRODUCTS_PRODUCTLINE" ) );

    Band grand = (Band) r.getReportFooter().getElement( 0 );
    assertEquals( "studio-grand-total", grand.getName() );
    assertEquals( 4, grand.getElementCount() ); // #, product line, qty, sales
    assertEquals( "Grand total", grand.getElement( 1 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) );
    assertEquals( "'$'#,##0.00", grand.getElement( 3 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING ) );
    assertEquals( "#,##0", grand.getElement( 2 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING ) );
    assertFalse( r.getDetailsFooter().isVisible() );
    assertFalse( r.getDetailsHeader().isVisible() );
    Band header = (Band) r.getPageHeader().getElement( 0 );
    assertEquals( 4, header.getElementCount() );
    assertEquals( "Sales", header.getElement( 3 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) );
    // detail row built by the compiler (no wizard): row number + one cell per column
    Band detail = (Band) r.getItemBand().getElement( 0 );
    assertEquals( "studio-detail", detail.getName() );
    assertEquals( 4, detail.getElementCount() );
    assertEquals( "'$'#,##0.00", detail.getElement( 3 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING ) );
    assertNull( r.getAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.ENABLE ) );
  }

  @Test
  void summaryCellsLineUpWithDetailColumns() {
    // FLAT has no row limit, so the row-number column is sized for 5 digits (61 px).
    float[] w = ReportCompiler.widths( list( FLAT.path( "columns" ) ), true, ReportCompiler.rowNumberWidth( 0 ) );
    // 61 + 120 + 120 + 240 = 541 px -> percentages (negative = percent in the engine)
    assertEquals( -61f * 100 / 541, w[ 0 ], 0.001 );
    assertEquals( -240f * 100 / 541, w[ 3 ], 0.001 );
    MasterReport r = layout( FLAT );
    Band grand = (Band) r.getReportFooter().getElement( 0 );
    for ( int i = 0; i < w.length; i++ ) {
      assertEquals( w[ i ], (Float) grand.getElement( i ).getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ), 0.001 );
    }
  }

  @Test
  void pageSetupLandscapeA4With15mmMargins() {
    java.awt.print.PageFormat pf = ReportCompiler.pageFormat( Json.parse(
      "{\"size\":\"A4\",\"orientation\":\"landscape\",\"unit\":\"mm\",\"margins\":{\"top\":15,\"right\":15,\"bottom\":15,\"left\":15}}" ) );
    assertEquals( 842, pf.getWidth(), 0.5 );   // landscape: wide
    assertEquals( 595, pf.getHeight(), 0.5 );
    double mm15 = 43;                           // 15 mm = 42.52 pt, rounded to whole points (the .prpt format)
    assertEquals( mm15, pf.getImageableX(), 0.01 );
    assertEquals( mm15, pf.getImageableY(), 0.01 );
    assertEquals( 842 - 2 * mm15, pf.getImageableWidth(), 0.5 );
  }

  @Test
  void landscapeMarginsLandOnTheSidesTheAuthorMeant() {
    // asymmetric margins (inches): top 1, right 2, bottom 3, left 0.5
    java.awt.print.PageFormat pf = ReportCompiler.pageFormat( Json.parse(
      "{\"size\":\"LETTER\",\"orientation\":\"landscape\",\"unit\":\"in\",\"margins\":{\"top\":1,\"right\":2,\"bottom\":3,\"left\":0.5}}" ) );
    assertEquals( 36, pf.getImageableX(), 0.01 );                                           // left 0.5 in
    assertEquals( 72, pf.getImageableY(), 0.01 );                                           // top 1 in
    assertEquals( 144, pf.getWidth() - pf.getImageableX() - pf.getImageableWidth(), 0.01 ); // right 2 in
    assertEquals( 216, pf.getHeight() - pf.getImageableY() - pf.getImageableHeight(), 0.01 ); // bottom 3 in
    java.awt.print.PageFormat portrait = ReportCompiler.pageFormat( Json.parse(
      "{\"size\":\"LEGAL\",\"orientation\":\"portrait\",\"unit\":\"in\",\"margins\":{\"top\":1,\"right\":2,\"bottom\":3,\"left\":0.5}}" ) );
    assertEquals( 612, portrait.getWidth(), 0.5 );
    assertEquals( 1008, portrait.getHeight(), 0.5 );
    assertEquals( 36, portrait.getImageableX(), 0.01 );
    assertEquals( 72, portrait.getImageableY(), 0.01 );
  }

  @Test
  void pageSetupIsValidatedAndOptional() {
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.pageFormat( Json.parse( "{\"size\":\"A3\"}" ) ) );
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.pageFormat( Json.parse( "{\"unit\":\"cm\"}" ) ) );
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.pageFormat( Json.parse( "{\"margins\":{\"top\":150}}" ) ) );
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.pageFormat( Json.parse( "{\"margins\":{\"top\":-1}}" ) ) );
    MasterReport r = new MasterReport();
    java.awt.print.PageFormat before = r.getPageDefinition().getPageFormat( 0 );
    ReportCompiler.pageSetup( r, Json.parse( "{}" ).path( "page" ) );
    assertEquals( before.getWidth(), r.getPageDefinition().getPageFormat( 0 ).getWidth(), 0.01 );
  }

  @Test
  void rowNumberColumnFitsTheRowLimit() {
    assertEquals( 43f, ReportCompiler.rowNumberWidth( 100 ), 0.001 );
    assertEquals( 40f, ReportCompiler.rowNumberWidth( 10 ), 0.001 );
    assertEquals( 52f, ReportCompiler.rowNumberWidth( 1000 ), 0.001 );
    assertEquals( 61f, ReportCompiler.rowNumberWidth( 0 ), 0.001 ); // unlimited: 5 digits
    float[] w = ReportCompiler.widths( list( FLAT.path( "columns" ) ), true, 52 );
    assertEquals( -52f * 100 / 532, w[ 0 ], 0.001 );
  }

  @Test
  void twoLevelGroupsGetHeadersAndPerGroupSummaries() {
    MasterReport r = layout( GROUPED );
    assertEquals( 2, r.getGroupCount() );
    RelationalGroup outer = (RelationalGroup) r.getGroup( 0 );
    RelationalGroup inner = (RelationalGroup) r.getGroup( 1 );
    assertEquals( "studio_group_0", outer.getName() );
    assertEquals( Arrays.asList( "BC_CUSTOMER_W_TER_TERRITORY" ), outer.getFields() );
    assertEquals( Arrays.asList( "BC_CUSTOMER_W_TER_COUNTRY" ), inner.getFields() );

    Element head = outer.getHeader().getElement( 0 );
    assertEquals( "Territory: $(BC_CUSTOMER_W_TER_TERRITORY)", head.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) );
    Element innerHead = inner.getHeader().getElement( 0 );
    assertTrue( (Float) innerHead.getStyle().getStyleProperty( ElementStyleKeys.PADDING_LEFT )
      > (Float) head.getStyle().getStyleProperty( ElementStyleKeys.PADDING_LEFT ) );

    // Territory shows a summary, Country doesn't; no grand total in this spec.
    assertEquals( 1, outer.getFooter().getElementCount() );
    assertEquals( 0, inner.getFooter().getElementCount() );
    assertEquals( 0, r.getReportFooter().getElementCount() );
    ItemSumFunction sum = null;
    for ( Expression e : r.getExpressions().getExpressions() ) {
      if ( "studio_studio_group_0_2_BC_ORDERDETAILS_TOTAL".equals( e.getName() ) ) {
        sum = (ItemSumFunction) e;
      }
    }
    assertNotNull( sum );
    assertEquals( "studio_group_0", sum.getGroup() );
    assertEquals( "BC_ORDERDETAILS_TOTAL", sum.getField() );
    Band row = (Band) outer.getFooter().getElement( 0 );
    assertEquals( "$(BC_CUSTOMER_W_TER_TERRITORY) total", row.getElement( 0 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) );
  }

  @Test
  void countSummaryCountsRowsPerGroup() {
    MasterReport r = layout( GROUPED );
    ItemCountFunction count = null;
    for ( Expression e : r.getExpressions().getExpressions() ) {
      if ( e.getName().equals( "studio_studio_group_0_1_BC_ORDERDETAILS_QUANTITYORDERED" ) ) {
        count = (ItemCountFunction) e;
      }
    }
    assertNotNull( count );
    assertEquals( "studio_group_0", count.getGroup() );
  }

  @Test
  void templatesAreDistinct() {
    Color clean = headerBg( "clean" );
    Color banded = headerBg( "banded" );
    Color corporate = headerBg( "corporate" );
    assertNull( clean );
    assertNotNull( banded );
    assertNotNull( corporate );
    assertNotEquals( banded, corporate );
    assertEquals( 7, layout( withTemplate( "compact" ) ).getItemBand().getStyle()
      .getStyleProperty( org.pentaho.reporting.engine.classic.core.style.TextStyleKeys.FONTSIZE ) );
    assertTrue( Arrays.stream( layout( withTemplate( "banded" ) ).getExpressions().getExpressions() )
      .anyMatch( e -> e instanceof RowBandingFunction ) );
    assertFalse( Arrays.stream( layout( withTemplate( "clean" ) ).getExpressions().getExpressions() )
      .anyMatch( e -> e instanceof RowBandingFunction ) );
    // Corporate upper-cases column captions.
    Band header = (Band) layout( withTemplate( "corporate" ) ).getPageHeader().getElement( 0 );
    assertEquals( "SALES", header.getElement( 3 ).getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) );
  }

  @Test
  void promptsBecomeReportParameters() throws Exception {
    Map<String, MetadataResource.Prompt> prompts = new LinkedHashMap<>();
    prompts.put( "f_status", prompt( "f_status", MqlFormula.Kind.STRING, true, List.of( "Shipped", "On Hold" ) ) );
    prompts.put( "f_min", prompt( "f_min", MqlFormula.Kind.NUMERIC, false, List.of( "1000" ) ) );
    MasterReport r = new MasterReport();
    Map<String, String> labels = Map.of( "f_status", "Order status" );
    ReportCompiler.applyPrompts( r, prompts, labels, Map.of( "f_status", List.of( "Cancelled" ) ) );

    ParameterDefinitionEntry[] ps = r.getParameterDefinition().getParameterDefinitions();
    assertEquals( 2, ps.length );
    assertEquals( String[].class, ps[ 0 ].getValueType() );
    assertEquals( Double.class, ps[ 1 ].getValueType() );
    assertEquals( "Order status", ps[ 0 ].getParameterAttribute( "http://reporting.pentaho.org/namespaces/engine/parameter-attributes/core", "label", null ) );
    assertArrayEquals( new String[] { "Shipped", "On Hold" }, (String[]) ps[ 0 ].getDefaultValue( null ) );
    assertEquals( 1000d, ps[ 1 ].getDefaultValue( null ) );
    // Run value overrides the saved default.
    assertArrayEquals( new String[] { "Cancelled" }, (String[]) r.getParameterValues().get( "f_status" ) );
    assertNull( r.getParameterValues().get( "f_min" ) );
  }

  /**
   * End to end through the engine with an in-memory table instead of the Metadata source: the wizard
   * must keep our group headers and summary rows, and the totals must be right.
   */
  @Test
  void rendersGroupSummariesAndGrandTotal() throws Exception {
    // Typed columns, as the Metadata source reports them, so the wizard makes number fields.
    javax.swing.table.DefaultTableModel rows = new javax.swing.table.DefaultTableModel(
      new Object[] { "BC_CUSTOMER_W_TER_TERRITORY", "BC_CUSTOMER_W_TER_COUNTRY", "BC_PRODUCTS_PRODUCTLINE",
        "BC_ORDERDETAILS_QUANTITYORDERED", "BC_ORDERDETAILS_TOTAL" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 3 ? Integer.class : c == 4 ? Double.class : String.class;
      }
    };
    rows.addRow( new Object[] { "APAC", "Australia", "Classic Cars", 10, 1000.25 } );
    rows.addRow( new Object[] { "APAC", "Japan", "Motorcycles", 5, 500.25 } );
    rows.addRow( new Object[] { "EMEA", "France", "Classic Cars", 7, 2000.50 } );
    JsonNode spec = Json.parse( GROUPED.toString().replace( "\"showGrandTotal\":false", "\"showGrandTotal\":true" ) );
    MasterReport r = layout( spec );
    r.setDataFactory( new org.pentaho.reporting.engine.classic.core.TableDataFactory( "default", rows ) );
    r.setQuery( "default" );
    java.io.ByteArrayOutputStream html = new java.io.ByteArrayOutputStream();
    org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil.createStreamHTML( r, html );
    String out = html.toString( java.nio.charset.StandardCharsets.UTF_8 ).replaceAll( "\\s+", " " );
    assertTrue( out.contains( "Territory: APAC" ), "group header" );
    assertTrue( out.contains( "Country: Japan" ), "nested group header" );
    assertTrue( out.contains( "APAC total" ), "group summary label" );
    assertTrue( out.contains( "$1,500.50" ), "APAC sales total" );
    assertTrue( out.contains( "$2,000.50" ), "EMEA sales total" );
    assertTrue( out.contains( "Grand total" ) );
    assertTrue( out.contains( "$3,501.00" ), "grand total" );
    assertTrue( out.contains( "Sales" ), "column header" );
    assertTrue( out.contains( "$1,000.25" ), "detail cells use the column's number format" );
    assertEquals( 1, out.split( ">Product line<", -1 ).length - 1, "column header printed once" );
    assertFalse( out.contains( "Japan total" ), "Country has showSummary=false" );
  }

  @Test
  void paramFormulas() {
    assertEquals( "IN([C.S];[param:f_1])", MqlFormula.buildParam( "[C.S]", "IN", "f_1" ) );
    assertEquals( "NOT(IN([C.S];[param:f_1]))", MqlFormula.buildParam( "[C.S]", "NOT_EQUAL", "f_1" ) );
    assertEquals( "[C.N] >= [param:p]", MqlFormula.buildParam( "[C.N]", "GTE", "p" ) );
    assertNull( MqlFormula.buildParam( "[C.S]", "CONTAINS", "p" ) );
    assertNull( MqlFormula.buildParam( "[C.S]", "BETWEEN", "p" ) );
    // A name that could break out of the reference is never used as a parameter.
    assertNull( MqlFormula.buildParam( "[C.S]", "IN", "x];[param:y" ) );
  }

  @Test
  void formats() {
    assertEquals( "#,##0.0%", ReportCompiler.dataFormat( Json.parse( "{\"category\":\"percent\",\"decimals\":1}" ), "NUMERIC" ) );
    assertEquals( "#,##0", ReportCompiler.dataFormat( Json.parse( "{\"category\":\"number\",\"decimals\":0}" ), "NUMERIC" ) );
    assertNull( ReportCompiler.dataFormat( Json.parse( "{\"category\":\"default\"}" ), "NUMERIC" ) );
    assertNull( ReportCompiler.dataFormat( Json.parse( "{\"category\":\"number\"}" ), "STRING" ) );
    assertEquals( "yyyy-MM-dd", ReportCompiler.dataFormat( Json.parse( "{\"date\":\"iso\"}" ), "DATE" ) );
    assertEquals( "MMMM d, yyyy", ReportCompiler.dataFormat( Json.parse( "{\"date\":\"long\"}" ), "DATE" ) );
  }

  @Test
  void rejectsReportsThatCannotCompile() {
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.checkCompilable( Json.parse( "{\"kind\":\"analysis\"}" ) ) );
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.checkCompilable( Json.parse( "{\"kind\":\"report\",\"columns\":[{}]}" ) ) );
    assertThrows( Json.BadRequest.class, () -> ReportCompiler.checkCompilable(
      Json.parse( "{\"kind\":\"report\",\"columns\":[],\"exec\":{\"query\":{}}}" ) ) );
  }

  @Test
  void captionsCannotInjectFieldReferences() {
    assertEquals( "Cost $ (x)", ReportCompiler.escapeMessage( "Cost $(x)" ) );
  }

  private static Color headerBg( String template ) {
    return (Color) ( (Band) layout( withTemplate( template ) ).getPageHeader().getElement( 0 ) ).getStyle()
      .getStyleProperty( ElementStyleKeys.BACKGROUND_COLOR );
  }

  private static JsonNode withTemplate( String template ) {
    return Json.parse( FLAT.toString().replace( "\"template\":\"clean\"", "\"template\":\"" + template + "\"" ) );
  }

  private static List<JsonNode> list( JsonNode arr ) {
    List<JsonNode> out = new ArrayList<>();
    arr.forEach( out::add );
    return out;
  }

  private static MetadataResource.Prompt prompt( String name, MqlFormula.Kind kind, boolean multi, List<String> d )
    throws Exception {
    Constructor<MetadataResource.Prompt> c = MetadataResource.Prompt.class
      .getDeclaredConstructor( String.class, MqlFormula.Kind.class, boolean.class, List.class );
    c.setAccessible( true );
    return c.newInstance( name, kind, multi, d );
  }

  /** Review of #12: a group shown as a column hides its header band, which may have no elements. */
  @Test
  void groupAsColumnWithAnEmptyHeader() {
    MasterReport report = new MasterReport();
    RelationalGroup empty = new RelationalGroup();
    ReportCompiler.groupOptions( report, empty, Json.parse( "{\"column\":\"T\",\"layout\":\"column\"}" ), 0 );
    assertEquals( 0f, empty.getHeader().getStyle().getStyleProperty( ElementStyleKeys.MIN_HEIGHT ) );
    RelationalGroup two = new RelationalGroup();
    two.getHeader().addElement( new Element() );
    two.getHeader().addElement( new Element() );
    ReportCompiler.groupOptions( report, two, Json.parse( "{\"column\":\"T\",\"layout\":\"column\"}" ), 0 );
    assertFalse( two.getHeader().getElement( 0 ).isVisible() );
    assertFalse( two.getHeader().getElement( 1 ).isVisible() );
  }
}
