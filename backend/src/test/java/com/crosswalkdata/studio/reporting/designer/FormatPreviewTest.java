/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.DateFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.MessageFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.NumberFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/** RD-2.4 (CWBA-242): the format editor's preview shows the text the engine writes when the report runs. */
class FormatPreviewTest {
  static final JsonNodeFactory F = JsonNodeFactory.instance;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** The text the engine writes for one element over one row of data (CSV export, the cell as it is). */
  static String engine( Element el, String[] cols, Class<?>[] types, Object[] row ) throws Exception {
    MasterReport r = new MasterReport();
    DefaultTableModel t = new DefaultTableModel( cols, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return types[ c ];
      }
    };
    t.addRow( row );
    r.setDataFactory( new TableDataFactory( "q", t ) );
    r.setQuery( "q" );
    r.getItemBand().addElement( el );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    CSVReportUtil.createCSV( r, out, "UTF-8" );
    String csv = out.toString( StandardCharsets.UTF_8 ).trim();
    String cell = csv.contains( "\n" ) ? csv.substring( csv.lastIndexOf( '\n' ) + 1 ) : csv;
    return cell.startsWith( "\"" ) ? cell.substring( 1, cell.length() - 1 ).replace( "\"\"", "\"" ) : cell;
  }

  static String preview( String kind, String pattern, String sample ) {
    ObjectNode req = F.objectNode().put( "kind", kind ).put( "pattern", pattern ).put( "sample", sample );
    ObjectNode out = DesignerFormats.preview( req, Locale.getDefault(), TimeZone.getDefault() );
    assertTrue( out.get( "ok" ).asBoolean(), out.toString() );
    return out.get( "text" ).asText();
  }

  /** The number and date patterns of the Operational samples. */
  static Set<String> operationalPatterns() throws Exception {
    Set<String> out = new TreeSet<>();
    Pattern p = Pattern.compile( "format-string=\"([^\"]*)\"" );
    File[] files = new File( DocumentReaderTest.CORPUS, "Operational Reports" ).listFiles( ( d, n ) -> n.endsWith( ".prpt" ) );
    for ( File f : files ) {
      try ( ZipInputStream z = new ZipInputStream( Files.newInputStream( f.toPath() ) ) ) {
        for ( java.util.zip.ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
          if ( e.getName().endsWith( ".xml" ) ) {
            Matcher m = p.matcher( new String( z.readAllBytes(), StandardCharsets.UTF_8 ) );
            while ( m.find() ) {
              out.add( m.group( 1 ).replace( "&amp;", "&" ).replace( "&quot;", "\"" ).replace( "&apos;", "'" ) );
            }
          }
        }
      }
    }
    return out;
  }

  /** Acceptance: every pattern in the Operational samples previews as the engine writes it. */
  @Test
  void theOperationalPatternsPreviewAsTheReportShowsThem() throws Exception {
    Set<String> patterns = operationalPatterns();
    assertTrue( patterns.size() >= 9, patterns.toString() );
    int checked = 0;
    for ( String pattern : patterns ) {
      boolean date = pattern.contains( "yy" ) || pattern.contains( "MM" ) || pattern.contains( "dd" );
      if ( date ) {
        java.util.Date d = new java.text.SimpleDateFormat( "yyyy-MM-dd" ).parse( "2026-03-07" );
        DateFieldElementFactory f = new DateFieldElementFactory();
        f.setFieldname( "D" );
        f.setFormatString( pattern );
        f.setMinimumWidth( 200f );
        f.setMinimumHeight( 12f );
        assertEquals( engine( f.createElement(), new String[] { "D" }, new Class<?>[] { java.util.Date.class }, new Object[] { d } ),
          preview( "date", pattern, "2026-03-07" ), pattern );
        checked++;
      } else {
        for ( String sample : new String[] { "1234567.891", "-1234.5", "0", "0.4567" } ) {
          NumberFieldElementFactory f = new NumberFieldElementFactory();
          f.setFieldname( "N" );
          f.setFormatString( pattern );
          f.setMinimumWidth( 200f );
          f.setMinimumHeight( 12f );
          assertEquals( engine( f.createElement(), new String[] { "N" }, new Class<?>[] { BigDecimal.class }, new Object[] { new BigDecimal( sample ) } ),
            preview( "number", pattern, sample ), pattern + " on " + sample );
          checked++;
        }
      }
    }
    System.out.println( "format preview: " + patterns.size() + " Operational patterns, " + checked + " comparisons with the engine" );
  }

  @Test
  void messagesPreviewAsTheReportShowsThem() throws Exception {
    String pattern = "Order $(ID) of $(DAY, date, MMMM dd, yyyy): $(TOTAL, number, $ #,###.00;($ #,###.00))";
    MessageFieldElementFactory f = new MessageFieldElementFactory();
    f.setFormatString( pattern );
    f.setMinimumWidth( 400f );
    f.setMinimumHeight( 12f );
    java.util.Date day = new java.text.SimpleDateFormat( "yyyy-MM-dd" ).parse( "2026-03-07" );
    String engine = engine( f.createElement(), new String[] { "ID", "DAY", "TOTAL" }, new Class<?>[] { String.class, java.util.Date.class, BigDecimal.class },
      new Object[] { "S10100", day, new BigDecimal( "-1234.5" ) } );
    ObjectNode req = F.objectNode().put( "kind", "message" ).put( "pattern", pattern );
    req.putObject( "values" ).put( "ID", "S10100" ).put( "DAY", "2026-03-07" ).put( "TOTAL", "-1234.5" );
    ObjectNode out = DesignerFormats.preview( req, Locale.getDefault(), TimeZone.getDefault() );
    assertEquals( engine, out.get( "text" ).asText() );
  }

  @Test
  void nullTextBadPatternsAndLimits() {
    ObjectNode empty = DesignerFormats.preview( F.objectNode().put( "kind", "number" ).put( "pattern", "#,###" ).put( "sample", "" ).put( "nullText", "n/a" ),
      Locale.US, TimeZone.getDefault() );
    assertEquals( "n/a", empty.get( "text" ).asText() );
    assertTrue( empty.get( "null" ).asBoolean() );
    ObjectNode bad = DesignerFormats.preview( F.objectNode().put( "kind", "date" ).put( "pattern", "yyyy-QQ" ).put( "sample", "2026-03-07" ).put( "nullText", "-" ),
      Locale.US, TimeZone.getDefault() );
    assertEquals( "-", bad.get( "text" ).asText(), "a pattern the engine can't use shows the null text, as the report would" );
    assertTrue( bad.has( "patternError" ) );
    assertFalse( DesignerFormats.preview( F.objectNode().put( "kind", "number" ).put( "pattern", "#".repeat( 501 ) ).put( "sample", "1" ), Locale.US, TimeZone.getDefault() ).get( "ok" ).asBoolean() );
    assertFalse( DesignerFormats.preview( F.objectNode().put( "kind", "shell" ).put( "pattern", "x" ), Locale.US, TimeZone.getDefault() ).get( "ok" ).asBoolean() );
  }
}
