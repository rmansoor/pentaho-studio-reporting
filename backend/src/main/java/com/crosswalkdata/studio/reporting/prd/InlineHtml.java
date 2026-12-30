/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportProcessingException;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.SinglePageFlowSelector;
import org.pentaho.reporting.engine.classic.core.modules.output.table.base.StreamReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.PageableHtmlOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.StreamHtmlOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.URLRewriter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.URLRewriteException;
import org.pentaho.reporting.libraries.repository.ContentEntity;
import org.pentaho.reporting.libraries.repository.ContentItem;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.file.FileRepository;
import org.pentaho.reporting.libraries.repository.stream.StreamRepository;
import org.pentaho.studio.util.Json;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Comparator;

/**
 * Self-contained engine HTML: images (the title band's logo) are inlined as data: URIs, so one HTML document
 * carries everything; used by the HTML export and the print layout (CWBA-94).
 *
 * <p>The engine writes images through the HTML printer's data writer. They go to a temporary folder, and a URL
 * rewriter turns each one into a data: URI as it is referenced; the folder is deleted afterwards.</p>
 */
final class InlineHtml {
  private InlineHtml() {
  }

  /** The whole report as one HTML document. */
  static void stream( MasterReport report, OutputStream out ) throws Exception {
    File tmp = Files.createTempDirectory( "studio-html" ).toFile();
    try {
      StreamHtmlOutputProcessor processor = new StreamHtmlOutputProcessor( report.getConfiguration() );
      processor.setPrinter( printer( report, out, tmp ) );
      StreamReportProcessor sp = new StreamReportProcessor( report, processor );
      try {
        sp.processReport();
      } finally {
        sp.close();
      }
    } finally {
      delete( tmp );
    }
  }

  /**
   * One page of the paginated layout; the pageable processor writes one document per page.
   *
   * @return the number of pages
   */
  static int page( MasterReport report, int page, OutputStream out ) throws Exception {
    File tmp = Files.createTempDirectory( "studio-html" ).toFile();
    try {
      PageableHtmlOutputProcessor processor = new PageableHtmlOutputProcessor( report.getConfiguration() );
      processor.setPrinter( printer( report, out, tmp ) );
      PageableReportProcessor proc = new PageableReportProcessor( report, processor );
      try {
        proc.paginate();
        int count = proc.getLogicalPageCount();
        if ( page < 0 || page >= Math.max( 1, count ) ) {
          throw new Json.BadRequest( "Page " + page + " is out of range (0.." + ( count - 1 ) + ")" );
        }
        processor.setFlowSelector( new SinglePageFlowSelector( page ) );
        proc.processReport();
        return proc.getLogicalPageCount();
      } finally {
        proc.close();
      }
    } finally {
      delete( tmp );
    }
  }

  static AllItemsHtmlPrinter printer( MasterReport report, OutputStream out, File dataDir ) throws ReportProcessingException {
    // With a data folder the engine would externalize the stylesheet and ask for its URL before writing it (an
    // empty data: URI). Keep the styles in the document's own <style> block instead.
    report.getReportConfiguration().setConfigProperty(
      "org.pentaho.reporting.engine.classic.core.modules.output.table.html.ExternalStyle", "false" );
    try {
      ContentLocation root = new StreamRepository( out ).getRoot();
      ContentLocation data = new FileRepository( dataDir ).getRoot();
      AllItemsHtmlPrinter printer = new AllItemsHtmlPrinter( report.getResourceManager() );
      printer.setContentWriter( root, new DefaultNameGenerator( root, "index", "html" ) );
      printer.setDataWriter( data, new DefaultNameGenerator( data, "image" ) );
      printer.setUrlRewriter( new DataUriRewriter() );
      return printer;
    } catch ( Exception e ) {
      throw new ReportProcessingException( "Could not set up the HTML writer", e );
    }
  }

  /** Each written image becomes a data: URI. */
  static final class DataUriRewriter implements URLRewriter {
    @Override
    public String rewrite( ContentEntity sourceDocument, ContentEntity dataEntity ) throws URLRewriteException {
      if ( !( dataEntity instanceof ContentItem ) ) {
        throw new URLRewriteException( "Not a content item: " + dataEntity );
      }
      ContentItem item = (ContentItem) dataEntity;
      try ( InputStream in = item.getInputStream() ) {
        String mime = item.getMimeType();
        return "data:" + ( mime == null ? "application/octet-stream" : mime ) + ";base64,"
          + Base64.getEncoder().encodeToString( in.readAllBytes() );
      } catch ( Exception e ) {
        throw new URLRewriteException( "Could not inline " + item.getName(), e );
      }
    }
  }

  static void delete( File dir ) {
    try ( java.util.stream.Stream<java.nio.file.Path> s = Files.walk( dir.toPath() ) ) {
      s.sorted( Comparator.reverseOrder() ).forEach( p -> p.toFile().delete() );
    } catch ( Exception ignore ) {
      // temporary folder: best effort
    }
  }
}
