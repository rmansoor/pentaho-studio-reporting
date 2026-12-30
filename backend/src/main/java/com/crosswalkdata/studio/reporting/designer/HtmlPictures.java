/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlTableModule;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.URLRewriteException;
import org.pentaho.reporting.libraries.repository.ContentIOException;
import org.pentaho.reporting.libraries.repository.ContentItem;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.zip.ZipRepository;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pictures of an HTML output (images, charts, barcodes, sparklines), so that one file carries them all: the
 * preview's page (RD-7.1) and the HTML export (CWBA-442).
 * <p>
 * The engine writes them to an in-memory repository, and they are put into the finished page as data: addresses. (Not
 * while it is written: the engine's HTML writer may leave out data: links, CWBA-297.)
 */
final class HtmlPictures {
  private final String token = "img-" + UUID.randomUUID() + "-";
  private final List<ContentItem> images = new ArrayList<>();

  /** Styles in the page itself, and linked images fetched here (PreviewImages) rather than by the browser. */
  static void configure( MasterReport report ) {
    var config = report.getReportConfiguration();
    config.setConfigProperty( HtmlTableModule.EXTERNALIZE_STYLE, "false" );
    config.setConfigProperty( HtmlTableModule.COPY_EXTERNAL_IMAGES, "true" );
  }

  /** Has the printer write its pictures here. */
  void collect( AllItemsHtmlPrinter printer ) throws ContentIOException {
    ContentLocation data = new ZipRepository().getRoot();
    printer.setDataWriter( data, new DefaultNameGenerator( data, "image" ) );
    printer.setUrlRewriter( ( document, item ) -> {
      if ( !( item instanceof ContentItem ) ) {
        throw new URLRewriteException( "Not a content item" );
      }
      images.add( (ContentItem) item );
      return token + ( images.size() - 1 ) + ".x";
    } );
  }

  /** The page with its pictures in it; a page larger than {@code max} characters stops the run. */
  String inline( String html, long max, PreviewRun run ) throws IOException, ContentIOException {
    Matcher m = Pattern.compile( Pattern.quote( token ) + "(\\d{1,6})\\.x" ).matcher( html );
    StringBuilder b = new StringBuilder();
    while ( m.find() ) {
      run.check();
      ContentItem item = images.get( Integer.parseInt( m.group( 1 ) ) );
      byte[] bytes;
      try ( InputStream in = item.getInputStream() ) {
        bytes = in.readAllBytes();
      }
      if ( b.length() + bytes.length / 3L * 4 > max ) {
        run.stop( PreviewRun.Reason.SIZE );
        run.check();
      }
      String mime = item.getMimeType();
      m.appendReplacement( b, Matcher.quoteReplacement( "data:" + ( mime == null ? "application/octet-stream" : mime ) + ";base64,"
        + Base64.getEncoder().encodeToString( bytes ) ) );
    }
    return m.appendTail( b ).toString();
  }
}
