/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.reporting;

import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * Tests only: the server's check before a report runs a PDI transformation, without a running platform. These tests
 * have no Pentaho session, authorization policy or solution folder, so the check's own test hooks stand in for them:
 * whether the signed-in user has Administer Security, and no allow list. The check itself is unchanged.
 */
public final class PdiReportSourcesCaller {
  private static final Supplier<Boolean> CALLER = PdiReportSources.callerIsAdministrator;
  private static final Supplier<Path> ALLOW_LIST = PdiReportSources.allowListFile;

  private PdiReportSourcesCaller() {
  }

  public static void administers( Supplier<Boolean> answer ) {
    PdiReportSources.callerIsAdministrator = answer;
    PdiReportSources.allowListFile = () -> null;
  }

  public static void reset() {
    PdiReportSources.callerIsAdministrator = CALLER;
    PdiReportSources.allowListFile = ALLOW_LIST;
  }
}
