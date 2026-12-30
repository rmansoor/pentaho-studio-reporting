/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;

import javax.swing.table.TableModel;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.5 (CWBA-249): the static table editor. Pie's table edits and saves; tables are bounded; every value goes
 * through its column type's converter; new table sources.
 */
class TableEditorTest {
  static byte[] pie;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    pie = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Charts/Pie.prpt" ).toPath() );
  }

  static ObjectNode table( ObjectNode doc ) {
    return (ObjectNode) doc.at( "/report/dataSources/0/table/tables/Query 1" );
  }

  static TableModel saved( ObjectNode doc ) throws Exception {
    byte[] out = DocumentSave.save( pie, doc );
    return ( (TableDataFactory) ReportData.sources( DocumentIO.parse( out ).getDataFactory() ).get( 0 ) ).getTable( "Query 1" );
  }

  static String refusal( ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( pie, doc ) ).getMessage();
  }

  @Test
  void piesTableOpens() throws Exception {
    JsonNode t = table( DocumentSaveTest.doc( pie ) );
    assertEquals( "[{\"name\":\"Product\",\"type\":\"java.lang.String\"},{\"name\":\"Sales\",\"type\":\"java.lang.Number\"}]", t.get( "columns" ).toString() );
    assertEquals( 5, t.get( "rows" ).size() );
    assertEquals( "[\"Stuffed Toys\",\"284713\"]", t.get( "rows" ).get( 0 ).toString() );
  }

  @Test
  void piesTableEditsAndSaves() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( pie );
    ObjectNode t = table( doc );
    ( (ArrayNode) t.get( "rows" ) ).set( 0, t.get( "rows" ).get( 0 ).deepCopy() );
    ( (ArrayNode) t.get( "rows" ).get( 0 ) ).set( 1, com.fasterxml.jackson.databind.node.TextNode.valueOf( "300000.50" ) );
    ( (ArrayNode) t.get( "rows" ) ).addArray().add( "Board Games" ).add( "99000" );
    ( (ArrayNode) t.get( "columns" ) ).addObject().put( "name", "Launched" ).put( "type", "java.util.Date" );
    for ( JsonNode row : t.get( "rows" ) ) {
      ( (ArrayNode) row ).add( "2026-01-15" );
    }
    TableModel m = saved( doc );
    assertEquals( 6, m.getRowCount() );
    assertEquals( 3, m.getColumnCount() );
    assertEquals( new BigDecimal( "300000.50" ), m.getValueAt( 0, 1 ) );
    assertEquals( "Board Games", m.getValueAt( 5, 0 ) );
    assertTrue( m.getValueAt( 5, 2 ) instanceof java.util.Date );
    assertEquals( java.util.Date.class, m.getColumnClass( 2 ) );
    // and reads back as the document wrote it
    ObjectNode again = DocumentSaveTest.doc( DocumentSave.save( pie, doc ) );
    assertEquals( "2026-01-15T00:00:00.000", table( again ).at( "/rows/5/2" ).asText() );
    // an unchanged table isn't rebuilt
    assertNull( DocumentSave.save( pie, DocumentSaveTest.doc( pie ) ) );
  }

  @Test
  void valuesGoThroughTheirTypesConverter() throws Exception {
    Object[][] cases = { { "java.lang.Integer", "12", 12 }, { "java.lang.Long", "9000000000", 9000000000L }, { "java.lang.Double", "1.5", 1.5 },
      { "java.lang.Boolean", "TRUE", true }, { "java.math.BigDecimal", "0.10", new BigDecimal( "0.10" ) } };
    for ( Object[] c : cases ) {
      assertEquals( c[ 2 ], TableSources.convert( "x", (String) c[ 1 ], TableSources.TYPES.get( c[ 0 ] ) ), c[ 0 ] + " " + c[ 1 ] );
    }
    assertNull( TableSources.convert( "x", " ", Integer.class ), "empty is no value" );
    String[][] bad = { { "java.lang.Integer", "12.5" }, { "java.lang.Integer", "twelve" }, { "java.lang.Boolean", "yes" }, { "java.util.Date", "15/01/2026" },
      { "java.util.Date", "2026-02-30" }, { "java.lang.Double", "1e" } };
    for ( String[] b : bad ) {
      ObjectNode doc = DocumentSaveTest.doc( pie );
      ObjectNode t = table( doc );
      ( (ArrayNode) t.get( "columns" ) ).addObject().put( "name", "X" ).put( "type", b[ 0 ] );
      for ( JsonNode row : t.get( "rows" ) ) {
        ( (ArrayNode) row ).add( b[ 1 ] );
      }
      String why = refusal( doc );
      assertTrue( why.contains( "row 1, X" ) && why.contains( "isn't a" ), b[ 0 ] + " " + b[ 1 ] + ": " + why );
    }
  }

  @Test
  void tablesAreBounded() throws Exception {
    // too many rows, columns, values; a long value; bad names and types; a row wider than the table
    ObjectNode doc = DocumentSaveTest.doc( pie );
    ArrayNode rows = table( doc ).putArray( "rows" );
    for ( int i = 0; i <= TableSources.MAX_ROWS; i++ ) {
      rows.addArray().add( "x" ).add( "1" );
    }
    assertTrue( refusal( doc ).contains( "at most" ) );
    doc = DocumentSaveTest.doc( pie );
    ArrayNode cols = table( doc ).putArray( "columns" );
    for ( int i = 0; i <= TableSources.MAX_COLUMNS; i++ ) {
      cols.addObject().put( "name", "c" + i ).put( "type", "java.lang.String" );
    }
    table( doc ).putArray( "rows" );
    assertTrue( refusal( doc ).contains( "at most" ) );
    doc = DocumentSaveTest.doc( pie );
    cols = table( doc ).putArray( "columns" );
    for ( int i = 0; i < 50; i++ ) {
      cols.addObject().put( "name", "c" + i ).put( "type", "java.lang.String" );
    }
    rows = table( doc ).putArray( "rows" );
    for ( int i = 0; i < 4001; i++ ) {
      rows.addArray();
    }
    assertTrue( refusal( doc ).contains( "values" ), "50 x 4001 > 200,000 values" );
    String[][] bad = { { "/rows/0/0", "x".repeat( TableSources.MAX_CELL + 1 ) } };
    for ( String[] b : bad ) {
      ObjectNode d = DocumentSaveTest.doc( pie );
      ( (ArrayNode) table( d ).at( "/rows/0" ) ).set( 0, com.fasterxml.jackson.databind.node.TextNode.valueOf( b[ 1 ] ) );
      assertTrue( refusal( d ).contains( "at most" ) );
    }
    for ( String[] col : new String[][] { { "", "java.lang.String" }, { "Product", "java.lang.String" }, { "a\nb", "java.lang.String" }, { "X", "java.lang.Runtime" } } ) {
      ObjectNode d = DocumentSaveTest.doc( pie );
      ( (ArrayNode) table( d ).get( "columns" ) ).addObject().put( "name", col[ 0 ] ).put( "type", col[ 1 ] );
      assertNotNull( refusal( d ), col[ 0 ] + "/" + col[ 1 ] );
    }
    ObjectNode d = DocumentSaveTest.doc( pie );
    ( (ArrayNode) table( d ).at( "/rows/0" ) ).add( "extra" );
    assertTrue( refusal( d ).contains( "more values" ) );
  }

  @Test
  void newTableSources() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( pie );
    ObjectNode n = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject();
    n.put( "id", "new:1" ).put( "class", TableDataFactory.class.getName() ).putArray( "queries" ).add( "Regions" );
    ObjectNode t = n.putObject( "table" ).putObject( "tables" ).putObject( "Regions" );
    t.putArray( "columns" ).addObject().put( "name", "Region" ).put( "type", "java.lang.String" );
    t.putArray( "rows" ).addArray().add( "EMEA" );
    byte[] out = DocumentSave.save( pie, doc );
    TableDataFactory added = (TableDataFactory) ReportData.sources( DocumentIO.parse( out ).getDataFactory() ).get( 1 );
    assertEquals( "EMEA", added.getTable( "Regions" ).getValueAt( 0, 0 ) );
    t.withArray( "rows" ).addArray().add( "a" ).add( "b" );
    assertTrue( refusal( doc ).contains( "more values" ) );
  }

  /**
   * CWBA-440: a day is that day where the server is, as the report viewer reads it (its yyyy-MM-dd has the server's
   * time zone) and as reports print it: west and east of UTC, and where a clock change skips midnight.
   */
  @Test
  void aDayIsADayInTheServersTimeZone() throws Exception {
    java.util.TimeZone before = java.util.TimeZone.getDefault();
    try {
      for ( String zone : new String[] { "America/Los_Angeles", "America/New_York", "UTC", "Asia/Kolkata", "Pacific/Auckland", "Pacific/Kiritimati" } ) {
        java.util.TimeZone.setDefault( java.util.TimeZone.getTimeZone( zone ) );
        for ( String day : new String[] { "2026-10-01", "2026-03-08", "2026-12-31", "1999-01-01" } ) {
          java.util.Date viewer = new java.text.SimpleDateFormat( "yyyy-MM-dd" ).parse( day );
          assertEquals( viewer, TableSources.convert( "", day, java.util.Date.class ), zone + " " + day );
          assertEquals( new java.sql.Date( viewer.getTime() ), TableSources.convert( "", day, java.sql.Date.class ), zone );
          assertEquals( new java.sql.Timestamp( viewer.getTime() ), TableSources.convert( "", day, java.sql.Timestamp.class ), zone );
          // the document shows the same day, and reads its own text back to the same time
          assertEquals( day + "T00:00:00.000", TableSources.text( viewer ), zone );
          assertEquals( viewer, TableSources.convert( "", TableSources.text( viewer ), java.util.Date.class ), zone );
          // a report prints it
          assertEquals( day, java.text.MessageFormat.format( "{0,date,yyyy-MM-dd}", TableSources.convert( "", day, java.util.Date.class ) ), zone );
        }
        // a text with its own time zone keeps it
        assertEquals( java.time.Instant.parse( "2026-10-01T04:00:00Z" ), ( (java.util.Date) TableSources.convert( "", "2026-10-01T00:00:00.000-0400", java.util.Date.class ) ).toInstant(), zone );
        assertThrows( DocumentApplier.Refused.class, () -> TableSources.convert( "t", "2026-02-30", java.util.Date.class ) );
        assertThrows( DocumentApplier.Refused.class, () -> TableSources.convert( "t", "2026-10-01x", java.util.Date.class ) );
      }
      // in 2018 the clocks in Sao Paulo went from 23:59 to 01:00 on this day
      java.util.TimeZone.setDefault( java.util.TimeZone.getTimeZone( "America/Sao_Paulo" ) );
      assertEquals( "2018-11-04T01:00:00.000", TableSources.text( TableSources.convert( "", "2018-11-04", java.util.Date.class ) ) );
    } finally {
      java.util.TimeZone.setDefault( before );
    }
  }
}
