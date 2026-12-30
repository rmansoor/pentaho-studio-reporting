/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-96: calculated columns, engine output against the Java evaluator. */
class CalcColumnsTest {
  // Territory > Country > Line, Sales, Cost. Rows are in query order (groups, then Sales desc for the rank).
  static final Object[][] DATA = {
    { "APAC", "Australia", "Cars", 900.0, 600.0 }, { "APAC", "Australia", "Ships", 300.0, 240.0 },
    { "APAC", "Australia", "Trains", 300.0, 150.0 }, { "APAC", "Japan", "Cars", 500.0, 450.0 },
    { "APAC", "Japan", "Planes", 100.0, 120.0 }, { "EMEA", "France", "Cars", 1200.0, 800.0 },
    { "EMEA", "France", "Ships", 400.0, 100.0 }, { "EMEA", "Spain", "Trains", 250.0, 200.0 } };
  static final List<String> FIELDS = List.of( "T", "C", "P", "S", "K" );

  static String calc( String id, String kind, String extra, String caption ) {
    return "{\"id\":\"" + id + "\",\"column\":\"calc_" + id + "\",\"caption\":\"" + caption + "\",\"dataType\":\"NUMERIC\","
      + "\"aggregation\":\"NONE\",\"summary\":\"NONE\",\"calc\":{\"kind\":\"" + kind + "\"" + extra + "}}";
  }

  static final String ALL = String.join( ",",
    calc( "pt", "pctTotal", ",\"source\":\"S\"", "% of total" ),
    calc( "pg", "pctGroup", ",\"source\":\"S\",\"level\":0", "% of territory" ),
    calc( "m", "formula", ",\"formula\":\"([S] - [K]) / [S]\"", "Margin" ),
    calc( "run", "running", ",\"source\":\"S\",\"level\":-1", "Running" ),
    calc( "rk", "rank", ",\"source\":\"S\",\"dir\":\"desc\"", "Rank" ),
    calc( "d", "diffPrev", ",\"source\":\"S\"", "Diff" ),
    calc( "m2", "formula", ",\"formula\":\"=INT([calc_m] * 1000) / 10\"", "Margin pts" ) );

