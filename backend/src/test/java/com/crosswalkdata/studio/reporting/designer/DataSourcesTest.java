/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.NamedStaticDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.1 (CWBA-245): the data sources panel. Sales Summary shows its queries; switching the active query changes the
 * fields; queries are added, renamed (keeping their text) and deleted on the types the web designer runs, never on
 * others; the preview shows the first rows run with the stored parameter defaults, whose formulas go through the
 * formula editor's rules.
 */
class DataSourcesTest {
  static byte[] salesSummary;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    salesSummary = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
  }

  @AfterEach
  void reset() {
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
  }

  static TableModel table( String[] names, Object[]... rows ) {
    DefaultTableModel t = new DefaultTableModel( names, 0 );
    for ( Object[] r : rows ) {
      t.addRow( r );
    }
    return t;
  }

  /** Two tables, a and b, with different columns. */
  static MasterReport twoQueries() {
    MasterReport r = new MasterReport();
    TableDataFactory df = new TableDataFactory();
    df.addTable( "a", table( new String[] { "X", "Y" }, new Object[] { "x1", 1 } ) );
    df.addTable( "b", table( new String[] { "Z" }, new Object[] { "z1" } ) );
    r.setDataFactory( df );
    r.setQuery( "a" );
    return r;
  }

  static ObjectNode report( ObjectNode doc ) {
    return (ObjectNode) doc.get( "report" );
  }

  static ObjectNode source( ObjectNode doc, int i ) {
    return (ObjectNode) doc.get( "report" ).get( "dataSources" ).get( i );
  }

  static String refusal( byte[] prpt, ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( prpt, doc ) ).getMessage();
  }

  @Test
  void salesSummaryShowsItsQueries() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( salesSummary );
    JsonNode ds = report( doc ).get( "dataSources" );
    assertEquals( 1, ds.size() );
    assertEquals( "d0", ds.get( 0 ).get( "id" ).asText() );
    assertEquals( SQLReportDataFactory.class.getName(), ds.get( 0 ).get( "class" ).asText() );
    assertEquals( "[\"Query 1\",\"TerritoryList\"]", ds.get( 0 ).get( "queries" ).toString() );
    assertTrue( ds.get( 0 ).get( "editable" ).asBoolean() );
    assertTrue( ds.get( 0 ).get( "readOnly" ).isNull() );
    assertEquals( "Query 1", report( doc ).get( "query" ).asText() );
  }

  @Test
  void switchingTheActiveQueryChangesTheFields() throws Exception {
    MasterReport r = twoQueries();
    assertTrue( DesignerFieldsTest.byName( DesignerFields.fields( r, 5000, null ) ).containsKey( "X" ) );
    Map<String, JsonNode> b = DesignerFieldsTest.byName( DesignerFields.fields( r, 5000, "b" ) );
    assertTrue( b.containsKey( "Z" ) && !b.containsKey( "X" ), b.keySet().toString() );
    assertThrows( IllegalArgumentException.class, () -> DesignerFields.fields( r, 5000, "nope" ) );
    // saved: the report's own query is b, and its fields are b's
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    report( doc ).put( "query", "b" );
    byte[] saved = DocumentSave.save( stored, doc );
    MasterReport reopened = DocumentIO.parse( saved );
    assertEquals( "b", reopened.getQuery() );
    assertTrue( DesignerFieldsTest.byName( DesignerFields.fields( reopened ) ).containsKey( "Z" ) );
    // a query no data source has is refused
    ObjectNode bad = DocumentSaveTest.doc( stored );
    report( bad ).put( "query", "nope" );
    assertTrue( refusal( stored, bad ).contains( "isn't a query" ) );
  }

  /** CWBA-425: the document that was saved is saved again, as the browser does: its attributes are still those of the opened file. */
  @Test
  void theActiveQueryAndTheLimitsStayWhenTheReportIsSavedAgain() throws Exception {
    byte[] file = DocumentWriter.write( twoQueries() );
    ObjectNode open = DocumentSaveTest.doc( file );
    report( open ).put( "query", "b" ).put( "queryLimit", 10 ).put( "queryTimeout", 5 );
    for ( String name : new String[] { "first", "second", "third" } ) {
      report( open ).put( "name", name );
      file = DocumentSave.save( file, open );
      MasterReport r = DocumentIO.parse( file );
      assertEquals( "b", r.getQuery(), name );
      assertEquals( 10, r.getQueryLimit(), name );
      assertEquals( 5, r.getQueryTimeout(), name );
    }
  }

  @Test
  void queriesAreAddedRenamedAndDeletedKeepingTheirText() throws Exception {
    MasterReport before = DocumentIO.parse( salesSummary );
    SQLReportDataFactory sql = (SQLReportDataFactory) ReportData.sources( before.getDataFactory() ).get( 0 );
    String territories = sql.getQuery( "TerritoryList" );
    ObjectNode doc = DocumentSaveTest.doc( salesSummary );
    ObjectNode s = source( doc, 0 );
    ArrayNode q = s.putArray( "queries" );
    q.add( "Query 1" ).add( "Territories" ).add( "Spare" );
    s.putObject( "renamed" ).put( "Territories", "TerritoryList" );
    byte[] saved = DocumentSave.save( salesSummary, doc );
    SQLReportDataFactory after = (SQLReportDataFactory) ReportData.sources( DocumentIO.parse( saved ).getDataFactory() ).get( 0 );
    assertEquals( List.of( "Query 1", "Spare", "Territories" ), sorted( after.getQueryNames() ) );
    assertEquals( territories, after.getQuery( "Territories" ), "a renamed query keeps its text" );
    assertEquals( "", after.getQuery( "Spare" ), "an added query is empty until its editor fills it" );
    assertEquals( sql.getQuery( "Query 1" ), after.getQuery( "Query 1" ) );
    // deleting one
    ObjectNode again = DocumentSaveTest.doc( saved );
    ArrayNode q2 = source( again, 0 ).putArray( "queries" );
    for ( String n : after.getQueryNames() ) {
      if ( !n.equals( "Spare" ) ) {
        q2.add( n );
      }
    }
    SQLReportDataFactory third = (SQLReportDataFactory) ReportData.sources( DocumentIO.parse( DocumentSave.save( saved, again ) ).getDataFactory() ).get( 0 );
    assertEquals( List.of( "Query 1", "Territories" ), sorted( third.getQueryNames() ) );
  }

  static List<String> sorted( String[] a ) {
    List<String> l = new ArrayList<>( List.of( a ) );
    l.sort( null );
    return l;
  }

  @Test
  void badEditsAreRefused() throws Exception {
    String[][] badNames = { { "" }, { " " }, { "a\u0000b" }, { "line\nbreak" }, { "n".repeat( ReportData.MAX_NAME + 1 ) }, { "Query 1", "Query 1" } };
    for ( String[] names : badNames ) {
      ObjectNode doc = DocumentSaveTest.doc( salesSummary );
      ArrayNode q = source( doc, 0 ).putArray( "queries" );
      q.add( "TerritoryList" );
      for ( String n : names ) {
        q.add( n );
      }
      assertNotNull( refusal( salesSummary, doc ), String.join( ",", names ) );
    }
    // a data source can't be added here, nor change its type
    ObjectNode doc = DocumentSaveTest.doc( salesSummary );
    ( (ArrayNode) report( doc ).get( "dataSources" ) ).addObject().put( "id", "d1" ).put( "class", SQLReportDataFactory.class.getName() ).putArray( "queries" );
    assertTrue( refusal( salesSummary, doc ).contains( "can't be added" ) );
    doc = DocumentSaveTest.doc( salesSummary );
    ( (ArrayNode) report( doc ).get( "dataSources" ) ).addObject().put( "id", "new" ).put( "class", "org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory" );
    assertTrue( refusal( salesSummary, doc ).contains( "can't be added" ) );
    doc = DocumentSaveTest.doc( salesSummary );
    source( doc, 0 ).put( "class", TableDataFactory.class.getName() );
    assertTrue( refusal( salesSummary, doc ).contains( "type" ) );
  }

  @Test
  void sourcesTheWebDoesntRunAreKeptAsTheyAre() throws Exception {
    MasterReport r = twoQueries();
    NamedStaticDataFactory other = new NamedStaticDataFactory();
    other.setQuery( "s", "org.example.Static#table()" );
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( r.getDataFactory() );
    c.add( other );
    r.setDataFactory( c );
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    assertFalse( source( doc, 1 ).get( "editable" ).asBoolean() );
    assertFalse( source( doc, 1 ).get( "readOnly" ).isNull() );
    // its queries can't be changed
    source( doc, 1 ).putArray( "queries" ).add( "renamed" );
    assertTrue( refusal( stored, doc ).contains( "kept as they are" ) );
    // nor can it be deleted
    doc = DocumentSaveTest.doc( stored );
    ( (ArrayNode) report( doc ).get( "dataSources" ) ).remove( 1 );
    assertTrue( refusal( stored, doc ).contains( "kept as it is" ) );
    // a source the web runs can be deleted, and the other stays
    doc = DocumentSaveTest.doc( stored );
    ( (ArrayNode) report( doc ).get( "dataSources" ) ).remove( 0 );
    report( doc ).putNull( "query" );
    MasterReport after = DocumentIO.parse( DocumentSave.save( stored, doc ) );
    List<org.pentaho.reporting.engine.classic.core.DataFactory> left = ReportData.sources( after.getDataFactory() );
    assertEquals( 1, left.size() );
    assertEquals( NamedStaticDataFactory.class, left.get( 0 ).getClass() );
  }

  /** A data source that filters its rows by the REGION parameter, as a SQL query with ${REGION} would. */
  public static class RegionTestDataFactory extends TableDataFactory {
    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TableDataFactory.class.getName() );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      TableModel all = super.queryData( query, parameters );
      Object region = parameters.get( "REGION" );
      DefaultTableModel out = new DefaultTableModel( new String[] { "REGION", "SALES", "PHOTO", "NOTE" }, 0 );
      for ( int r = 0; r < all.getRowCount(); r++ ) {
        if ( all.getValueAt( r, 0 ).equals( region ) ) {
          out.addRow( new Object[] { all.getValueAt( r, 0 ), all.getValueAt( r, 1 ), all.getValueAt( r, 2 ), all.getValueAt( r, 3 ) } );
        }
      }
      return out;
    }
  }

  static MasterReport regional( String defaultValue, String formula, int rows ) {
    MasterReport r = new MasterReport();
    RegionTestDataFactory df = new RegionTestDataFactory();
    DefaultTableModel t = new DefaultTableModel( new String[] { "REGION", "SALES", "PHOTO", "NOTE" }, 0 );
    for ( int i = 0; i < rows; i++ ) {
      t.addRow( new Object[] { i % 2 == 0 ? "EMEA" : "APAC", new java.math.BigDecimal( i + ".50" ), new byte[] { 1, 2 }, "n".repeat( 500 ) } );
    }
    df.addTable( "sales", t );
    r.setDataFactory( df );
    r.setQuery( "sales" );
    PlainParameter p = new PlainParameter( "REGION", String.class );
    p.setDefaultValue( defaultValue );
    if ( formula != null ) {
      p.setParameterAttribute( ParameterAttributeNames.Core.NAMESPACE, ParameterAttributeNames.Core.DEFAULT_VALUE_FORMULA, formula );
    }
    DefaultParameterDefinition params = new DefaultParameterDefinition();
    params.addParameterDefinition( p );
    r.setParameterDefinition( params );
    DesignerFields.queryable = c -> c.equals( RegionTestDataFactory.class.getName() );
    return r;
  }

  @Test
  void thePreviewRunsWithTheStoredParameterDefaults() {
    ObjectNode out = DesignerFields.preview( regional( "APAC", null, 10 ), "sales", DesignerFields.PREVIEW_ROWS );
    assertFalse( out.has( "error" ), out.toString() );
    assertEquals( "[\"REGION\",\"SALES\",\"PHOTO\",\"NOTE\"]", names( out.get( "columns" ) ) );
    assertEquals( 5, out.get( "rows" ).size() );
    for ( JsonNode row : out.get( "rows" ) ) {
      assertEquals( "APAC", row.get( 0 ).asText() );
      assertEquals( "(binary)", row.get( 2 ).asText(), "binary values aren't sent" );
      assertEquals( DesignerFields.PREVIEW_CELL + 1, row.get( 3 ).asText().length(), "long values are cut" );
    }
    assertEquals( "1.50", out.get( "rows" ).get( 0 ).get( 1 ).asText() );
    assertFalse( out.get( "more" ).asBoolean() );
    // the formula editor's first row has the same data (the live check found it empty before)
    assertEquals( "APAC", DesignerFields.firstRow( regional( "APAC", null, 10 ) ).get( "REGION" ) );
  }

  @Test
  void thePreviewShowsAtMostAHundredRows() {
    ObjectNode out = DesignerFields.preview( regional( "EMEA", null, 1000 ), "sales", 5000 );
    assertEquals( DesignerFields.PREVIEW_ROWS, out.get( "rows" ).size() );
    assertTrue( out.get( "more" ).asBoolean() );
    assertThrows( IllegalArgumentException.class, () -> DesignerFields.preview( regional( "EMEA", null, 1 ), "other", 10 ) );
  }

  @Test
  void defaultFormulasGoThroughTheFormulaRules() {
    // an allowed formula gives the default
    ObjectNode ok = DesignerFields.preview( regional( "APAC", "=\"EM\" & \"EA\"", 10 ), "sales", 100 );
    assertEquals( "EMEA", ok.get( "rows" ).get( 0 ).get( 0 ).asText(), ok.toString() );
    assertEquals( 0, ok.get( "notes" ).size() );
    // refused functions aren't run: the stored default is used, with a note
    for ( String refused : new String[] { "=SINGLEVALUEQUERY(\"sales\";\"REGION\")", "=MULTIVALUEQUERY(\"sales\";\"REGION\")" } ) {
      ObjectNode out = DesignerFields.preview( regional( "APAC", refused, 10 ), "sales", 100 );
      assertEquals( "APAC", out.get( "rows" ).get( 0 ).get( 0 ).asText(), refused );
      assertTrue( out.get( "notes" ).get( 0 ).asText().contains( "isn't run here" ), out.toString() );
    }
    // REPT isn't evaluated either (it can use any amount of memory)
    ObjectNode rept = DesignerFields.preview( regional( "APAC", "=REPT(\"x\";100000000)", 10 ), "sales", 100 );
    assertEquals( "APAC", rept.get( "rows" ).get( 0 ).get( 0 ).asText() );
    assertTrue( rept.get( "notes" ).get( 0 ).asText().contains( "couldn't be evaluated" ), rept.toString() );
  }

  @Test
  void dataSourcesTheWebDoesntRunArentPreviewed() {
    MasterReport r = regional( "APAC", null, 3 );
    DesignerFields.queryable = c -> false;
    assertTrue( DesignerFields.preview( r, "sales", 10 ).get( "error" ).asText().contains( "can't be previewed" ) );
  }

  static String names( JsonNode cols ) {
    List<String> n = new ArrayList<>();
    cols.forEach( c -> n.add( c.get( "name" ).asText() ) );
    return "[\"" + String.join( "\",\"", n ) + "\"]";
  }
}
