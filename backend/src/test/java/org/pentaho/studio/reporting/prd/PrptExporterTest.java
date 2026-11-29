package org.pentaho.studio.reporting.prd;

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
}