  static JsonNode spec( String calcs ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Calc\","
      + "\"groups\":[{\"column\":\"T\",\"caption\":\"Territory\",\"showSummary\":true},{\"column\":\"C\",\"caption\":\"Country\",\"showSummary\":true}],"
      + "\"columns\":[{\"id\":\"p\",\"column\":\"P\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\"}"
      + ( calcs.isEmpty() ? "" : "," + calcs ) + "],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"C\"},{\"column\":\"P\"},{\"column\":\"S\"},{\"column\":\"K\"}],"
      + "\"sorts\":[{\"column\":\"T\",\"dir\":\"ASC\"},{\"column\":\"C\",\"dir\":\"ASC\"}],\"filters\":[]}},"
      // landscape: nine number columns fit side by side with any fonts (the CSV export is laid out, so text in
      // overlapping cells runs together, as it did with Linux's wider fonts)
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true,"
      + "\"page\":{\"size\":\"A4\",\"orientation\":\"landscape\",\"unit\":\"mm\",\"margins\":{\"top\":10,\"right\":10,\"bottom\":10,\"left\":10}}}}" );
  }

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static List<List<Object>> rows() {
    List<List<Object>> out = new ArrayList<>();
    for ( Object[] r : DATA ) {
      out.add( Arrays.asList( r ) );
    }
    return out;
  }

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( FIELDS.toArray(), 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c >= 3 ? Double.class : String.class;
      }
    };
    for ( Object[] r : DATA ) {
      m.addRow( r );
    }
    MasterReport r = new MasterReport();
    CalcColumns.Plan plan = CalcColumns.plan( spec );
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null,
      () -> ReportCompiler.withCalc( plan, rows() ) ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  static List<String[]> csv( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    List<String[]> lines = new ArrayList<>();
    for ( String l : out.toString( StandardCharsets.UTF_8 ).split( "\\r?\\n" ) ) {
      lines.add( l.split( ",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1 ) );
    }
    return lines;
  }

  static double num( String s ) {
    String t = s.replace( "\"", "" ).replace( ",", "" ).trim();
    boolean pct = t.endsWith( "%" );
    double v = Double.parseDouble( pct ? t.substring( 0, t.length() - 1 ) : t );
    return pct ? v / 100 : v;
  }

  @Test
  void engineMatchesJavaEvaluatorWithTwoGroupLevels() throws Exception {
    JsonNode spec = spec( ALL );
    CalcColumns.Plan plan = CalcColumns.plan( spec );
    assertTrue( plan.errors.isEmpty(), plan.errors.toString() );
    List<Object[]> expected = CalcColumns.evaluate( plan, rows() );
    // the detail lines of the engine CSV: [line, sales, pt, pg, m, run, rk, d, m2]
    List<String[]> detail = new ArrayList<>();
    for ( String[] l : csv( report( spec ) ) ) {
      if ( l.length >= 9 && Arrays.asList( "Cars", "Ships", "Trains", "Planes" ).contains( l[ 0 ].replace( "\"", "" ) ) ) {
        detail.add( l );
      }
    }
    assertEquals( DATA.length, detail.size() );
    String[] names = { "calc_pt", "calc_pg", "calc_m", "calc_run", "calc_rk", "calc_d", "calc_m2" };
    double[] tol = { 0.0005, 0.0005, 0.005, 0.005, 0, 0.005, 0.05 };
    for ( int r = 0; r < DATA.length; r++ ) {
      for ( int k = 0; k < names.length; k++ ) {
        Object want = expected.get( r )[ plan.ordered.indexOf( plan.get( names[ k ] ) ) ];
        String got = detail.get( r )[ 2 + k ].replace( "\"", "" ).trim();
        if ( want == null ) {
          assertEquals( "", got, names[ k ] + " row " + r );
        } else {
          assertEquals( ( (Number) want ).doubleValue(), num( got ), tol[ k ] + 1e-9, names[ k ] + " row " + r + ": " + got );
        }
      }
    }
    // hand-checked values: % of total and margin
    double total = Arrays.stream( DATA ).mapToDouble( d -> (Double) d[ 3 ] ).sum();
    assertEquals( 900 / total, (Double) expected.get( 0 )[ plan.ordered.indexOf( plan.get( "calc_pt" ) ) ], 1e-12 );
    assertEquals( 900 / 2100.0, (Double) expected.get( 0 )[ plan.ordered.indexOf( plan.get( "calc_pg" ) ) ], 1e-12 );
    assertEquals( ( 100 - 120 ) / 100.0, (Double) expected.get( 4 )[ plan.ordered.indexOf( plan.get( "calc_m" ) ) ], 1e-12 );
    // rank per country with ties (300, 300 -> 2, 2), restarting per country; diff resets per country
    int rk = plan.ordered.indexOf( plan.get( "calc_rk" ) );
    int d = plan.ordered.indexOf( plan.get( "calc_d" ) );
    assertEquals( List.of( 1.0, 2.0, 2.0, 1.0, 2.0, 1.0, 2.0, 1.0 ), expected.stream().map( e -> e[ rk ] ).toList() );
    assertEquals( Arrays.asList( null, -600.0, 0.0, null, -400.0, null, -800.0, null ), expected.stream().map( e -> e[ d ] ).toList() );
    // the margin formula column sorts after its dependency
    assertTrue( plan.ordered.indexOf( plan.get( "calc_m2" ) ) > plan.ordered.indexOf( plan.get( "calc_m" ) ) );
  }

  @Test
  void summariesOverCalculatedColumns() throws Exception {
    String sumPct = calc( "pt", "pctTotal", ",\"source\":\"S\"", "% of total" ).replace( "\"summary\":\"NONE\"", "\"summary\":\"SUM\"" );
    List<String[]> lines = csv( report( spec( sumPct ) ) );
    String[] grand = lines.stream().filter( l -> l[ 0 ].contains( "Grand total" ) ).findFirst().orElseThrow();
    assertEquals( 1.0, num( grand[ 2 ] ), 0.0005 );
    String[] australia = lines.stream().filter( l -> l[ 0 ].contains( "Australia total" ) ).findFirst().orElseThrow();
    assertEquals( 1500 / 3950.0, num( australia[ 2 ] ), 0.0005 );
  }

  @Test
  void invalidFormulaIsReportedWithItsPositionAndLeftOut() throws Exception {
    Map<String, Object> e = CalcColumns.check( "([S] - [K]) / ", n -> FIELDS.contains( n ), new HashSet<>() );
    assertNotNull( e );
    assertTrue( e.get( "message" ).toString().startsWith( "Syntax error" ), e.toString() );
    e = CalcColumns.check( "[S] - [Cost]", n -> FIELDS.contains( n ), new HashSet<>() );
    assertEquals( "Unknown field [Cost]", e.get( "message" ) );
    assertEquals( 7, e.get( "column" ) );
    e = CalcColumns.check( "SUMX([S])", n -> FIELDS.contains( n ), new HashSet<>() );
    assertEquals( "Unknown function SUMX()", e.get( "message" ) );
    assertEquals( 1, e.get( "column" ) );
    e = CalcColumns.check( "IF([S] > 1; \"big\" \"small\")", n -> true, new HashSet<>() );
    assertEquals( 19, e.get( "column" ), e.toString() ); // the start of "small"
    assertNull( CalcColumns.check( "IF([S] > 1; \"big\"; \"small\")", n -> FIELDS.contains( n ), new HashSet<>() ) );

    String bad = calc( "x", "formula", ",\"formula\":\"[S] * \"", "Broken" ) + ","
      + calc( "y", "formula", ",\"formula\":\"[calc_x] + 1\"", "Uses broken" ) + ","
      + calc( "m", "formula", ",\"formula\":\"([S] - [K]) / [S]\"", "Margin" ) + ","
      + calc( "c1", "formula", ",\"formula\":\"[calc_c2]\"", "Loop 1" ) + "," + calc( "c2", "formula", ",\"formula\":\"[calc_c1]\"", "Loop 2" );
    CalcColumns.Plan plan = CalcColumns.plan( spec( bad ) );
    assertEquals( List.of( "x", "y", "c1", "c2" ).stream().sorted().toList(), plan.errors.keySet().stream().sorted().toList() );
    assertTrue( plan.errors.get( "y" ).get( "message" ).toString().contains( "Broken" ) );
    assertTrue( plan.errors.get( "c1" ).get( "message" ).toString().startsWith( "Circular" )
      || plan.errors.get( "c2" ).get( "message" ).toString().startsWith( "Circular" ) );
    // the report runs: only Line, Sales and Margin are columns
    List<String[]> lines = csv( report( spec( bad ) ) );
    String[] cars = lines.stream().filter( l -> l[ 0 ].equals( "Cars" ) ).findFirst().orElseThrow();
    assertEquals( 3, cars.length, String.join( "|", cars ) );
    assertEquals( 1 / 3.0, num( cars[ 2 ] ), 0.005 );
  }

  @Test
  void presetsAreChecked() {
    CalcColumns.Plan plan = CalcColumns.plan( spec( calc( "a", "pctGroup", ",\"source\":\"S\",\"level\":5", "x" ) + ","
      + calc( "b", "running", ",\"source\":\"NOPE\"", "y" ) + "," + calc( "r1", "rank", ",\"source\":\"S\"", "r1" ) + ","
      + calc( "r2", "rank", ",\"source\":\"K\"", "r2" ) ) );
    assertEquals( "The report has no such group level", plan.errors.get( "a" ).get( "message" ) );
    assertEquals( "Choose the column to calculate from", plan.errors.get( "b" ).get( "message" ) );
    assertTrue( plan.errors.get( "r2" ).get( "message" ).toString().contains( "one rank column" ) );
    assertFalse( plan.errors.containsKey( "r1" ) );
  }

  @Test
  void rankSortsTheQueryWithinGroups() {
    JsonNode s = spec( calc( "rk", "rank", ",\"source\":\"S\",\"dir\":\"desc\"", "Rank" ) );
    JsonNode q = CalcColumns.withRankSort( s.path( "exec" ).path( "query" ), s, CalcColumns.plan( s ) );
    assertEquals( "T,C,S", String.join( ",", q.path( "sorts" ).findValuesAsText( "column" ) ) );
    assertEquals( "DESC", q.path( "sorts" ).get( 2 ).path( "dir" ).asText() );
    assertTrue( q == CalcColumns.withRankSort( q, s, CalcColumns.plan( s ) ), "already sorted: unchanged" );
  }

  @Test
  void conditionalFormattingOnACalculatedColumn() throws Exception {
    String rules = ",\"rules\":[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[0],\"style\":{\"color\":\"#c62828\"}},"
      + "{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":1,\"percent\":false},\"style\":{\"bold\":true}},"
      + "{\"kind\":\"scale\",\"scale\":{\"low\":\"#ffffff\",\"high\":\"#000000\"}}]";
    String m = calc( "m", "formula", ",\"formula\":\"([S] - [K]) / [S]\"", "Margin" ).replace( "}}", "}" + rules + "}" );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    InlineHtml.stream( report( spec( m ) ), out );
    String html = out.toString( StandardCharsets.UTF_8 );
    // Japan/Planes margin -0.20 is red; per country (innermost group with summaries) the best margin is bold
    assertTrue( ConditionalFormatsTest.cellStyle( html, "-0.20" ).contains( "#c62828" ), ConditionalFormatsTest.cellStyle( html, "-0.20" ) );
    assertTrue( ConditionalFormatsTest.cellStyle( html, "0.75" ).contains( "bold" ), "France/Ships 0.75 is France's best" );
    assertTrue( ConditionalFormatsTest.cellStyle( html, "0.75" ).matches( ".*background-color: (black|#000000).*" ) );
    assertFalse( ConditionalFormatsTest.cellStyle( html, "0.33" ).contains( "bold" ), "France/Cars 0.33 is not" );
  }
}
