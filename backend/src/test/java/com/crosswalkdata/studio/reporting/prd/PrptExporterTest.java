/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.SqlDataSource;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.ClassicEngineInfo;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-91: the Report Designer bundle. */
class PrptExporterTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private static Domain domain( SqlDataSource.DataSourceType type ) {
    SqlDataSource ds = new SqlDataSource();
    ds.setType( type );
    ds.setDatabaseName( "SampleData" );
    SqlPhysicalModel pm = new SqlPhysicalModel();
    pm.setDatasource( ds );
    Domain d = new Domain();
    d.addPhysicalModel( pm );
    return d;
  }

  @Test
  void embedsMetadataOnlyForJndiConnections() {
    assertNull( PrptExporter.jndiOnly( domain( SqlDataSource.DataSourceType.JNDI ) ) );
    String why = PrptExporter.jndiOnly( domain( SqlDataSource.DataSourceType.NATIVE ) );
    assertTrue( why != null && why.contains( "SampleData" ) && why.contains( "not a JNDI" ), why );
  }

  @Test
  void xmiPathIsInsideTheBundle() {
    assertEquals( "metadata/steel-wheels.xmi", PrptExporter.xmiPath( "steel-wheels.xmi" ) );
    assertEquals( "metadata/steel-wheels.xmi", PrptExporter.xmiPath( "steel-wheels" ) );
    assertEquals( "metadata/a_b_c.xmi", PrptExporter.xmiPath( "a/b c" ) );
  }

  @Test
  void bundleCarriesTheXmiAndASpecVersionEveryDesignerOfThisMajorOpens() throws Exception {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, Json.parse( "{\"kind\":\"report\",\"columns\":[{\"column\":\"A\",\"caption\":\"A\",\"summary\":\"NONE\"}]}" ) );
    byte[] prpt = PrptExporter.write( r, "metadata/x.xmi", "<xmi/>" );
    String meta = null;
    String xmi = null;
    String manifest = null;
    try ( ZipInputStream z = new ZipInputStream( new ByteArrayInputStream( prpt ) ) ) {
      for ( ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        String body = new String( z.readAllBytes(), StandardCharsets.UTF_8 );
        if ( e.getName().equals( "meta.xml" ) ) {
          meta = body;
        } else if ( e.getName().equals( "metadata/x.xmi" ) ) {
          xmi = body;
        } else if ( e.getName().equals( "META-INF/manifest.xml" ) ) {
          manifest = body;
        }
      }
    }
    assertEquals( "<xmi/>", xmi );
    assertTrue( manifest.contains( "metadata/x.xmi" ) );
    int major = PrptExporter.specMajor( ClassicEngineInfo.getInstance().getReleaseMajor() );
    if ( major > 0 ) {
      assertTrue( meta.matches( "(?s).*prpt-spec\\.version\\.major[^>]*>" + major + "<.*" ), meta );
      assertTrue( meta.matches( "(?s).*prpt-spec\\.version\\.minor[^>]*>0<.*" ), meta );
      assertTrue( meta.matches( "(?s).*prpt-spec\\.version\\.patch[^>]*>0<.*" ), meta );
    }
  }

  /** Review of #9: a copy with top/bottom rules says that its cut-offs are today's. */
  @Test
  void noteSaysTopBottomCutOffsAreFixedInTheCopy() {
    com.fasterxml.jackson.databind.JsonNode plain = org.pentaho.studio.util.Json.parse( "{\"columns\":[{\"column\":\"S\",\"rules\":[{\"kind\":\"value\"}]}]}" );
    com.fasterxml.jackson.databind.JsonNode rank = org.pentaho.studio.util.Json.parse( "{\"columns\":[{\"column\":\"S\",\"rules\":[{\"kind\":\"rank\"}]}]}" );
    org.junit.jupiter.api.Assertions.assertNull( PrptExporter.note( null, plain ) );
    org.junit.jupiter.api.Assertions.assertEquals( "A.", PrptExporter.note( "A.", plain ) );
    org.junit.jupiter.api.Assertions.assertTrue( PrptExporter.note( null, rank ).startsWith( "Top/bottom formatting keeps the cut-offs" ) );
    org.junit.jupiter.api.Assertions.assertTrue( PrptExporter.note( "A.", rank ).startsWith( "A. Top/bottom" ) );
  }

  /** Review of #19: a copy of a report on a SQL source says the copy's connection isn't Studio's read-only one. */
  @Test
  void noteSaysASqlCopyRunsWithoutStudiosReadOnlyConnection() {
    com.fasterxml.jackson.databind.JsonNode sql = org.pentaho.studio.util.Json.parse( "{\"source\":{\"type\":\"sql\"},\"columns\":[]}" );
    org.junit.jupiter.api.Assertions.assertTrue( PrptExporter.note( null, sql ).contains( "database account must be read-only" ) );
    org.junit.jupiter.api.Assertions.assertNull( PrptExporter.note( null, org.pentaho.studio.util.Json.parse( "{\"source\":{\"type\":\"olap\"}}" ) ) );
  }

  // ---- CWBA-545: the embedded model survives a save ------------------------------------------------------------------

  private static final String MODEL = "metadata/healthcare.xmi";

  private static byte[] exported( String xmi ) throws Exception {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, Json.parse( "{\"kind\":\"report\",\"title\":\"T\",\"columns\":[{\"column\":\"A\",\"caption\":\"A\",\"summary\":\"NONE\"}]}" ) );
    return PrptExporter.write( r, xmi == null ? null : MODEL, xmi );
  }

  /** The file's entries, by name. */
  static java.util.Map<String, String> entries( byte[] prpt ) throws Exception {
    java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
    try ( ZipInputStream z = new ZipInputStream( new ByteArrayInputStream( prpt ) ) ) {
      for ( ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        m.put( e.getName(), new String( z.readAllBytes(), StandardCharsets.UTF_8 ) );
      }
    }
    return m;
  }

  /** A save in the web Report Designer with one change: the first label's font size. */
  private static byte[] savedWithAFontChange( byte[] prpt, int size ) throws Exception {
    com.fasterxml.jackson.databind.node.ObjectNode doc =
      com.crosswalkdata.studio.reporting.designer.DocumentReader.read( com.crosswalkdata.studio.reporting.designer.DocumentIO.parse( prpt ), java.util.Locale.US );
    com.fasterxml.jackson.databind.JsonNode label = doc.get( "report" ).findParents( "type" ).stream()
      .filter( n -> "label".equals( n.path( "type" ).asText() ) ).findFirst().orElseThrow();
    ( (com.fasterxml.jackson.databind.node.ObjectNode) label ).with( "styles" ).put( "font-size", String.valueOf( size ) );
    byte[] saved = com.crosswalkdata.studio.reporting.designer.DocumentSave.save( prpt, doc );
    org.junit.jupiter.api.Assertions.assertNotNull( saved, "the change was saved" );
    return saved;
  }

  @Test
  void theEmbeddedModelIsKeptWhenTheDesignerSavesTheFile() throws Exception {
    String xmi = "<xmi>the model</xmi>";
    byte[] prpt = exported( xmi );
    assertTrue( entries( prpt ).get( "META-INF/manifest.xml" ).matches( "(?s).*sticky=\"true\"[^>]*full-path=\"" + MODEL + "\".*" ),
      "marked to be kept by Report Designer's writer" );

    byte[] once = savedWithAFontChange( prpt, 23 );
    assertEquals( xmi, entries( once ).get( MODEL ) );
    assertEquals( xmi, entries( savedWithAFontChange( once, 24 ) ).get( MODEL ), "and after a second save" );
  }

  @Test
  void aFileThatAlreadyLostItsModelStillOpensAndSaves() throws Exception {
    // saved by the web designer before the fix (CWBA-224 to CWBA-545): the model file is gone
    byte[] lost = savedWithAFontChange( exported( null ), 23 );
    assertNull( entries( lost ).get( MODEL ) );
    byte[] again = savedWithAFontChange( lost, 24 );
    assertNull( entries( again ).get( MODEL ) );
    assertTrue( entries( again ).containsKey( "layout.xml" ) );
  }
}
