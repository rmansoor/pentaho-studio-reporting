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
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-13.2 (CWBA-275): the XML (XPath) data source: XML controls JDBC's query runs; files are confined and checked. */
class XmlSourcesTest {
  static byte[] sample;
  static final String CUSTOMERS = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<?pentaho-dataset java.lang.Integer,java.lang.String?>\n"
    + "<result-set><row><CUSTOMERS_CUSTOMERNUMBER>103</CUSTOMERS_CUSTOMERNUMBER><CUSTOMERS_CUSTOMERNAME>Atelier graphique</CUSTOMERS_CUSTOMERNAME></row>"
    + "<row><CUSTOMERS_CUSTOMERNUMBER>112</CUSTOMERS_CUSTOMERNUMBER><CUSTOMERS_CUSTOMERNAME>Signal Gift Stores</CUSTOMERS_CUSTOMERNAME></row></result-set>";
  /** The repository the tests read: path to bytes. */
  final Map<String, byte[]> repo = new HashMap<>();

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    sample = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Advanced/XML controls JDBC.prpt" ).toPath() );
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    ConnectionRules.approvedJndi = n -> false; // the sample's SQL source isn't run here
    XmlSources.repository = repo::get;
    repo.put( "/public/data/customer.xml", CUSTOMERS.getBytes( StandardCharsets.UTF_8 ) );
  }

  @AfterEach
  void ended() {
    XmlSources.repository = p -> null;
  }

  private static ObjectNode xmlSource( JsonNode doc ) {
    for ( JsonNode s : doc.at( "/report/dataSources" ) ) {
      if ( XmlSources.TYPE.equals( s.path( "class" ).asText() ) ) {
        return (ObjectNode) s;
      }
    }
    return null;
  }

  /** The sample, its XML file now a repository file. */
  private byte[] fromRepository( String path, boolean legacy ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ObjectNode xml = (ObjectNode) xmlSource( doc ).get( "xml" );
    xml.put( "file", path );
    ( (ObjectNode) xml.get( "queries" ).get( "default" ) ).put( "legacy", legacy ).put( "xpath", legacy ? "/*/*" : "/result-set/row" );
    return DocumentSave.save( sample, doc );
  }

  @Test
  void theSamplesXmlSourceIsRead() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ObjectNode s = xmlSource( doc );
    assertNotNull( s );
    assertTrue( s.get( "editable" ).asBoolean() );
    assertEquals( "customer.xml", s.at( "/xml/file" ).asText() );
    assertEquals( "/*/*", s.at( "/xml/queries/default/xpath" ).asText() );
    assertTrue( s.at( "/xml/queries/default/legacy" ).asBoolean() );
    assertNull( DocumentSave.save( sample, doc ), "read and sent back, nothing changes" );
  }

  @Test
  void xmlControlsJdbcsQueryRuns() throws Exception {
    for ( boolean legacy : new boolean[] { true, false } ) {
      MasterReport r = DocumentIO.parse( fromRepository( "/public/data/customer.xml", legacy ) );
      String fields = DesignerFields.fields( r, 5000, "default" ).toString();
      assertTrue( fields.contains( "CUSTOMERS_CUSTOMERNAME" ), fields );
      String rows = DesignerFields.preview( r, "default", 10 ).toString();
      assertTrue( rows.contains( "Atelier graphique" ) && rows.contains( "Signal Gift Stores" ), rows );
    }
  }

  @Test
  void aFileTheReportHoldsIsRead() throws Exception {
    // the report's own file: added to its bundle as Report Designer keeps it
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    try ( java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( sample ) );
          java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream( bytes ) ) {
      for ( java.util.zip.ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        out.putNextEntry( new java.util.zip.ZipEntry( e.getName() ) );
        in.transferTo( out );
      }
      out.putNextEntry( new java.util.zip.ZipEntry( "customer.xml" ) );
      out.write( CUSTOMERS.getBytes( StandardCharsets.UTF_8 ) );
    }
    String rows = DesignerFields.preview( DocumentIO.parse( bytes.toByteArray() ), "default", 10 ).toString();
    assertTrue( rows.contains( "Atelier graphique" ), rows );
    // the sample as it is: the file isn't in the report, and nothing else is tried
    String missing = DesignerFields.preview( DocumentIO.parse( sample ), "default", 10 ).toString();
    assertFalse( missing.contains( "Atelier" ), missing );
  }

  /** A file with an external entity: its content never reaches the rows, and the file is refused. */
  @Test
  void anExternalEntityIsRefused() throws Exception {
    Path secret = Files.createTempFile( "xxe", ".txt" );
    try {
      Files.writeString( secret, "TOP-SECRET-VALUE" );
      String xxe = "<?xml version=\"1.0\"?><!DOCTYPE result-set [<!ENTITY x SYSTEM \"" + secret.toUri() + "\">]>"
        + "<result-set><row><CUSTOMERS_CUSTOMERNAME>&x;</CUSTOMERS_CUSTOMERNAME></row></result-set>";
      repo.put( "/public/data/evil.xml", xxe.getBytes( StandardCharsets.UTF_8 ) );
      assertTrue( XmlSources.contentReason( xxe.getBytes( StandardCharsets.UTF_8 ) ).contains( "DOCTYPE" ) );
      // the source the designer runs, in both query styles
      for ( boolean legacy : new boolean[] { false, true } ) {
        XmlSources.Checked c = new XmlSources.Checked();
        c.setXqueryDataFile( "/public/data/evil.xml" );
        c.setQuery( "q", legacy ? "/*/*" : "/result-set/row", legacy );
        c.initialize( new org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext() );
        org.pentaho.reporting.engine.classic.core.ReportDataFactoryException e = assertThrows( org.pentaho.reporting.engine.classic.core.ReportDataFactoryException.class,
          () -> c.queryData( "q", new org.pentaho.reporting.engine.classic.core.StaticDataRow() ) );
        assertTrue( e.getMessage().contains( "DOCTYPE" ), e.getMessage() );
      }
      for ( boolean legacy : new boolean[] { true, false } ) {
        MasterReport r = DocumentIO.parse( fromRepository( "/public/data/evil.xml", legacy ) );
        String rows = DesignerFields.preview( r, "default", 10 ).toString();
        assertFalse( rows.contains( "TOP-SECRET-VALUE" ), rows );
        String fields = DesignerFields.fields( r, 5000, "default" ).toString();
        assertFalse( fields.contains( "TOP-SECRET-VALUE" ), fields );
        try ( PreviewRun run = PreviewRun.start( "suzy", "xml", 0, ReportPreviewTest.PLENTY ) ) {
          String page;
          try {
            page = ReportPreview.render( fromRepository( "/public/data/evil.xml", legacy ), null, 0, run, java.util.Locale.US ).toString();
          } catch ( Exception refused ) {
            page = String.valueOf( refused.getMessage() );
          }
          assertFalse( page.contains( "TOP-SECRET-VALUE" ), page );
        }
      }
    } finally {
      Files.deleteIfExists( secret );
    }
  }

  @Test
  void pathsAndQueriesAreChecked() throws Exception {
    for ( String bad : new String[] { "http://example.com/c.xml", "file:/etc/c.xml", "../c.xml", "/public/../etc/c.xml", "C:\\c.xml",
      "/public/c.txt", "//host/c.xml", "", "/public//c.xml" } ) {
      ObjectNode doc = DocumentSaveTest.doc( sample );
      ( (ObjectNode) xmlSource( doc ).get( "xml" ) ).put( "file", bad );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, doc ), bad );
    }
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) xmlSource( doc ).at( "/xml/queries/default" ) ).put( "xpath", "/*[" );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, doc ) ).getMessage().contains( "XPath" ) );

    // a repository file the user can't read
    MasterReport r = DocumentIO.parse( fromRepository( "/public/private/hidden.xml", false ) );
    String rows = DesignerFields.preview( r, "default", 10 ).toString();
    assertFalse( rows.contains( "\"rows\":[[" ), rows );
  }

  @Test
  void aNewXmlSourceIsAddedAndRuns() throws Exception {
    byte[] blank = BlankReport.create( "Xml" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode sources = (ArrayNode) doc.at( "/report/dataSources" );
    ObjectNode s = sources.addObject().put( "id", "new:x" ).put( "class", XmlSources.TYPE ).put( "label", "XML" );
    s.putArray( "queries" ).add( "Customers" );
    ObjectNode xml = s.putObject( "xml" ).put( "file", "/public/data/customer.xml" );
    xml.putObject( "queries" ).putObject( "Customers" ).put( "xpath", "/result-set/row" ).put( "legacy", false );
    doc.with( "report" ).put( "query", "Customers" );
    byte[] saved = DocumentSave.save( blank, doc );
    ObjectNode again = xmlSource( DocumentSaveTest.doc( saved ) );
    assertEquals( "/public/data/customer.xml", again.at( "/xml/file" ).asText() );
    assertEquals( "/result-set/row", again.at( "/xml/queries/Customers/xpath" ).asText() );
    String rows = DesignerFields.preview( DocumentIO.parse( saved ), "Customers", 10 ).toString();
    assertTrue( rows.contains( "Signal Gift Stores" ), rows );

    // without its file it isn't added
    ObjectNode none = DocumentSaveTest.doc( blank );
    ObjectNode n = ( (ArrayNode) none.at( "/report/dataSources" ) ).addObject().put( "id", "new:y" ).put( "class", XmlSources.TYPE );
    n.putArray( "queries" ).add( "Q" );
    n.putObject( "xml" ).putObject( "queries" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, none ) );
  }
}
