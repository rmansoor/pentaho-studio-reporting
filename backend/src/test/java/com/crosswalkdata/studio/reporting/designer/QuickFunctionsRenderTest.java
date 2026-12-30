/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-5.3 (CWBA-256): what the quick functions add, run as a report: the text a reader sees. The designer makes these
 * operations (quickFunctions.ts); this builds the same document and renders it.
 */
class QuickFunctionsRenderTest {
  static final String F = "org.pentaho.reporting.engine.classic.core.function.";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
  }

  /** A number field showing {@code field} with a format, as the quick function adds it. */
  static void numberField( ArrayNode into, String id, String field, String format, int x ) {
    ObjectNode n = PaletteInsertTest.insert( into, "number-field", x );
    n.put( "id", id );
    PaletteInsertTest.core( n ).put( "field", field ).put( "format-string", format );
  }

  @Test
  void percentOfTotalShowsAQuarterAs25PercentAndTheSumAsTheTotal() throws Exception {
    byte[] blank = BlankReport.create( "Quick" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode fns = doc.with( "report" ).withArray( "expressions" );
    // as quickOps makes them: percent (scaleToHundred off) and a report-wide sum
    fns.add( FunctionEditorTest.fn( "AMOUNT_Percentoftotal", F + "ItemPercentageFunction", "field", "AMOUNT", "scaleToHundred", "false" ) );
    fns.add( FunctionEditorTest.fn( "AMOUNT_Sum", F + "ItemSumFunction", "field", "AMOUNT" ) );
    ArrayNode details = (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" );
    numberField( details, "new:amount", "AMOUNT", "#,##0", 0 );
    numberField( details, "new:pct", "AMOUNT_Percentoftotal", "0.0%", 12 );
    ObjectNode footer = DocumentSaveTest.find( doc.get( "report" ), n -> "report-footer".equals( n.path( "type" ).asText() ) );
    numberField( (ArrayNode) footer.withArray( "children" ), "new:sum", "AMOUNT_Sum", "#,##0", 0 );
    MasterReport r = DocumentIO.parse( DocumentSave.save( blank, doc ) );

    DefaultTableModel rows = new DefaultTableModel( new Object[] { "AMOUNT" }, 0 );
    for ( int a : new int[] { 10, 20, 30, 40 } ) {
      rows.addRow( new Object[] { a } );
    }
    TableDataFactory data = new TableDataFactory();
    data.addTable( "quick", rows );
    r.setDataFactory( data );
    r.setQuery( "quick" );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    String csv = out.toString( StandardCharsets.UTF_8 );
    for ( String shown : new String[] { "10.0%", "20.0%", "30.0%", "40.0%", "100" } ) {
      assertTrue( csv.contains( shown ), shown + " in\n" + csv );
    }
    assertFalse( csv.contains( "1000.0%" ) || csv.contains( "4000.0%" ), "not scaled twice:\n" + csv );
  }
}
