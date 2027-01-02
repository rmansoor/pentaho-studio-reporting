/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.rtf.RTFReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.studio.util.Json;

import java.io.OutputStream;
import java.util.List;
import java.util.Map;

/**
 * Writes a compiled report in one of the engine formats. Shared by interactive rendering
 * ({@link ReportRenderResource}) and scheduled runs, so both produce the same output (CWBA-88, CWBA-90).
 */
public final class ReportOutput {
  /** Engine formats, in menu order. */
  public static final List<String> FORMATS = List.of( "pdf", "xlsx", "rtf", "csv", "html", "prpt" );

  public static final Map<String, String> MIME = Map.of(
    "pdf", "application/pdf",
    "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "rtf", "application/rtf",
    "csv", "text/csv; charset=UTF-8",
    "html", "text/html; charset=UTF-8",
    "prpt", "application/zip" );

  private ReportOutput() {
  }

  /** Writes {@code report} as {@code format}; html is the whole report as one document. */
  public static void write( MasterReport report, String format, OutputStream out ) throws Exception {
    switch ( format ) {
      case "pdf":
        BrandReports.forPdf( report ); // CWBA-1493: the brand as the PDF's Creator (not for a .prpt)
        PdfReportUtil.createPDF( report, out );
        break;
      case "xlsx":
        ExcelReportUtil.createXLSX( report, out );
        break;
      case "rtf":
        RTFReportUtil.createRTF( report, out );
        break;
      case "csv":
        CSVReportUtil.createCSV( report, out, "UTF-8" );
        break;
      case "html":
        InlineHtml.stream( report, out );
        break;
      case "prpt":
        StudioPmdDataFactory.forBundle( report );
        BundleWriter.writeReportToZipStream( report, out );
        break;
      default:
        throw new Json.BadRequest( "Format must be one of " + String.join( ", ", FORMATS ) );
    }
  }
}
