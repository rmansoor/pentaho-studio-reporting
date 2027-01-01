/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer;

import java.io.OutputStream;
import org.pentaho.reporting.engine.classic.core.MasterReport;

/** For tests in other packages: the designer export's PDF processor (CWBA-1493). */
public final class ReportExportAccess {
  private ReportExportAccess() {
  }

  public static void pdfProcessor( MasterReport report, OutputStream out ) throws Exception {
    ReportExport.Format.PDF.processor( report, out, null );
  }
}
