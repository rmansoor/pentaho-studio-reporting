/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressEvent;
import org.pentaho.reporting.engine.classic.core.event.ReportProgressListener;
import org.pentaho.reporting.engine.classic.core.layout.output.AbstractReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.base.PageableReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.plaintext.PageableTextOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.plaintext.driver.TextFilePrinterDriver;
import org.pentaho.reporting.engine.classic.core.modules.output.table.base.FlowReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.base.StreamReportProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.StreamCSVOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.AllItemsHtmlPrinter;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.StreamHtmlOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.rtf.StreamRTFOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.FlowExcelOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xml.XmlTableOutputProcessor;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xml.internal.XmlTableOutputProcessorMetaData;
import org.pentaho.reporting.libraries.repository.ContentLocation;
import org.pentaho.reporting.libraries.repository.DefaultNameGenerator;
import org.pentaho.reporting.libraries.repository.stream.StreamRepository;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exports of the unsaved document (RD-7.2, CWBA-260): what running the edited report in a format gives, without
 * saving it. The .prpt is made as the preview makes it (RD-7.1), opened again and checked as a whole
 * ({@link PreviewRules}), with its parameters as the preview panel works them out; then it runs with the preview's
 * limits on rows and query time, and an output stream that checks the run's clock on every write and stops past
 * {@link #MAX_BYTES}. Nothing is written to the repository or to disk.
 */
final class ReportExport {
  /** The most rows each query of an export returns (exports from the designer are for checking, not bulk data). */
  static final int MAX_ROWS = 50_000;
  /** The largest export, in bytes. */
  static final int MAX_BYTES = 64 * 1024 * 1024;
  /** The limit in force (tests lower it). */
  static int maxBytes = MAX_BYTES;

  /** Each format: its extension, content type and how the engine writes it. */
  enum Format {
    PDF( "pdf", "application/pdf" ),
    XLSX( "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ),
    XLS( "xls", "application/vnd.ms-excel" ),
    CSV( "csv", "text/csv; charset=UTF-8" ),
    RTF( "rtf", "application/rtf" ),
    HTML( "html", "text/html; charset=UTF-8" ),
    TXT( "txt", "text/plain; charset=UTF-8" ),
    XML( "xml", "application/xml" );

    final String extension;
    final String contentType;

    Format( String extension, String contentType ) {
      this.extension = extension;
      this.contentType = contentType;
    }

    static Format of( String name ) {
      for ( Format f : values() ) {
        if ( f.extension.equalsIgnoreCase( name ) || f.name().equalsIgnoreCase( name ) ) {
          return f;
        }
      }
      return null;
    }

    /**
     * The engine's processor for this format, writing to {@code out} (as the engine's ReportUtil classes make them,
     * built here so the run can cancel it and check its clock as it lays the report out).
     */
    AbstractReportProcessor processor( MasterReport report, OutputStream out, HtmlPictures pictures ) throws Exception {
      switch ( this ) {
        case PDF:
          return new PageableReportProcessor( report, new PdfOutputProcessor( report.getConfiguration(), out, report.getResourceManager() ) );
        case XLSX:
        case XLS:
          FlowExcelOutputProcessor excel = new FlowExcelOutputProcessor( report.getConfiguration(), out, report.getResourceManager() );
          excel.setUseXlsxFormat( this == XLSX );
          return new FlowReportProcessor( report, excel );
        case CSV:
          StreamCSVOutputProcessor csv = new StreamCSVOutputProcessor( out );
          csv.setEncoding( "UTF-8" );
          return new StreamReportProcessor( report, csv );
        case RTF:
          return new StreamReportProcessor( report, new StreamRTFOutputProcessor( report.getConfiguration(), out, report.getResourceManager() ) );
        case HTML:
          StreamRepository repository = new StreamRepository( out );
          ContentLocation root = repository.getRoot();
          StreamHtmlOutputProcessor html = new StreamHtmlOutputProcessor( report.getConfiguration() );
          AllItemsHtmlPrinter printer = new AllItemsHtmlPrinter( report.getResourceManager() );
          printer.setContentWriter( root, new DefaultNameGenerator( root, "index", "html" ) );
          pictures.collect( printer );
          html.setPrinter( printer );
          return new StreamReportProcessor( report, html );
        case TXT:
          float cpi = number( report, "CharsPerInch", 10 );
          float lpi = number( report, "LinesPerInch", 6 );
          return new PageableReportProcessor( report, new PageableTextOutputProcessor( new TextFilePrinterDriver( out, cpi, lpi ), report.getConfiguration() ) );
        default:
          return new FlowReportProcessor( report, new XmlTableOutputProcessor( out,
            new XmlTableOutputProcessorMetaData( XmlTableOutputProcessorMetaData.PAGINATION_MANUAL ) ) );
      }
    }

    private static float number( MasterReport report, String key, float dflt ) {
      String v = report.getConfiguration().getConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.output.pageable.plaintext." + key );
      try {
        return v == null ? dflt : Float.parseFloat( v );
      } catch ( NumberFormatException e ) {
        return dflt;
      }
    }
  }

  /** The export's bytes, or the parameter panel ({parameters, notes}) when a parameter has no valid value. */
  record Result( byte[] bytes, ObjectNode parameters, boolean rowsCut ) {
    Result( byte[] bytes, ObjectNode parameters ) {
      this( bytes, parameters, false );
    }
  }

  private ReportExport() {
  }

  static Result export( byte[] prpt, JsonNode values, Format format, PreviewRun run ) throws Exception {
    MasterReport report = DocumentIO.parse( prpt );
    run.check();
    PreviewRules.check( report );
    Map<String, Object> current = new LinkedHashMap<>();
    ObjectNode panel = ParameterPreview.panel( report, null, values, current );
    run.check();
    for ( JsonNode p : panel.get( "parameters" ) ) {
      if ( p.has( "error" ) ) {
        return new Result( null, panel );
      }
    }
    PreviewCrosstabs crosstabs = new PreviewCrosstabs( true );
    boolean ownLimit = PreviewRules.confine( report, run, MAX_ROWS, DesignerFields.TIMEOUT_SECONDS, crosstabs );
    ReportPreview.parameters( report, current );
    ReportPreview.environment( report );
    report.getResourceManager().registerLoader( new PreviewImages( run ) ); // the report's own files only (DocumentIO)
    Guarded out = new Guarded( run );
    // CWBA-442: the HTML export is one file, with its pictures in it
    HtmlPictures pictures = new HtmlPictures();
    if ( format == Format.HTML ) {
      HtmlPictures.configure( report );
    }
    AbstractReportProcessor processor = format.processor( report, out, pictures );
    // review of #78: the run's clock stops the report itself (not just its next write: Excel writes once, at the end)
    run.onStop( processor::cancel );
    processor.addReportProgressListener( new Progress( run ) );
    try {
      processor.processReport();
      out.flush();
      run.check();
    } catch ( Exception e ) {
      run.check(); // a stopped run fails with whatever stopping it broke: say why it stopped
      crosstabs.check();
      throw e;
    } finally {
      processor.close();
    }
    // review of #78: say when a query was cut at the export's row limit (the file's totals then cover only those rows)
    byte[] bytes = out.bytes.toByteArray();
    if ( format == Format.HTML ) {
      // one character a byte, so the page keeps the encoding it was written in
      bytes = pictures.inline( new String( bytes, StandardCharsets.ISO_8859_1 ), maxBytes, run ).getBytes( StandardCharsets.ISO_8859_1 );
    }
    return new Result( bytes, null, ownLimit && processor.isQueryLimitReached() );
  }

  /** Checks the run (its clock, a stop) as the report is laid out, page by page or row by row. */
  private record Progress( PreviewRun run ) implements ReportProgressListener {
    @Override
    public void reportProcessingStarted( ReportProgressEvent e ) {
      run.check();
    }

    @Override
    public void reportProcessingUpdate( ReportProgressEvent e ) {
      run.check();
    }

    @Override
    public void reportProcessingFinished( ReportProgressEvent e ) {
      // checked after processing
    }
  }

  /** Checks the run on every write (its clock, a stop) and stops it past {@link #MAX_BYTES}. */
  private static final class Guarded extends OutputStream {
    final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final PreviewRun run;

    Guarded( PreviewRun run ) {
      this.run = run;
    }

    @Override
    public void write( int b ) throws IOException {
      write( new byte[] { (byte) b }, 0, 1 );
    }

    @Override
    public void write( byte[] b, int off, int len ) throws IOException {
      run.check();
      if ( bytes.size() + len > maxBytes ) {
        run.stop( PreviewRun.Reason.SIZE );
        run.check();
      }
      bytes.write( b, off, len );
    }
  }
}
