/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer.olap4j;

import java.util.LinkedHashMap;
import java.util.Map;

/** A stand-in for olap4j's DriverConnectionProvider (that extension isn't on this module's classpath). */
public class DriverConnectionProvider {
  private String url;
  private String driver;
  private final Map<String, String> props = new LinkedHashMap<>();

  public String getUrl() {
    return url;
  }

  public void setUrl( String url ) {
    this.url = url;
  }

  public String getDriver() {
    return driver;
  }

  public String[] getPropertyNames() {
    return props.keySet().toArray( new String[ 0 ] );
  }

  public String getProperty( String k ) {
    return props.get( k );
  }
}
