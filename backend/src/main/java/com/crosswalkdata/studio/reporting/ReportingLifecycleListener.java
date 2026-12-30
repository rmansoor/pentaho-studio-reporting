/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IPluginLifecycleListener;
import org.pentaho.platform.api.engine.PluginLifecycleException;
import org.pentaho.studio.common.ExtensionRegistrar;

import java.util.List;

/** Registers the .xtable extension with the repository when the plugin loads (see {@link ExtensionRegistrar}). */
public class ReportingLifecycleListener implements IPluginLifecycleListener {
  private static final Log LOG = LogFactory.getLog( ReportingLifecycleListener.class );
  static final ExtensionRegistrar EXTENSIONS = new ExtensionRegistrar( "Studio Reporting", List.of( "xtable" ) );

  @Override
  public void init() throws PluginLifecycleException {
    // nothing to do before beans are created
  }

  @Override
  public void loaded() throws PluginLifecycleException {
    // Never block server start; GET /system/status re-attempts on demand.
    LOG.warn( "Studio Reporting: " + EXTENSIONS.ensureRegistered() );
    com.crosswalkdata.studio.reporting.EngineDefaults.ensure(); // CWBA-1331
  }

  @Override
  public void unLoaded() throws PluginLifecycleException {
    // registrations are in-memory and disappear with the server
    com.crosswalkdata.studio.reporting.prd.PreviewPages.clearShared(); // CWBA-827: the print layout's kept reports
  }
}
