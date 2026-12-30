/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-4.2 (CWBA-252): the parameter preview. Product Sales' cascade (product line → products) works; the edited
 * parameter list is checked as a save checks it; values from the browser are converted to their types; list queries
 * run only under the data source rules.
 */
class ParameterPreviewTest {
  static final String CORE = ParameterAttributeNames.Core.NAMESPACE;
  static byte[] productSales;
  static final String DB = "jdbc:hsqldb:mem:rd42products";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    // CWBA-298: the engine refuses embedded in-memory databases unless trusted; the plugin's own rules still apply
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
    productSales = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Product Sales.prpt" ).toPath() );
    Class.forName( "org.hsqldb.jdbc.JDBCDriver" );
    try ( Connection c = DriverManager.getConnection( DB, "SA", "" ); Statement s = c.createStatement() ) {
      s.execute( "DROP TABLE PRODUCTS IF EXISTS" );
      s.execute( "CREATE TABLE PRODUCTS (PRODUCTCODE VARCHAR(20), PRODUCTNAME VARCHAR(80), PRODUCTLINE VARCHAR(40))" );
      s.execute( "INSERT INTO PRODUCTS VALUES ('S10_1949', '1952 Alpine Renault 1300', 'Classic Cars'), ('S10_4757', '1972 Alfa Romeo GTA', 'Classic Cars'),"
        + " ('S10_1678', '1969 Harley Davidson Ultimate Chopper', 'Motorcycles'), ('S10_2016', '1996 Moto Guzzi 1100i', 'Motorcycles'),"
        + " ('S18_3029', '1999 Yamaha Speed Boat', 'Ships')" );
    }
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.approvedJndi = n -> n.equals( "SampleData" );
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    MdxSources.approvedCatalogs = List::of;
  }

  @AfterEach
  void reset() {
    author();
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
  }

  /** Product Sales with its SQL source on the in-memory products table (in-memory HSQLDB is for administrators). */
  static MasterReport productSales() throws Exception {
    MasterReport r = DocumentIO.parse( productSales );
    for ( var df : ReportData.sources( r.getDataFactory() ) ) {
      if ( df instanceof SQLReportDataFactory ) {
        DriverConnectionProvider c = new DriverConnectionProvider();
        c.setDriver( "org.hsqldb.jdbc.JDBCDriver" );
        c.setUrl( DB );
        c.setProperty( "user", "SA" );
        c.setProperty( "password", "" );
        ( (SQLReportDataFactory) df ).setConnectionProvider( c );
      }
    }
    return r;
  }

  static ObjectNode values( String... kv ) {
    ObjectNode v = Json.MAPPER.createObjectNode();
    for ( int i = 0; i < kv.length; i += 2 ) {
      v.put( kv[ i ], kv[ i + 1 ] );
    }
    return v;
  }

  static JsonNode param( ObjectNode panel, String name ) {
    for ( JsonNode p : panel.get( "parameters" ) ) {
      if ( p.get( "name" ).asText().equals( name ) ) {
        return p;
      }
    }
    throw new IllegalArgumentException( name );
  }

  static List<String> choices( JsonNode p ) {
    List<String> out = new ArrayList<>();
    p.get( "choices" ).forEach( c -> out.add( c.get( "value" ).asText() ) );
    return out;
  }

  /** Acceptance: Product Sales' cascade works in the preview. */
  @Test
  void productSalesCascades() throws Exception {
    ConnectionRules.admin = () -> true;
    MasterReport r = productSales();
    // the stored defaults: Classic Cars and one of its products
    ObjectNode first = ParameterPreview.panel( r, null, null );
    JsonNode line = param( first, "PROD_LINE" );
    assertEquals( List.of( "Classic Cars", "Motorcycles", "Ships", "Planes" ), choices( line ), first.toString() );
    assertEquals( "Line", line.get( "label" ).asText() );
    assertEquals( "togglebutton", line.get( "renderType" ).asText() );
    assertEquals( "[\"Classic Cars\"]", line.get( "value" ).toString() );
    JsonNode product = param( first, "PROD_CODE" );
    assertEquals( List.of( "S10_1949", "S10_4757" ), choices( product ), first.toString() );
    assertEquals( "1952 Alpine Renault 1300", product.get( "choices" ).get( 0 ).get( "label" ).asText() );
    assertEquals( "[\"S10_1949\"]", product.get( "value" ).toString() );
    assertFalse( product.has( "error" ) );

    // another line: the product list follows it, and the old product isn't one of the choices any more
    ObjectNode moto = ParameterPreview.panel( r, null, values( "PROD_LINE", "Motorcycles" ) );
    JsonNode products = param( moto, "PROD_CODE" );
    assertEquals( List.of( "S10_1678", "S10_2016" ), choices( products ), moto.toString() );
    assertTrue( products.get( "error" ).asText().contains( "isn't one of the choices" ), moto.toString() );

    // a product of that line is fine
    ObjectNode chosen = ParameterPreview.panel( r, null, values( "PROD_LINE", "Motorcycles", "PROD_CODE", "S10_2016" ) );
    assertFalse( param( chosen, "PROD_CODE" ).has( "error" ), chosen.toString() );
    assertEquals( "[\"S10_2016\"]", param( chosen, "PROD_CODE" ).get( "value" ).toString() );

    // the browser's value is only a parameter value: SQL in it is a value that matches nothing
    ObjectNode injected = ParameterPreview.panel( r, null, values( "PROD_LINE", "x' OR '1'='1" ) );
    assertEquals( List.of(), choices( param( injected, "PROD_CODE" ) ), injected.toString() );
    assertTrue( param( injected, "PROD_LINE" ).get( "error" ).asText().contains( "isn't one of the choices" ) );
  }

  /** The edited (unsaved) parameter list is previewed, checked as a save checks it. */
  @Test
  void theEditedParameterListIsPreviewedAfterTheSaveChecks() throws Exception {
    ConnectionRules.admin = () -> true;
    MasterReport r = productSales();
    ObjectNode doc = DocumentSaveTest.doc( productSales );
    ArrayNode ps = (ArrayNode) doc.get( "parameters" );
    ObjectNode code = (ObjectNode) ps.get( 1 );
    ( (ObjectNode) code.with( "attributes" ).with( CORE ) ).put( "label", "Which product" );
    ( (ObjectNode) code.with( "attributes" ).with( CORE ) ).put( "autofill-selection", "true" );
    code.remove( "defaultValue" );
    ObjectNode out = ParameterPreview.panel( r, ps, values( "PROD_LINE", "Ships" ) );
    JsonNode p = param( out, "PROD_CODE" );
    assertEquals( "Which product", p.get( "label" ).asText() );
    assertEquals( "[\"S18_3029\"]", p.get( "value" ).toString(), "auto-fill picks the first choice" );
    // nothing is changed in the stored report
    assertNull( r.getParameterDefinition().getParameterDefinition( 1 ).getParameterAttribute( CORE, "autofill-selection", null ) );

    // a list on a query the stored report doesn't have, a script attribute and an unknown type are refused
    ObjectNode bad = code.deepCopy().put( "query", "Not saved yet" );
    ArrayNode edited = ps.deepCopy();
    edited.set( 1, bad );
    assertThrows( DocumentApplier.Refused.class, () -> ParameterPreview.panel( r, edited, null ) );
    ArrayNode typed = ps.deepCopy();
    ( (ObjectNode) typed.get( 1 ) ).put( "valueType", "java.io.File" );
    assertThrows( DocumentApplier.Refused.class, () -> ParameterPreview.panel( r, typed, null ) );
    ArrayNode html = ps.deepCopy();
    ( (ObjectNode) html.get( 1 ).with( "attributes" ) ).putObject( "http://reporting.pentaho.org/namespaces/engine/parameter-attributes/html" )
      .put( "onchange", "alert(1)" );
    assertThrows( DocumentApplier.Refused.class, () -> ParameterPreview.panel( r, html, null ) );
  }

  /**
   * CWBA-1274: a list on a query added since the last save previews with a note, not a refusal, and the other
   * parameters still preview; the name must be one of the browser's edited data sources' queries.
   */
  @Test
  void aListOnAQueryAddedSinceTheSaveGetsANote() throws Exception {
    ConnectionRules.admin = () -> true;
    MasterReport r = productSales();
    ObjectNode doc = DocumentSaveTest.doc( productSales );
    ArrayNode ps = ( (ArrayNode) doc.get( "parameters" ) ).deepCopy();
    ( (ObjectNode) ps.get( 1 ) ).put( "query", "Months" );
    // without the name among the edited sources' queries it is refused, as before
    assertThrows( DocumentApplier.Refused.class, () -> ParameterPreview.panel( r, ps, null ) );

    ArrayNode sources = ( (ArrayNode) doc.at( "/report/dataSources" ) ).deepCopy();
    ( (ArrayNode) sources.get( 0 ).get( "queries" ) ).add( "Months" );
    ObjectNode out = ParameterPreview.panel( r, ps, null, new LinkedHashMap<>(), DesignerFieldsResource.queryNames( sources ) );
    JsonNode code = param( out, "PROD_CODE" );
    assertTrue( code.get( "note" ).asText().contains( "Months, a query added since the report was saved" ), out.toString() );
    assertEquals( 0, code.get( "choices" ).size() );
    assertFalse( code.has( "error" ), out.toString() );
    assertEquals( List.of( "Classic Cars", "Motorcycles", "Ships", "Planes" ), choices( param( out, "PROD_LINE" ) ), "the other lists still run" );
  }

  /**
   * CWBA-1274 guard: the browser's data sources give names only. An edited source whose query of the same name has
   * other SQL and another connection runs nothing of it: the list shows the stored query's values, and a query only
   * the browser has isn't run at all.
   */
  @Test
  void theBrowsersDataSourcesRunNothing() throws Exception {
    ConnectionRules.admin = () -> true;
    MasterReport r = productSales();
    ObjectNode doc = DocumentSaveTest.doc( productSales );
    ArrayNode ps = (ArrayNode) doc.get( "parameters" );
    String stored = ps.get( 1 ).get( "query" ).asText();
    List<String> expected = choices( param( ParameterPreview.panel( r, ps, null ), "PROD_CODE" ) );
    assertFalse( expected.isEmpty() );

    ArrayNode sources = ( (ArrayNode) doc.at( "/report/dataSources" ) ).deepCopy();
    ObjectNode src = (ObjectNode) sources.get( 0 );
    ObjectNode sql = src.with( "sql" );
    sql.putObject( "connection" ).put( "kind", "jdbc" ).put( "driver", "org.hsqldb.jdbc.JDBCDriver" )
      .put( "url", "jdbc:hsqldb:mem:cwba1274other" ).put( "user", "SA" ).put( "password", "" );
    sql.with( "texts" ).put( stored, "SELECT 'FROM_BROWSER' AS PRODUCTCODE, 'x' AS PRODUCTNAME FROM PRODUCTS" );
    sql.with( "texts" ).put( "Only in the browser", "SELECT 'FROM_BROWSER' AS PRODUCTCODE FROM PRODUCTS" );
    ( (ArrayNode) src.get( "queries" ) ).add( "Only in the browser" );
    ArrayNode edited = ps.deepCopy();
    ObjectNode out = ParameterPreview.panel( r, edited, null, new LinkedHashMap<>(), DesignerFieldsResource.queryNames( sources ) );
    assertEquals( expected, choices( param( out, "PROD_CODE" ) ), "the stored query ran, not the browser's text" );

    ( (ObjectNode) edited.get( 1 ) ).put( "query", "Only in the browser" );
    ObjectNode other = ParameterPreview.panel( r, edited, null, new LinkedHashMap<>(), DesignerFieldsResource.queryNames( sources ) );
    JsonNode code = param( other, "PROD_CODE" );
    assertEquals( 0, code.get( "choices" ).size(), other.toString() );
    assertFalse( other.toString().contains( "FROM_BROWSER" ), other.toString() );
    // nothing in the stored report changed
    assertFalse( List.of( ReportData.queryNames( r ).toArray() ).contains( "Only in the browser" ) );
  }

  /** CWBA-1274: the names are checked: a list of sources, names as short texts. */
  @Test
  void theBrowsersQueryNamesAreChecked() {
    assertTrue( DesignerFieldsResource.queryNames( null ).isEmpty() );
    assertEquals( Set.of( "A", "B" ), DesignerFieldsResource.queryNames( Json.MAPPER.createArrayNode()
      .add( Json.MAPPER.createObjectNode().set( "queries", Json.MAPPER.createArrayNode().add( "A" ).add( "B" ) ) ) ) );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerFieldsResource.queryNames( Json.MAPPER.createObjectNode() ) );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerFieldsResource.queryNames( Json.MAPPER.createArrayNode()
      .add( Json.MAPPER.createObjectNode().set( "queries", Json.MAPPER.createArrayNode().add( 7 ) ) ) ) );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerFieldsResource.queryNames( Json.MAPPER.createArrayNode()
      .add( Json.MAPPER.createObjectNode().set( "queries", Json.MAPPER.createArrayNode().add( "x".repeat( 201 ) ) ) ) ) );
  }

  /** Values from the browser are converted to their parameters' declared types; bad ones are errors, not used. */
  @Test
  void valuesAreConvertedToTheirDeclaredTypes() {
    MasterReport r = new MasterReport();
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    PlainParameter n = new PlainParameter( "N", Integer.class );
    n.setMandatory( true );
    def.addParameterDefinition( n );
    def.addParameterDefinition( new PlainParameter( "D", java.util.Date.class ) );
    def.addParameterDefinition( new PlainParameter( "MULTI", Integer[].class ) );
    PlainParameter b = new PlainParameter( "B", String.class );
    b.setParameterAttribute( CORE, ParameterAttributeNames.Core.DEFAULT_VALUE_FORMULA, "=[N] * 2 & \"x\"" );
    def.addParameterDefinition( b );
    PlainParameter post = new PlainParameter( "P", String.class );
    post.setParameterAttribute( CORE, ParameterAttributeNames.Core.POST_PROCESSOR_FORMULA, "=UPPER([P])" );
    def.addParameterDefinition( post );
    r.setParameterDefinition( def );

    ObjectNode ok = ParameterPreview.panel( r, null, Json.MAPPER.createObjectNode().put( "N", " 12 " ).put( "D", "2026-12-10" ).put( "P", "abc" )
      .set( "MULTI", Json.MAPPER.createArrayNode().add( "1" ).add( "2" ) ) );
    assertEquals( "[\"12\"]", param( ok, "N" ).get( "value" ).toString(), ok.toString() );
    assertEquals( "[\"2026-12-10T00:00:00.000\"]", param( ok, "D" ).get( "value" ).toString() );
    assertEquals( "[\"1\",\"2\"]", param( ok, "MULTI" ).get( "value" ).toString() );
    assertEquals( "[\"24x\"]", param( ok, "B" ).get( "value" ).toString(), "a default formula sees the values before it" );
    assertEquals( "[\"ABC\"]", param( ok, "P" ).get( "value" ).toString(), "the post-processing formula runs" );

    ObjectNode bad = ParameterPreview.panel( r, null, Json.MAPPER.createObjectNode().put( "N", "12; DROP TABLE X" ).put( "D", "yesterday" )
      .set( "MULTI", Json.MAPPER.createArrayNode().add( "1" ).add( "two" ) ) );
    assertTrue( param( bad, "N" ).get( "error" ).asText().contains( "isn't a Integer" ), bad.toString() );
    assertEquals( "[]", param( bad, "N" ).get( "value" ).toString(), "a value that doesn't convert isn't used" );
    assertTrue( param( bad, "D" ).has( "error" ) );
    assertTrue( param( bad, "MULTI" ).has( "error" ) );
    // missing mandatory value
    ObjectNode none = ParameterPreview.panel( r, null, null );
    assertEquals( "A value is required", param( none, "N" ).get( "error" ).asText() );

    // bounds: a value's length, the number of values, the shape
    assertTrue( param( ParameterPreview.panel( r, null, values( "P", "x".repeat( ParameterPreview.MAX_TEXT + 1 ) ) ), "P" ).get( "error" ).asText().contains( "at most" ) );
    ArrayNode many = Json.MAPPER.createArrayNode();
    for ( int i = 0; i <= ParameterPreview.MAX_VALUES; i++ ) {
      many.add( "1" );
    }
    assertTrue( param( ParameterPreview.panel( r, null, Json.MAPPER.createObjectNode().set( "MULTI", many ) ), "MULTI" ).get( "error" ).asText().contains( "At most" ) );
    assertTrue( param( ParameterPreview.panel( r, null, Json.MAPPER.createObjectNode().set( "N", many ) ), "N" ).get( "error" ).asText().contains( "one value" ) );
    assertThrows( DocumentApplier.Refused.class, () -> ParameterPreview.panel( r, null, Json.MAPPER.createArrayNode() ) );
  }

  /** A list's query runs only under the data source rules; a refused one is a note on its list, never run. */
  @Test
  void listQueriesFollowTheDataSourceRules() throws Exception {
    // in-memory HSQLDB: the JDBC policy refuses it for authors who aren't administrators
    JsonNode policy = param( ParameterPreview.panel( productSales(), null, null ), "PROD_CODE" );
    assertTrue( policy.get( "note" ).asText().contains( "isn't opened" ), policy.toString() );
    assertEquals( 0, policy.get( "choices" ).size() );

    // JNDI: only approved connections
    MasterReport jndi = DocumentIO.parse( productSales );
    ConnectionRules.approvedJndi = n -> false;
    JsonNode unapproved = param( ParameterPreview.panel( jndi, null, null ), "PROD_CODE" );
    assertTrue( unapproved.get( "note" ).asText().contains( "isn't approved" ), unapproved.toString() );

    // the query guard on the stored text, for authors who aren't administrators
    ConnectionRules.approvedJndi = n -> true;
    for ( String[] q : new String[][] { { "SELECT PRODUCTCODE, PRODUCTNAME FROM PRODUCTS -- x", "Comments" },
      { "SELECT LOAD_FILE('/etc/passwd') AS PRODUCTCODE FROM PRODUCTS", "LOAD_FILE" },
      { "SELECT 'a\\'' AS PRODUCTCODE, LOAD_FILE('/etc/passwd'), '' AS x FROM PRODUCTS", "backslash" },
      { "DELETE FROM PRODUCTS", "SELECT" },
      { "SELECT PRODUCTCODE FROM PRODUCTS WHERE PRODUCTLINE = ${NOT_A_PARAMETER}", "not a declared parameter" } } ) {
      MasterReport r = DocumentIO.parse( productSales );
      sql( r ).setQuery( "Product_List", q[ 0 ], null, null );
      JsonNode p = param( ParameterPreview.panel( r, null, null ), "PROD_CODE" );
      assertTrue( p.path( "note" ).asText().toLowerCase().contains( q[ 1 ].toLowerCase() ), q[ 0 ] + " → " + p );
    }

    // scripts aren't run
    MasterReport scripted = DocumentIO.parse( productSales );
    sql( scripted ).setQuery( "Product_List", sql( scripted ).getQuery( "Product_List" ), "groovy", "return query" );
    assertTrue( param( ParameterPreview.panel( scripted, null, null ), "PROD_CODE" ).get( "note" ).asText().contains( "script" ) );

    // data source types the designer doesn't run aren't asked
    DesignerFields.queryable = c -> false;
    JsonNode other = param( ParameterPreview.panel( productSales(), null, null ), "PROD_LINE" );
    assertTrue( other.get( "note" ).asText().contains( "doesn't run" ), other.toString() );
  }

  /** Only the first MAX_CHOICES values are shown, and a longer list is marked. */
  @Test
  void longListsAreCut() {
    MasterReport r = new MasterReport();
    DefaultTableModel t = new DefaultTableModel( new String[] { "K" }, 0 );
    for ( int i = 0; i < ParameterPreview.MAX_CHOICES + 20; i++ ) {
      t.addRow( new Object[] { i } );
    }
    r.setDataFactory( new TableDataFactory( "many", t ) );
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    def.addParameterDefinition( new DefaultListParameter( "many", "K", "K", "L", false, true, Integer.class ) );
    r.setParameterDefinition( def );
    JsonNode p = param( ParameterPreview.panel( r, null, values( "L", String.valueOf( ParameterPreview.MAX_CHOICES + 10 ) ) ), "L" );
    assertEquals( ParameterPreview.MAX_CHOICES, p.get( "choices" ).size() );
    assertTrue( p.get( "more" ).asBoolean() );
    assertFalse( p.has( "error" ), "a value past the shown choices isn't refused: the list is cut" );
  }

  static SQLReportDataFactory sql( MasterReport r ) {
    for ( var df : ReportData.sources( r.getDataFactory() ) ) {
      if ( df instanceof SQLReportDataFactory ) {
        return (SQLReportDataFactory) df;
      }
    }
    throw new IllegalStateException();
  }
}
