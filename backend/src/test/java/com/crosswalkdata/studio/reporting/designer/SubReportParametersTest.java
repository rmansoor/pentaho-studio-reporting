/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;

import java.util.Locale;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** RD-6.2 (CWBA-258): a sub-report's imported and exported parameters, edited, saved and run in the preview. */
class SubReportParametersTest {
  private final java.util.function.Supplier<Boolean> admin = ConnectionRules.admin;

  @BeforeEach
  void boot() throws Exception {
    SubReportInsertTest.boot();
    ReportPreviewTest.boot();
    ParameterPreviewTest.boot();
    ConnectionRules.policy = com.crosswalkdata.studio.reporting.sources.JdbcPolicy::defaults;
    ConnectionRules.admin = () -> true; // in-memory HSQLDB
  }

  @AfterEach
  void back() {
    ConnectionRules.admin = admin;
  }

  static ObjectNode mapping( ObjectNode sub, String list, String name, String alias ) {
    return sub.withArray( list ).addObject().put( "name", name ).put( "alias", alias );
  }

  /** One row a product line, and a query for a sub-report: the products of the line it is given. */
  static byte[] lines() throws Exception {
    MasterReport samples = ParameterPreviewTest.productSales();
    SQLReportDataFactory sql = ParameterPreviewTest.sql( samples );
    sql.setQuery( "lines", "SELECT DISTINCT PRODUCTLINE AS NAME FROM PRODUCTS WHERE PRODUCTLINE IN ('Classic Cars', 'Motorcycles') ORDER BY 1", null, null );
    sql.setQuery( "products", "SELECT PRODUCTNAME FROM PRODUCTS WHERE PRODUCTLINE = ${LINE} ORDER BY 1", null, null );
    MasterReport r = ReportPreviewTest.report( 0 );
    r.setDataFactory( samples.getDataFactory() );
    r.setQuery( "lines" );
    r.getReportFooter().addElement( ReportPreviewTest.element( new TextFieldType(), "field", "LINE" ) );
    return DocumentWriter.write( r );
  }

