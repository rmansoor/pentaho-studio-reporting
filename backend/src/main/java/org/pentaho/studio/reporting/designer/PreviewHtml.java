package org.pentaho.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressEvent;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressListener;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.SinglePageFlowSelector;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlTableModule;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.PageableHtmlOutputProcessor;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.stream.StreamRepository;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * One page of a report as a self-contained HTML document (RD-7.1, CWBA-259), as the server's viewer paginates it.
 * <p>
 * Everything stays in memory, the page's images too ({@link HtmlPictures}). The stream stops at {@link ReportPreview#MAX_HTML}.
 */
final class PreviewHtml {
  /** The result: the page shown (the last one when {@code page} is past it), and how many there are. */
  record Page( String html, int page, int pages, boolean rowLimitReached ) {
  }

  private PreviewHtml() {
  }

  static Page render( MasterReport report, int page, PreviewRun run ) throws Exception {
    var config = report.getReportConfiguration();
    config.setConfigProperty( HtmlTableModule.INLINE_STYLE, "false" );
    HtmlPictures.configure( report );

    Bounded out = new Bounded( run );
    HtmlPictures pictures = new HtmlPictures();
    PageableHtmlOutputProcessor output = new PageableHtmlOutputProcessor( report.getConfiguration() );
    ContentLocation root = new StreamRepository( out ).getRoot();
    AllItemsHtmlPrinter printer = new AllItemsHtmlPrinter( report.getResourceManager() );
    printer.setContentWriter( root, new DefaultNameGenerator( root, "index", "html" ) );
    pictures.collect( printer );
    output.setPrinter( printer );

    PageableReportProcessor processor = new PageableReportProcessor( report, output );
    run.onStop( processor::cancel );
    processor.addReportProgressListener( new Pages( run ) );
    try {
      processor.paginate();
      run.check();
      int count = processor.getLogicalPageCount();
      if ( count > ReportPreview.MAX_PAGES ) {
        throw new PreviewRun.Stopped( PreviewRun.Reason.PAGES );
      }
      int shown = Math.max( 0, Math.min( page, count - 1 ) );
      if ( count > 0 ) {
        output.setFlowSelector( new SinglePageFlowSelector( shown ) );
        processor.processReport();
      }
      run.check();
      return new Page( pictures.inline( out.toString( StandardCharsets.UTF_8 ), ReportPreview.MAX_HTML, run ), shown, count, processor.isQueryLimitReached() );
    } finally {
      processor.close();
    }
  }

  /** Stops a report with too many pages while it is paginated. */
  private record Pages( PreviewRun run ) implements ReportProgressListener {
    @Override
    public void reportProcessingStarted( ReportProgressEvent e ) {
      // nothing to check yet
    }

    @Override
    public void reportProcessingUpdate( ReportProgressEvent e ) {
      if ( e.getPage() > ReportPreview.MAX_PAGES ) {
        run.stop( PreviewRun.Reason.PAGES );
      }
      run.check();
    }

    @Override
    public void reportProcessingFinished( ReportProgressEvent e ) {
      // checked after each step
    }
  }

  private static final class Bounded extends OutputStream {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final PreviewRun run;

    Bounded( PreviewRun run ) {
      this.run = run;
    }

    @Override
    public void write( int b ) {
      room( 1 );
      out.write( b );
    }

    @Override
    public void write( byte[] b, int off, int len ) {
      room( len );
      out.write( b, off, len );
    }

    private void room( int more ) {
      if ( out.size() + (long) more > ReportPreview.MAX_HTML ) {
        run.stop( PreviewRun.Reason.SIZE );
        run.check();
      }
    }

    String toString( java.nio.charset.Charset c ) {
      return out.toString( c );
    }
  }
}
