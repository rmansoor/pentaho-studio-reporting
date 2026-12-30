/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressEvent;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressListener;
import org.pentaho.reporting.engine.classic.core.layout.model.LogicalPageBox;
import org.pentaho.reporting.engine.classic.core.layout.model.ParagraphRenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.table.TableRenderBox;
import org.pentaho.reporting.engine.classic.core.layout.model.table.columns.TableColumnModel;
import org.pentaho.reporting.engine.classic.core.layout.output.ContentProcessingException;
import org.pentaho.reporting.engine.classic.core.layout.output.LogicalPageKey;
import org.pentaho.reporting.engine.classic.core.layout.process.IterateStructuralProcessStep;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.SinglePageFlowSelector;
import org.pentaho.reporting.engine.classic.core.modules.output.table.base.TableContentProducer;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlTableModule;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.PageableHtmlOutputProcessor;
import org.pentaho.reporting.engine.classic.core.util.geom.StrictGeomUtility;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.stream.StreamRepository;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One page of a report as a self-contained HTML document (RD-7.1, CWBA-259), as the server's viewer paginates it.
 * <p>
 * Everything stays in memory, the page's images too ({@link HtmlPictures}). The stream stops at {@link ReportPreview#MAX_HTML}.
 */
final class PreviewHtml {
  /** The result: the page shown (the last one when {@code page} is past it), how many there are, and what a PDF of it leaves out. */
  record Page( String html, int page, int pages, boolean rowLimitReached, List<String> notes ) {
  }

  private PreviewHtml() {
  }

  static Page render( MasterReport report, int page, PreviewRun run ) throws Exception {
    var config = report.getReportConfiguration();
    config.setConfigProperty( HtmlTableModule.INLINE_STYLE, "false" );
    HtmlPictures.configure( report );

    Bounded out = new Bounded( run );
    HtmlPictures pictures = new HtmlPictures();
    WideTables wide = new WideTables();
    PageableHtmlOutputProcessor output = new PageableHtmlOutputProcessor( report.getConfiguration() ) {
      @Override
      protected void processTableContent( LogicalPageKey key, LogicalPageBox box, TableContentProducer content ) throws ContentProcessingException {
        wide.page( box );
        super.processTableContent( key, box, content );
      }
    };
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
      return new Page( pictures.inline( out.toString( StandardCharsets.UTF_8 ), ReportPreview.MAX_HTML, run ), shown, count, processor.isQueryLimitReached(), wide.notes );
    } finally {
      processor.close();
    }
  }

  /**
   * Crosstabs (and other tables) wider than the page (CWBA-473). The preview shows all their columns, but a PDF isn't
   * continued to the right of a page.
   */
  private static final class WideTables extends IterateStructuralProcessStep {
    /** What the engine keeps free at the page's edge, to say on the PDF that columns are left out. */
    private static final long EDGE = StrictGeomUtility.toInternalValue( 12 );
    final List<String> notes = new ArrayList<>();
    private long width;

    void page( LogicalPageBox box ) {
      width = box.getPageWidth();
      startProcessing( box );
    }

    @Override
    protected boolean startTableBox( TableRenderBox box ) {
      TableColumnModel columns = box.getColumnModel();
      int all = columns.getColumnCount();
      if ( box.getX() + columns.getCachedSize() > width + StrictGeomUtility.toInternalValue( 1 ) ) {
        int fit = 0;
        while ( fit < all && box.getX() + columns.getCellPosition( fit ) + columns.getEffectiveColumnSize( fit ) <= width - EDGE ) {
          fit++;
        }
        // the fonts of a PDF may differ a little from the browser's
        String note = String.format( Locale.US, "A crosstab on this page is wider than the page: a PDF shows only about %,d of its %,d columns, row headers included. "
          + "Use fewer columns, smaller text or wider paper; Excel and CSV have them all", fit, all );
        if ( !notes.contains( note ) ) {
          notes.add( note );
        }
      }
      return true;
    }

    @Override
    protected void processParagraphChilds( ParagraphRenderBox box ) {
      // no tables in texts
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
