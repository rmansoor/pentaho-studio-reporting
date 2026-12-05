package proto;

import org.pentaho.reporting.designer.core.editor.report.layouting.DesignerOutputProcessor;
import org.pentaho.reporting.designer.core.editor.report.layouting.DesignerOutputProcessorMetaData;
import org.pentaho.reporting.designer.core.editor.report.layouting.DesignerRenderComponentFactory;
import org.pentaho.reporting.designer.core.editor.report.layouting.DesignerReportProcessor;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.RenderNode;
import org.pentaho.reporting.engine.classic.core.util.geom.StrictGeomUtility;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

import java.io.File;
import java.io.PrintWriter;
import java.util.*;

/**
 * CWBA-232: lays a report out the way Report Designer's design view does (DESIGNTIME, no data) and writes each
 * element's box in points, one JSON line per element, plus timing. Built twice from this template: org.pentaho.reporting.designer.core.editor.report.layouting is
 * Report Designer's own package (ref) or the ported one (server).
 * Usage: Dump <out-dir> <report.prpt>...
 */
public class Dump {
  static LogicalPageBox layout( MasterReport report ) throws Exception {
    DesignerOutputProcessorMetaData md = new DesignerOutputProcessorMetaData();
    md.initialize( report.getConfiguration() );
    DesignerRenderComponentFactory f = new DesignerRenderComponentFactory( md );
    DesignerOutputProcessor op = new DesignerOutputProcessor( md );
    new DesignerReportProcessor( report, op, f ).processReport();
    return op.getLogicalPage();
  }

  static void collect( Section s, String path, Map<Object, String[]> out ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      String p = path + "/" + e.getElementTypeName() + "[" + i + "]" + ( e.getName() == null || e.getName().isEmpty() ? "" : "(" + e.getName() + ")" );
      out.put( e.getObjectID(), new String[] { p, e.getElementTypeName() } );
      if ( e instanceof Section && !( e instanceof SubReport ) ) collect( (Section) e, p, out );
    }
    if ( s instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) s;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        SubReport sr = rl.getSubReport( i );
        out.put( sr.getObjectID(), new String[] { path + "/subreport#" + i, "sub-report" } );
      }
    }
  }

  static void walk( RenderNode n, Map<Object, String[]> ids, Map<String, double[]> boxes ) {
    if ( !( n instanceof RenderBox ) ) return;
    RenderBox b = (RenderBox) n;
    String[] id = ids.get( b.getNodeLayoutProperties().getInstanceId() );
    if ( id != null && !boxes.containsKey( id[ 0 ] ) ) {
      boxes.put( id[ 0 ], new double[] { StrictGeomUtility.toExternalValue( b.getX() ), StrictGeomUtility.toExternalValue( b.getY() ),
        StrictGeomUtility.toExternalValue( b.getWidth() ), StrictGeomUtility.toExternalValue( b.getHeight() ) } );
    }
    for ( RenderNode c = b.getFirstChild(); c != null; c = c.getNext() ) walk( c, ids, boxes );
  }

  static String q( String s ) {
    return '"' + s.replace( "\\", "\\\\" ).replace( "\"", "\\\"" ) + '"';
  }

  public static void main( String[] args ) throws Exception {
    ClassicEngineBoot.getInstance().start();
    File outDir = new File( args[ 0 ] );
    outDir.mkdirs();
    ResourceManager mgr = new ResourceManager();
    for ( int a = 1; a < args.length; a++ ) {
      File in = new File( args[ a ] );
      String name = in.getParentFile().getName() + "__" + in.getName().replace( ".prpt", "" );
      try ( PrintWriter w = new PrintWriter( new File( outDir, name + ".jsonl" ), "UTF-8" ) ) {
        try {
          MasterReport report = (MasterReport) mgr.createDirectly( in, MasterReport.class ).getResource();
          Map<Object, String[]> ids = new LinkedHashMap<>();
          ids.put( report.getObjectID(), new String[] { "report", "master-report" } );
          collect( report, "report", ids );
          // warm up, then the median of 5
          LogicalPageBox page = null;
          for ( int i = 0; i < 3; i++ ) page = layout( report );
          long[] ms = new long[ 5 ];
          for ( int i = 0; i < 5; i++ ) {
            long t = System.nanoTime();
            page = layout( report );
            ms[ i ] = ( System.nanoTime() - t ) / 1_000;
          }
          Arrays.sort( ms );
          long t0 = System.nanoTime();
          MasterReport cold = (MasterReport) new ResourceManager().createDirectly( in, MasterReport.class ).getResource();
          layout( cold );
          long coldUs = ( System.nanoTime() - t0 ) / 1_000;
          Map<String, double[]> boxes = new LinkedHashMap<>();
          walk( page, ids, boxes );
          walk( page.getHeaderArea(), ids, boxes );
          walk( page.getFooterArea(), ids, boxes );
          walk( page.getRepeatFooterArea(), ids, boxes );
          walk( page.getWatermarkArea(), ids, boxes );
          int rootBands = 0;
          for ( String[] v : ids.values() ) if ( v[ 0 ].indexOf( '/' ) == v[ 0 ].lastIndexOf( '/' ) && v[ 0 ].startsWith( "report/" ) ) rootBands++;
          w.println( "{\"timing\":{\"medianUs\":" + ms[ 2 ] + ",\"minUs\":" + ms[ 0 ] + ",\"maxUs\":" + ms[ 4 ] + ",\"freshLoadAndLayoutUs\":" + coldUs + ",\"rootBands\":" + rootBands + ",\"elements\":" + ids.size() + ",\"boxed\":" + boxes.size() + "}}" );
          for ( Map.Entry<Object, String[]> e : ids.entrySet() ) {
            double[] bx = boxes.get( e.getValue()[ 0 ] );
            w.println( "{\"path\":" + q( e.getValue()[ 0 ] ) + ",\"type\":" + q( e.getValue()[ 1 ] ) + ( bx == null ? ",\"box\":null" : ",\"box\":[" + bx[ 0 ] + "," + bx[ 1 ] + "," + bx[ 2 ] + "," + bx[ 3 ] + "]" ) + "}" );
          }
          System.out.println( name + ": " + boxes.size() + "/" + ids.size() + " boxed, median " + ms[ 2 ] / 1000.0 + " ms" );
        } catch ( Throwable t ) {
          w.println( "{\"error\":" + q( String.valueOf( t ) ) + "}" );
          System.out.println( name + ": ERROR " + t );
          for ( Throwable c = t.getCause(); c != null; c = c.getCause() ) System.out.println( "  caused by " + c );
        }
      }
    }
    System.exit( 0 );
  }
}
