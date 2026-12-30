/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** A Quick report as a .prpt that keeps its settings, made on another day for another user each time (CWBA-384). */
public final class QuickAgain {
  private static int day;

  private QuickAgain() {
  }

  public static byte[] make( JsonNode file ) throws Exception {
    return make( file, "SELECT T, C, P, S, Q FROM SALES ORDER BY T, C, P" );
  }

  public static byte[] make( JsonNode file, String sql ) throws Exception {
    MasterReport r = new MasterReport();
    r.setName( file.path( "title" ).asText() );
    r.setDataFactory( QuickReports.report( "plain" ).getDataFactory() );
    ( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory) r.getDataFactory() ).setQuery( "default", sql, null, null );
    r.setQuery( "default" );
    List<List<Object>> rows = Arrays.stream( ReportChartsTest.DATA ).map( Arrays::asList ).collect( Collectors.toList() );
    int n = ++day;
    ReportCompiler.layout( r, file, new ReportBands.Context( ZonedDateTime.parse( "2026-12-16T10:00:00Z" ).plusDays( n ), "user" + n, "Filters " + n, null, null, () -> rows ) );
    return PrptExporter.write( r, null, null, file );
  }

  /** One of {@link QuickReports}, sub-reports and all. */
  public static byte[] make( String name ) throws Exception {
    return PrptExporter.write( QuickReports.report( name ), null, null, QuickReports.ALL.get( name ) );
  }
}
