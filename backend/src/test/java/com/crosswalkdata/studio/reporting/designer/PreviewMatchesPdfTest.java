/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-7.1's acceptance: the preview matches Report Designer's PDF (the same engine's PDF output) on 5 samples, page by
 * page. It needs the SteelWheels database, so it runs only with {@code -Dstudio.sampledata=<folder of a copy of
 * sampledata.script>}.
 */
@EnabledIfSystemProperty( named = "studio.sampledata", matches = ".+" )
class PreviewMatchesPdfTest {
  static final String DB = "jdbc:hsqldb:mem:rd71sampledata";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
    ConnectionRules.admin = () -> true;
    ConnectionRules.policy = JdbcPolicy::defaults;
    // read into memory: the policy refuses database files
    Class.forName( "org.hsqldb.jdbc.JDBCDriver" );
    try ( Connection c = DriverManager.getConnection( DB, "SA", "" ); Statement s = c.createStatement() ) {
      for ( String line : Files.readAllLines( new File( System.getProperty( "studio.sampledata" ), "sampledata.script" ).toPath() ) ) {
        if ( line.startsWith( "CREATE " ) && line.contains( " TABLE " ) || line.startsWith( "INSERT " ) || line.startsWith( "SET SCHEMA" ) ) {
          s.execute( line );
        }
      }
    }
  }

  @AfterAll
  static void reset() {
    ConnectionRules.admin = () -> false;
  }

  /** How often each letter and digit occurs: the two outputs order and space their text differently. */
  static TreeMap<String, Integer> characters( String text ) {
    TreeMap<String, Integer> n = new TreeMap<>();
    // not the clock, which moves between the two runs
    text.replaceAll( "\\d\\d:\\d\\d(:\\d\\d)?", "" ).codePoints().filter( Character::isLetterOrDigit ).forEach( c -> n.merge( Character.toString( c ), 1, Integer::sum ) );
    return n;
  }

  /**
   * The sample, and what differs: text only its PDF has (a chart's labels, an image here; a watermark HTML output
   * doesn't draw), or "breaks": the outputs measure text differently, so a long report's rows can fall on other pages;
   * then the whole report's text is compared, and its page count.
   */
  @ParameterizedTest
  @CsvSource( { "Financial Reports/Income Statement,", "Advanced/Orphans Widows AvoidPagebreak,breaks", "Production Reports/Invoice Statements,R e v i e w",
    "Operational Reports/Product Sales,chart", "Charts/Bar Chart,chart" } )
  void samePagesAndText( String sample, String onlyInPdf ) throws Exception {
    MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, sample + ".prpt" ).toPath() ) );
    PreviewRules.walk( r, e -> {
      if ( e instanceof org.pentaho.reporting.engine.classic.core.AbstractReportDefinition ) {
        for ( var df : DesignerFields.flatten( ( (org.pentaho.reporting.engine.classic.core.AbstractReportDefinition) e ).getDataFactory() ) ) {
          if ( df instanceof SQLReportDataFactory ) {
            DriverConnectionProvider c = new DriverConnectionProvider();
            c.setDriver( "org.hsqldb.jdbc.JDBCDriver" );
            c.setUrl( DB );
            c.setProperty( "user", "SA" );
            c.setProperty( "password", "" );
            ( (SQLReportDataFactory) df ).setConnectionProvider( c );
          }
        }
      }
    } );
    byte[] prpt = DocumentWriter.write( r );
    ByteArrayOutputStream pdf = new ByteArrayOutputStream();
    MasterReport saved = DocumentIO.parse( prpt );
    // the server's data cache needs a session
    saved.setAttribute( org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE,
      org.pentaho.reporting.engine.classic.core.AttributeNames.Core.DATA_CACHE, Boolean.FALSE );
    PdfReportUtil.createPDF( saved, pdf );
    PdfReader reader = new PdfReader( pdf.toByteArray() );
    PdfTextExtractor text = new PdfTextExtractor( reader );
    ObjectNode first = ReportPreviewTest.render( prpt, null, 0 );
    assertTrue( first.has( "html" ), first.toString() );
    assertEquals( reader.getNumberOfPages(), first.get( "pages" ).asInt(), sample );
    boolean whole = "breaks".equals( onlyInPdf );
    StringBuilder allExpected = new StringBuilder();
    StringBuilder allShown = new StringBuilder();
    for ( int i = 0; i < ( whole ? 50 : 5 ) && i < reader.getNumberOfPages(); i++ ) {
      ObjectNode page = ReportPreviewTest.render( prpt, null, i );
      String where = sample + " page " + ( i + 1 );
      String expected = text.getTextFromPage( i + 1 ).replaceAll( "\\s+", " " );
      String shown = ReportPreviewTest.text( page ).replace( "&amp;", "&" );
      if ( whole ) {
        allExpected.append( expected ).append( ' ' );
        allShown.append( shown ).append( ' ' );
      } else if ( "chart".equals( onlyInPdf ) ) {
        assertTrue( page.get( "html" ).asText().contains( "data:image" ), where );
        TreeMap<String, Integer> all = characters( expected );
        characters( shown ).forEach( ( c, n ) -> assertTrue( all.getOrDefault( c, 0 ) >= n, where + ": " + c ) );
      } else {
        assertEquals( characters( onlyInPdf == null ? expected : expected.replace( onlyInPdf, "" ) ), characters( shown ), where );
      }
    }
    assertEquals( characters( allExpected.toString() ), characters( allShown.toString() ), sample );
    System.out.println( "matches its PDF: " + sample + ", " + reader.getNumberOfPages() + " pages" );
  }
}