  static ObjectNode details( JsonNode doc ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> "itemband".equals( n.path( "type" ).asText() ) );
  }

  /** The report with a new inline sub-report of the products in its details. */
  static byte[] with( Consumer<ObjectNode> mappings ) throws Exception {
    byte[] stored = lines();
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode sub = SubReportInsertTest.skeleton( "Products" );
    sub.put( "query", "products" );
    sub.with( "styles" ).put( "y", "40.0" ); // below the line's name: HTML output leaves out elements that overlap
    DocumentSaveTest.find( sub, n -> "new:Products-field".equals( n.path( "id" ).asText() ) ).with( "attributes" )
      .fields().forEachRemaining( ns -> ( (ObjectNode) ns.getValue() ).replace( "field", sub.textNode( "PRODUCTNAME" ) ) );
    mappings.accept( sub );
    details( doc ).withArray( "children" ).add( sub );
    return DocumentSave.save( stored, doc );
  }

  static String preview( byte[] prpt ) throws Exception {
    return ReportPreviewTest.text( ReportPreviewTest.render( prpt, null, 0 ) );
  }

  static JsonNode sub( byte[] prpt ) throws Exception {
    return SubReportTabTest.subReports( DocumentReader.read( DocumentIO.parse( prpt ), Locale.US ).get( "report" ), new java.util.ArrayList<>() ).get( 0 );
  }

  /** The acceptance: each master row's sub-report has that row's products only. */
  @Test
  void anInlineSubReportIsFilteredByTheMasterRow() throws Exception {
    byte[] prpt = with( s -> mapping( s, "inputMappings", "NAME", "LINE" ) );
    String text = preview( prpt );
    int cars = text.indexOf( "Classic Cars" );
    int bikes = text.indexOf( "Motorcycles" );
    int renault = text.indexOf( "1952 Alpine Renault 1300" );
    int guzzi = text.indexOf( "1996 Moto Guzzi 1100i" );
    assertTrue( cars >= 0 && cars < renault && renault < bikes && bikes < guzzi, text );
    assertEquals( renault, text.lastIndexOf( "1952 Alpine Renault 1300" ), "once, under its own line" );
    assertEquals( guzzi, text.lastIndexOf( "1996 Moto Guzzi 1100i" ), "once, under its own line" );
    assertEquals( "[{\"name\":\"NAME\",\"alias\":\"LINE\"}]", sub( prpt ).get( "inputMappings" ).toString() );

    // without it nothing matches: the filter is the import's doing
    assertFalse( preview( with( s -> { } ) ).contains( "Renault" ) );
  }

  @Test
  void aStoredSubReportsParametersChange() throws Exception {
    byte[] prpt = with( s -> mapping( s, "inputMappings", "NAME", "WRONG" ) );
    assertFalse( preview( prpt ).contains( "Renault" ) );
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ObjectNode s = SubReportTabTest.subReports( doc.get( "report" ), new java.util.ArrayList<>() ).get( 0 );
    s.putArray( "inputMappings" );
    mapping( s, "inputMappings", "NAME", "LINE" );
    mapping( s, "exportMappings", "PRODUCTNAME", "PRODUCTNAME" );
    byte[] saved = DocumentSave.save( prpt, doc );
    String text = preview( saved );
    assertTrue( text.contains( "1952 Alpine Renault 1300" ), text );
    assertEquals( "[{\"name\":\"PRODUCTNAME\",\"alias\":\"PRODUCTNAME\"}]", sub( saved ).get( "exportMappings" ).toString() );

    // and all of them go again
    ObjectNode none = DocumentSaveTest.doc( saved );
    ObjectNode n = SubReportTabTest.subReports( none.get( "report" ), new java.util.ArrayList<>() ).get( 0 );
    n.putArray( "inputMappings" );
    n.putArray( "exportMappings" );
    JsonNode left = sub( DocumentSave.save( saved, none ) );
    assertEquals( 0, left.get( "inputMappings" ).size() + left.get( "exportMappings" ).size() );
  }

  /** The parent prints a value the sub-report worked out, after it. */
  @Test
  void theParentReadsWhatASubReportExports() throws Exception {
    String before = preview( with( s -> mapping( s, "inputMappings", "NAME", "LINE" ) ) );
    String after = preview( with( s -> {
      mapping( s, "inputMappings", "NAME", "LINE" );
      mapping( s, "exportMappings", "LINE", "LINE" );
    } ) );
    assertEquals( count( before, "Motorcycles" ) + 1, count( after, "Motorcycles" ), after );
    assertTrue( after.endsWith( "Motorcycles" ), after );
  }

  /** A renamed export, or one of every field, that Report Designer made stays in the file. */
  @Test
  void storedExportsAreKept() throws Exception {
    byte[] prpt = with( s -> { } );
    MasterReport r = DocumentIO.parse( prpt );
    org.pentaho.reporting.engine.classic.core.SubReport stored = (org.pentaho.reporting.engine.classic.core.SubReport) r.getItemBand().getElement( r.getItemBand().getElementCount() - 1 );
    stored.addExportParameter( "LAST", "LINE" );
    stored.addExportParameter( "*", "*" );
    byte[] file = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( file );
    mapping( SubReportTabTest.subReports( doc.get( "report" ), new java.util.ArrayList<>() ).get( 0 ), "exportMappings", "PRODUCTNAME", "PRODUCTNAME" );
    assertEquals( 3, sub( DocumentSave.save( file, doc ) ).get( "exportMappings" ).size() );
  }

  private static int count( String text, String what ) {
    return text.split( java.util.regex.Pattern.quote( what ), -1 ).length - 1;
  }

  /** As a new one from Report Designer: everything is imported, so a query uses the parent's fields by their own names. */
  @Test
  void everythingCanBeImported() throws Exception {
    byte[] stored = with( s -> mapping( s, "inputMappings", "*", "*" ) );
    MasterReport r = DocumentIO.parse( stored );
    ParameterPreviewTest.sql( r ).setQuery( "products", "SELECT PRODUCTNAME FROM PRODUCTS WHERE PRODUCTLINE = ${NAME} ORDER BY 1", null, null );
    String text = preview( DocumentWriter.write( r ) );
    assertTrue( text.contains( "1952 Alpine Renault 1300" ) && text.contains( "1996 Moto Guzzi 1100i" ), text );
  }

  @Test
  void whatMakesNoSenseIsRefused() {
    assertRefused( "two of them set LINE", s -> {
      mapping( s, "inputMappings", "NAME", "LINE" );
      mapping( s, "inputMappings", "OTHER", "LINE" );
    } );
    assertRefused( "two of them set LAST", s -> {
      mapping( s, "exportMappings", "LAST", "LAST" );
      mapping( s, "exportMappings", "LAST", "LAST" );
    } );
    assertRefused( "can't be renamed", s -> mapping( s, "exportMappings", "LAST", "LINE" ) );
    assertRefused( "choose the fields", s -> mapping( s, "exportMappings", "*", "*" ) );
    assertRefused( "both sides", s -> mapping( s, "inputMappings", "*", "LINE" ) );
    assertRefused( "both sides", s -> mapping( s, "exportMappings", "LAST", "*" ) );
    assertRefused( "system value", s -> mapping( s, "inputMappings", "NAME", "env::username" ) );
    assertRefused( "system value", s -> mapping( s, "exportMappings", "env::roles", "env::roles" ) );
    assertRefused( "parent's field", s -> mapping( s, "inputMappings", "", "LINE" ) );
    assertRefused( "sub-report's field", s -> mapping( s, "inputMappings", "NAME", "" ) );
    assertRefused( "at most 200", s -> s.put( "inputMappings", "NAME" ) );
    assertRefused( "at most 200", s -> {
      for ( int i = 0; i <= SubReportParameters.MAX_MAPPINGS; i++ ) {
        mapping( s, "inputMappings", "NAME", "P" + i );
      }
    } );
  }

  /** A system value can be passed on, under another name. */
  @Test
  void aSystemValueIsReadNotSet() throws Exception {
    ArrayNode in = (ArrayNode) sub( with( s -> mapping( s, "inputMappings", "env::username", "WHO" ) ) ).get( "inputMappings" );
    assertEquals( "env::username", in.get( 0 ).get( "name" ).asText() );
  }

  private static void assertRefused( String why, Consumer<ObjectNode> mappings ) {
    String message = assertThrows( DocumentApplier.Refused.class, () -> with( mappings ) ).getMessage();
    assertTrue( message.contains( why ), message );
  }
}
