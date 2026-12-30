/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;

import java.io.ByteArrayOutputStream;

/** A new, empty report for the web designer (RD-0.4, CWBA-226): what Report Designer's File > New makes. */
public final class BlankReport {
  private BlankReport() {
  }

  public static byte[] create( String title ) throws Exception {
    MasterReport report = new MasterReport();
    report.setName( title );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( report, out );
    return out.toByteArray();
  }
}
