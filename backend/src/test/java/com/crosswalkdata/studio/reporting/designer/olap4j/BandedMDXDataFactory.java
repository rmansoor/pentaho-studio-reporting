/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.olap4j;

import org.pentaho.reporting.engine.classic.core.TableDataFactory;

/** A stand-in for an olap4j MDX data source: its connection provider, found by the getter name. */
public class BandedMDXDataFactory extends TableDataFactory {
  private final DriverConnectionProvider provider;

  public BandedMDXDataFactory( DriverConnectionProvider provider ) {
    this.provider = provider;
  }

  public DriverConnectionProvider getConnectionProvider() {
    return provider;
  }
}
