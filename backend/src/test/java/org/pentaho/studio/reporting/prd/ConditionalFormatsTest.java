package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-95: conditional formatting compiled to engine style formulas. */
class ConditionalFormatsTest {
  // Profit per line in two territories; APAC has negatives. 10 rows per territory -> top 10% = 1 row per territory.
  static final Object[][] DATA = {
    { "APAC", "A1", -50.0 }, { "APAC", "A2", 120.0 }, { "APAC", "A3", 30.0 }, { "APAC", "A4", 900.0 }, { "APAC", "A5", -5.0 },
    { "APAC", "A6", 60.0 }, { "APAC", "A7", 10.0 }, { "APAC", "A8", 75.0 }, { "APAC", "A9", 40.0 }, { "APAC", "A10", 20.0 },
    { "EMEA", "E1", 300.0 }, { "EMEA", "E2", 310.0 }, { "EMEA", "E3", 50.0 }, { "EMEA", "E4", 70.0 }, { "EMEA", "E5", 80.0 },
    { "EMEA", "E6", 90.0 }, { "EMEA", "E7", 100.0 }, { "EMEA", "E8", 110.0 }, { "EMEA", "E9", 120.0 }, { "EMEA", "E10", 130.0 } };

  static JsonNode spec( String rules, boolean groupSummary ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Profit\","
      + "\"groups\":[{\"column\":\"T\",\"caption\":\"Territory\",\"showSummary\":" + groupSummary + "}],"
      + "\"columns\":[{\"column\":\"P\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
      + "{\"column\":\"S\",\"caption\":\"Profit\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"SUM\","
      + "\"format\":{\"category\":\"number\",\"decimals\":1},\"rules\":" + rules + "}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\",\"aggregation\":\"NONE\"},{\"column\":\"P\",\"aggregation\":\"NONE\"},"
      + "{\"column\":\"S\",\"aggregation\":\"NONE\"}],\"filters\":[]}},\"options\":{\"template\":\"clean\"}}" );
  }

  static final String NEG_RED_TOP10_BOLD = "[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[0],\"style\":{\"color\":\"#c62828\"}},"
    + "{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":10,\"percent\":true},\"style\":{\"bold\":true}}]";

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
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "P", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    for ( Object[] r : DATA ) {
      m.addRow( r );
    }
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null, ConditionalFormatsTest::rows ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  /** Inline style of the HTML cell showing {@code text}: the engine writes each cell's style as a class or inline. */
  static String cellStyle( String html, String text ) {
    Matcher m = Pattern.compile( "<td([^>]*)>\\s*(?:<[^>]+>\\s*)*" + Pattern.quote( text ) + "\\s*<" ).matcher( html );
    assertTrue( m.find(), "cell " + text + " not found" );
    String attrs = m.group( 1 );
    Matcher cls = Pattern.compile( "class=\"([^\"]+)\"" ).matcher( attrs );
    StringBuilder style = new StringBuilder( attrs );
    if ( cls.find() ) {
      for ( String c : cls.group( 1 ).split( "\\s+" ) ) {
        Matcher def = Pattern.compile( "\\." + Pattern.quote( c ) + "\\s*\\{([^}]*)\\}" ).matcher( html );
        if ( def.find() ) {
          style.append( ';' ).append( def.group( 1 ) );
        }
      }
    }
    return style.toString().replaceAll( "\\s+", " " );
  }

  static String html( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    InlineHtml.stream( r, out );
    return out.toString( StandardCharsets.UTF_8 );
  }

  @Test
  void negativesRedAndTopTenPercentBoldPerGroup() throws Exception {
    String html = html( report( spec( NEG_RED_TOP10_BOLD, true ) ) );
    assertTrue( cellStyle( html, "-50.0" ).contains( "#c62828" ), cellStyle( html, "-50.0" ) );
    assertTrue( cellStyle( html, "-5.0" ).contains( "#c62828" ) );
    assertFalse( cellStyle( html, "30.0" ).contains( "#c62828" ), "positive values keep their colour" );
    // per group: APAC's top row (900) and EMEA's top row (310) are bold; EMEA's 300 is not top 10% of EMEA
    assertTrue( cellStyle( html, "900.0" ).contains( "bold" ), cellStyle( html, "900.0" ) );
    assertTrue( cellStyle( html, "310.0" ).contains( "bold" ) );
    assertFalse( cellStyle( html, "300.0" ).contains( "bold" ), cellStyle( html, "300.0" ) );
    assertFalse( cellStyle( html, "120.0" ).contains( "bold" ) );
  }

  @Test
  void withoutGroupSummariesRanksAreReportWide() throws Exception {
    String html = html( report( spec( NEG_RED_TOP10_BOLD, false ) ) );
    // 20 rows -> top 10% = 2 rows: 900 and 310
    assertTrue( cellStyle( html, "900.0" ).contains( "bold" ) );
    assertTrue( cellStyle( html, "310.0" ).contains( "bold" ) );
    assertFalse( cellStyle( html, "300.0" ).contains( "bold" ) );
  }

  @Test
  void betweenAndBottomN() throws Exception {
    String rules = "[{\"kind\":\"value\",\"op\":\"BETWEEN\",\"values\":[100,130],\"style\":{\"background\":\"#fff3c4\"}},"
      + "{\"kind\":\"rank\",\"rank\":{\"dir\":\"bottom\",\"n\":1,\"percent\":false},\"style\":{\"italic\":true}}]";
    String html = html( report( spec( rules, true ) ) );
    assertTrue( cellStyle( html, "110.0" ).contains( "#fff3c4" ) );
    assertFalse( cellStyle( html, "90.0" ).contains( "#fff3c4" ) );
    assertTrue( cellStyle( html, "-50.0" ).contains( "italic" ), "APAC's lowest" );
    assertTrue( cellStyle( html, "50.0" ).contains( "italic" ), "EMEA's lowest" );
  }

  @Test
  void colourScaleAndIcons() throws Exception {
    String rules = "[{\"kind\":\"scale\",\"scale\":{\"low\":\"#ffffff\",\"high\":\"#000000\"}},{\"kind\":\"icons\",\"icons\":\"arrows\"}]";
    String html = html( report( spec( rules, true ) ) );
    assertTrue( cellStyle( html, "▲ 900.0" ).matches( ".*background-color: (black|#000000).*" ), cellStyle( html, "▲ 900.0" ) );
    assertTrue( cellStyle( html, "▼ -50.0" ).matches( ".*background-color: (white|#ffffff).*" ), cellStyle( html, "▼ -50.0" ) );
    assertTrue( cellStyle( html, "▲ 900.0" ).contains( "color: #2e7d32" ) && cellStyle( html, "▼ -50.0" ).contains( "color: #c62828" ), "icon colours" );
    assertTrue( html.contains( "▼ 50.0" ) && html.contains( "▲ 310.0" ), "icons per group: EMEA min/max" );
    assertEquals( "▼ #,##0;▼ -#,##0", ConditionalFormats.withIcon( "▼ ", "#,##0" ) );
    assertEquals( "#808080", ConditionalFormats.mix( "#ffffff", "#000000", 0.5 ).replace( "7f", "80" ) );
  }

  @Test
  void excelCellsCarryTheStyles() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ExcelReportUtil.createXLSX( report( spec( NEG_RED_TOP10_BOLD, true ) ), out );
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( "cf", ".xlsx" );
    try {
      java.nio.file.Files.write( tmp, out.toByteArray() );
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( tmp.toFile() ) ) {
        String styles = new String( z.getInputStream( z.getEntry( "xl/styles.xml" ) ).readAllBytes(), StandardCharsets.UTF_8 );
        java.util.regex.Matcher fonts = java.util.regex.Pattern.compile( "<fonts.*?</fonts>", java.util.regex.Pattern.DOTALL ).matcher( styles );
        String f = fonts.find() ? fonts.group() : styles;
        // the engine's Excel writer maps colours to Excel's 56-colour palette: #c62828 -> indexed 10 (red)
        assertTrue( f.contains( "<color indexed=\"10\"/>" ), "red font in the workbook styles: " + f );
        assertTrue( styles.contains( "<b/>" ) || styles.contains( "<b val=\"true\"/>" ), "bold font in the workbook styles" );
      }
    } finally {
      java.nio.file.Files.deleteIfExists( tmp );
    }
  }

  @Test
  void rulesAreValidated() {
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"kind\":\"sparkle\"}]", true ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[\"x\"],\"style\":{\"color\":\"#c62828\"}}]", true ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[0],\"style\":{\"color\":\"red\"}}]", true ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "[{\"kind\":\"rank\",\"rank\":{\"n\":150,\"percent\":true},\"style\":{\"bold\":true}}]", true ) ) );
    assertEquals( 900.0, ConditionalFormats.threshold( List.of( 1.0, 900.0, 5.0 ), true, 10, true ) );
    assertEquals( 5.0, ConditionalFormats.threshold( List.of( 1.0, 900.0, 5.0 ), true, 2, false ) );
  }
}
