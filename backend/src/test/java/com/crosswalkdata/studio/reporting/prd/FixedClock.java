/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportEnvironment;

import java.lang.reflect.Proxy;
import java.util.Calendar;
import java.util.Date;

/**
 * Renders a report at one fixed moment. A report's run date and time (=NOW() in the default title band, CWBA-827)
 * comes from the engine's "report.date", which a report takes from its environment's
 * {@code ::internal::report.date} when set. Tests that compare two renders, or a render with the date, use this so a
 * minute or a day that ends between them doesn't fail them.
 */
public final class FixedClock {
  /** The moment every fixed render runs at: on no test's real date, so a date baked in at save time would show. */
  public static final Date MOMENT;

  static {
    Calendar c = Calendar.getInstance();
    c.clear();
    c.set( 2031, Calendar.JULY, 4, 10, 15, 0 );
    MOMENT = c.getTime();
  }

  private static final String KEY = "::internal::report.date";

  private FixedClock() {
  }

  /** The report, set to run at {@link #MOMENT}; everything else in its environment is as it was. */
  public static MasterReport set( MasterReport r ) {
    ReportEnvironment base = r.getReportEnvironment();
    if ( base == null || Proxy.isProxyClass( base.getClass() ) ) {
      return r;
    }
    r.setReportEnvironment( (ReportEnvironment) Proxy.newProxyInstance( FixedClock.class.getClassLoader(), new Class<?>[] { ReportEnvironment.class },
      ( proxy, method, args ) -> {
        if ( "getEnvironmentProperty".equals( method.getName() ) && args != null && KEY.equals( args[ 0 ] ) ) {
          return MOMENT;
        }
        if ( "clone".equals( method.getName() ) ) {
          return proxy; // what it answers never changes
        }
        return method.invoke( base, args );
      } ) );
    return r;
  }

  /** {@link #MOMENT} as the title band shows the date. */
  public static String date() {
    return new java.text.SimpleDateFormat( ReportBands.DATE_FORMAT, java.util.Locale.getDefault() ).format( MOMENT );
  }
}
