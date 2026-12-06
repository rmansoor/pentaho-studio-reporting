package org.pentaho.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JndiConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DefaultCubeFileProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.JndiDataSourceProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoCubeFileProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoMondrianDataSourceProvider;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Writing the report model back to a .prpt (RD-0.2, CWBA-224) with the engine's own bundle writer, as Report Designer
 * saves. Entries of the original bundle that the model doesn't own (images, other resources) are carried over by the
 * writer from the report's bundle.
 * <p>
 * On the server, parsing swaps a report's JNDI and Mondrian connections for the platform's own providers, which have
 * no bundle writer (a save would then leave the SQL source without a connection, or fail for Mondrian). Before
 * writing, they are swapped back to the engine's standard JNDI providers with the same name: what the .prpt held, and
 * what Report Designer and the server both read.
 */
public final class DocumentWriter {
  private DocumentWriter() {
  }

  public static byte[] write( MasterReport report ) throws Exception {
    toEngineProviders( report );
    Object outputType = report.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.PREFERRED_OUTPUT_TYPE );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( report, out );
    byte[] bytes = out.toByteArray();
    return outputType instanceof String ? keepOutputType( bytes, (String) outputType ) : bytes;
  }

  /**
   * The bundle writer writes the preferred output type only when it is a registered export type (pageable/pdf,
   * table/html;page-mode=stream...). Reports saved by older designers hold short names (html, pdf), which the server
   * still uses as the report's default output; the writer would drop them. Put the value back as it was.
   */
  static byte[] keepOutputType( byte[] prpt, String value ) throws Exception {
    String attr = "core:preferred-output-type=";
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    boolean changed = false;
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( prpt ) ); ZipOutputStream zo = new ZipOutputStream( out ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        byte[] data = in.readAllBytes();
        if ( "layout.xml".equals( e.getName() ) ) {
          String xml = new String( data, StandardCharsets.UTF_8 );
          int root = xml.indexOf( "<layout " );
          if ( root >= 0 && !xml.substring( root, xml.indexOf( '>', root ) ).contains( attr ) ) {
            int at = root + "<layout ".length();
            xml = xml.substring( 0, at ) + attr + '"' + escape( value ) + "\" " + xml.substring( at );
            data = xml.getBytes( StandardCharsets.UTF_8 );
            changed = true;
          }
        }
        ZipEntry n = new ZipEntry( e.getName() );
        if ( e.getMethod() == ZipEntry.STORED ) {
          // the mimetype entry stays first and stored, as the bundle format expects
          n.setMethod( ZipEntry.STORED );
          n.setSize( data.length );
          java.util.zip.CRC32 crc = new java.util.zip.CRC32();
          crc.update( data );
          n.setCrc( crc.getValue() );
        }
        zo.putNextEntry( n );
        zo.write( data );
        zo.closeEntry();
      }
    }
    return changed ? out.toByteArray() : prpt;
  }

  private static String escape( String s ) {
    return s.replace( "&", "&amp;" ).replace( "\"", "&quot;" ).replace( "<", "&lt;" ).replace( ">", "&gt;" );
  }

  static void toEngineProviders( AbstractReportDefinition report ) {
    fix( report.getDataFactory() );
    subreports( report );
  }

  private static void subreports( Section s ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      if ( e instanceof SubReport ) {
        toEngineProviders( (SubReport) e );
      } else if ( e instanceof Section ) {
        subreports( (Section) e );
      }
    }
    if ( s instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) s;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        toEngineProviders( rl.getSubReport( i ) );
      }
    }
  }

  private static void fix( DataFactory df ) {
    if ( df instanceof CompoundDataFactory ) {
      CompoundDataFactory c = (CompoundDataFactory) df;
      for ( int i = 0; i < c.size(); i++ ) {
        fix( c.getReference( i ) ); // get(i) returns a derived copy
      }
    } else if ( df instanceof SimpleSQLReportDataFactory ) {
      SimpleSQLReportDataFactory s = (SimpleSQLReportDataFactory) df;
      if ( s.getConnectionProvider() instanceof PentahoJndiDatasourceConnectionProvider ) {
        PentahoJndiDatasourceConnectionProvider p = (PentahoJndiDatasourceConnectionProvider) s.getConnectionProvider();
        s.setConnectionProvider( new JndiConnectionProvider( p.getJndiName(), p.getUsername(), p.getPassword() ) );
      }
    } else if ( df instanceof AbstractMDXDataFactory ) {
      AbstractMDXDataFactory m = (AbstractMDXDataFactory) df;
      if ( m.getDataSourceProvider() instanceof PentahoMondrianDataSourceProvider ) {
        m.setDataSourceProvider( new JndiDataSourceProvider( dataSourceName( (PentahoMondrianDataSourceProvider) m.getDataSourceProvider() ) ) );
      }
      if ( m.getCubeFileProvider() instanceof PentahoCubeFileProvider ) {
        PentahoCubeFileProvider c = (PentahoCubeFileProvider) m.getCubeFileProvider();
        m.setCubeFileProvider( new DefaultCubeFileProvider( c.getDesignTimeFile(), c.getCubeConnectionName() ) );
      }
    }
  }

  /** The platform class keeps the name private and has no getter. */
  private static String dataSourceName( PentahoMondrianDataSourceProvider p ) {
    try {
      Field f = PentahoMondrianDataSourceProvider.class.getDeclaredField( "dataSourceName" );
      f.setAccessible( true );
      return (String) f.get( p );
    } catch ( ReflectiveOperationException e ) {
      throw new IllegalStateException( "A Mondrian data source's name couldn't be read", e );
    }
  }
}
