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
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.plaintext.PlainTextReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.rtf.RTFReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xml.XmlTableReportUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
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

    void write( MasterReport report, OutputStream out ) throws Exception {
      switch ( this ) {
        case PDF:
          PdfReportUtil.createPDF( report, out );
          break;
        case XLSX:
          ExcelReportUtil.createXLSX( report, out );
          break;
        case XLS:
          ExcelReportUtil.createXLS( report, out );
          break;
        case CSV:
          CSVReportUtil.createCSV( report, out, "UTF-8" );
          break;
        case RTF:
          RTFReportUtil.createRTF( report, out );
          break;
        case HTML:
          HtmlReportUtil.createStreamHTML( report, out );
          break;
        case TXT:
          PlainTextReportUtil.createPlainText( report, out );
          break;
        default:
          XmlTableReportUtil.createFlowXML( report, out );
      }
    }
  }

  /** The export's bytes, or the parameter panel ({parameters, notes}) when a parameter has no valid value. */
  record Result( byte[] bytes, ObjectNode parameters ) {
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
    PreviewRules.confine( report, run, MAX_ROWS, DesignerFields.TIMEOUT_SECONDS );
    ReportPreview.parameters( report, current );
    ReportPreview.environment( report );
    report.getResourceManager().registerLoader( new PreviewImages( run ) ); // the report's own files only (DocumentIO)
    Guarded out = new Guarded( run );
    format.write( report, out );
    run.check();
    return new Result( out.bytes.toByteArray(), null );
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
      if ( bytes.size() + len > MAX_BYTES ) {
        run.stop( PreviewRun.Reason.SIZE );
        run.check();
      }
      bytes.write( b, off, len );
    }
  }
}
