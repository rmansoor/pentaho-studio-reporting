/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.pdf.PdfArray;
import com.lowagie.text.pdf.PdfDictionary;
import com.lowagie.text.pdf.PdfName;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.PdfString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DefaultReportEnvironment;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-101: drill links to Studio documents, .prpt reports and URLs. */
class DrillLinksTest {
  static final String BASE = "http://srv:8090/pentaho/";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static JsonNode spec( String groupLink, String columnLink ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Regions\","
      + "\"groups\":[{\"id\":\"g0\",\"column\":\"T\",\"caption\":\"Region\",\"showSummary\":false" + ( groupLink == null ? "" : ",\"link\":" + groupLink ) + "}],"
      + "\"columns\":[{\"id\":\"c\",\"column\":\"C\",\"caption\":\"Country\",\"dataType\":\"STRING\",\"summary\":\"NONE\"" + ( columnLink == null ? "" : ",\"link\":" + columnLink ) + "},"
      + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"aggregation\":\"NONE\",\"summary\":\"NONE\"}],"
      + "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"C\"},{\"column\":\"S\"}]}},"
      + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":false}}" );
  }

  static final String TO_CUSTOMERS = "{\"type\":\"studio\",\"target\":\"/home/admin/Studio split test/Customers by region.xtable\","
    + "\"params\":[{\"name\":\"BC_CUSTOMER_W_TER_TERRITORY\",\"field\":\"T\"}]}";

  static MasterReport report( JsonNode spec ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "T", "C", "S" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 2 ? Double.class : String.class;
      }
    };
    m.addRow( new Object[] { "APAC", "Australia", 10.0 } );
    m.addRow( new Object[] { "APAC", "Japan", 20.0 } );
    m.addRow( new Object[] { "EMEA", "Côte d'Ivoire & co", 30.0 } );
    MasterReport r = new MasterReport();
    r.setReportEnvironment( new DefaultReportEnvironment( r.getConfiguration() ) {
      @Override
      public String getEnvironmentProperty( String key ) {
        return "serverBaseURL".equals( key ) || "pentahoBaseURL".equals( key ) ? BASE : (String) super.getEnvironmentProperty( key );
      }
    } );
    ReportCompiler.layout( r, spec, new ReportBands.Context( ZonedDateTime.now(), "", "", null, null ) );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    return r;
  }

  static List<String> htmlLinks( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    InlineHtml.stream( r, out );
    List<String> links = new ArrayList<>();
    Matcher m = Pattern.compile( "<a href=\"([^\"]+)\"" ).matcher( out.toString( StandardCharsets.UTF_8 ) );
    while ( m.find() ) {
      links.add( m.group( 1 ).replace( "&amp;", "&" ).replace( "&apos;", "'" ) );
    }
    return links;
  }

  static List<String> pdfLinks( MasterReport r ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, out );
    PdfReader reader = new PdfReader( out.toByteArray() );
    List<String> uris = new ArrayList<>();
    for ( int p = 1; p <= reader.getNumberOfPages(); p++ ) {
      PdfArray annots = reader.getPageN( p ).getAsArray( PdfName.ANNOTS );
      if ( annots == null ) {
        continue;
      }
      for ( int i = 0; i < annots.size(); i++ ) {
        PdfDictionary a = annots.getAsDict( i );
        PdfDictionary action = a == null ? null : a.getAsDict( PdfName.A );
        PdfString uri = action == null ? null : action.getAsString( PdfName.URI );
        if ( uri != null ) {
          uris.add( uri.toUnicodeString() );
        }
      }
    }
    return uris;
  }

  static final String APAC = BASE + "api/repos/:home:admin:Studio%20split%20test:Customers%20by%20region.xtable/xtable.view?BC_CUSTOMER_W_TER_TERRITORY=APAC";
  static final String EMEA = APAC.replace( "=APAC", "=EMEA" );

  @Test
  void clickingARegionOpensTheCustomerReportFilteredToIt() throws Exception {
    MasterReport r = report( spec( TO_CUSTOMERS, null ) );
    assertEquals( List.of( APAC, EMEA ), htmlLinks( r ), "HTML: one link per region header" );
    assertEquals( List.of( APAC, EMEA ), pdfLinks( report( spec( TO_CUSTOMERS, null ) ) ), "PDF: a link annotation per region" );
  }

  @Test
  void columnLinksToAUrlAndAPrptEncodeTheRowsValues() throws Exception {
    String url = "{\"type\":\"url\",\"target\":\"https://example.com/country\",\"params\":[{\"name\":\"name\",\"field\":\"C\"},{\"name\":\"region\",\"field\":\"T\"}]}";
    List<String> links = htmlLinks( report( spec( null, url ) ) );
    assertEquals( 3, links.size() );
    assertEquals( "https://example.com/country?name=Australia&region=APAC", links.get( 0 ) );
    // values are URL-encoded (UTF-8), so '&' in a value does not split the parameters
    assertEquals( "https://example.com/country?name=C%C3%B4te%20d'Ivoire%20%26%20co&region=EMEA", links.get( 2 ) );
    String prpt = "{\"type\":\"prpt\",\"target\":\"/public/Steel Wheels/Top Customers.prpt\",\"params\":[{\"name\":\"territory\",\"field\":\"T\"}]}";
    List<String> p = htmlLinks( report( spec( prpt, null ) ) );
    assertTrue( p.get( 0 ).startsWith( BASE + "api/repos/:public:Steel%20Wheels:Top%20Customers.prpt/" ) && p.get( 0 ).contains( "territory=APAC" ), p.get( 0 ) );
  }

  @Test
  void linksSurviveAPrptRoundTrip() throws Exception {
    MasterReport r = report( spec( TO_CUSTOMERS, null ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( r, out );
    MasterReport back = (MasterReport) new ResourceManager().createDirectly( out.toByteArray(), MasterReport.class ).getResource();
    back.setReportEnvironment( r.getReportEnvironment() );
    assertEquals( List.of( APAC, EMEA ), htmlLinks( back ) );
  }

  @Test
  void linksAreChecked() {
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"type\":\"ftp\",\"target\":\"x\"}", null ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"type\":\"url\",\"target\":\"javascript:alert(1)\"}", null ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"type\":\"studio\",\"target\":\"/x.txt\"}", null ) ) );
    assertThrows( Json.BadRequest.class, () -> report( spec( "{\"type\":\"studio\",\"target\":\"/x.xtable\",\"params\":[{\"name\":\"a\",\"field\":\"NOPE\"}]}", null ) ) );
    assertEquals( ":home:admin:A%20B.xtable", DrillLinks.pathId( "/home/admin/A B.xtable" ) );
  }
}
