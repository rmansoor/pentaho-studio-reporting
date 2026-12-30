/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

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
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.SimplePmdDataFactory;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.docbundle.MemoryDocumentBundle;
import org.pentaho.reporting.libraries.docbundle.WriteableDocumentBundle;
import org.pentaho.reporting.platform.plugin.connection.PentahoCubeFileProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoJndiDatasourceConnectionProvider;
import org.pentaho.reporting.platform.plugin.connection.PentahoMondrianDataSourceProvider;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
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
 * <p>
 * CWBA-545: the writer carries over only entries marked sticky. A Metadata model embedded for Report Designer
 * ({@code xmi-file} of a Metadata data source, see {@code PrptExporter}) is kept too, and marked sticky, also in files
 * exported before the exporter marked it.
 */
public final class DocumentWriter {
  private DocumentWriter() {
  }

  public static byte[] write( MasterReport report ) throws Exception {
    toEngineProviders( report );
    Object outputType = report.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.PREFERRED_OUTPUT_TYPE );
    // what BundleWriter.writeReportToZipStream does, with the embedded models put back before the zip is made
    MemoryDocumentBundle bundle = new MemoryDocumentBundle();
    new BundleWriter().writeReport( bundle, report );
    keepModels( report, bundle );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleUtilities.writeAsZip( out, bundle );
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

  /**
   * CWBA-545: each model file a Metadata data source of the report or its sub-reports names, when the stored bundle
   * holds it, is in the written bundle, as it was and marked sticky.
   */
  static void keepModels( MasterReport report, WriteableDocumentBundle out ) throws IOException {
    DocumentBundle in = report.getBundle();
    if ( in == null ) {
      return;
    }
    Set<String> paths = new LinkedHashSet<>();
    models( report, paths );
    for ( String p : paths ) {
      if ( !out.isEntryExists( p ) ) {
        if ( !in.isEntryExists( p ) || !in.isEntryReadable( p ) ) {
          continue; // a file outside the bundle, or one that is already gone
        }
        try ( InputStream i = in.getEntryAsStream( p ); OutputStream o = out.createEntry( p, mime( in, p ) ) ) {
          i.transferTo( o );
        }
      }
      out.getWriteableDocumentMetaData().setEntryAttribute( p, BundleUtilities.STICKY_FLAG, "true" );
    }
  }

  private static String mime( DocumentBundle b, String path ) {
    String m = b.getEntryMimeType( path );
    return m == null || m.isEmpty() ? "text/xml" : m;
  }

  /** The bundle paths the Metadata data sources of the report and its sub-reports load their model from. */
  static void models( AbstractReportDefinition report, Set<String> paths ) {
    models( report.getDataFactory(), paths );
    for ( SubReport s : subReports( report, new java.util.ArrayList<>() ) ) {
      models( s, paths );
    }
  }

  private static void models( DataFactory df, Set<String> paths ) {
    if ( df instanceof CompoundDataFactory ) {
      CompoundDataFactory c = (CompoundDataFactory) df;
      for ( int i = 0; i < c.size(); i++ ) {
        models( c.getReference( i ), paths );
      }
    } else if ( df instanceof SimplePmdDataFactory ) {
      String f = ( (SimplePmdDataFactory) df ).getXmiFile();
      if ( f != null && !f.isEmpty() && !f.contains( ":" ) && !f.startsWith( "/" ) ) {
        paths.add( f );
      }
    }
  }

  /** The sub-reports directly inside a report (not those inside them). */
  private static java.util.List<SubReport> subReports( Section s, java.util.List<SubReport> out ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      if ( e instanceof SubReport ) {
        out.add( (SubReport) e );
      } else if ( e instanceof Section ) {
        subReports( (Section) e, out );
      }
    }
    if ( s instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) s;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        out.add( rl.getSubReport( i ) );
      }
    }
    return out;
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
  static String dataSourceName( PentahoMondrianDataSourceProvider p ) {
    try {
      Field f = PentahoMondrianDataSourceProvider.class.getDeclaredField( "dataSourceName" );
      f.setAccessible( true );
      return (String) f.get( p );
    } catch ( ReflectiveOperationException e ) {
      throw new IllegalStateException( "A Mondrian data source's name couldn't be read", e );
    }
  }
}
