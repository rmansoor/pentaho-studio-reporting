/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.studio.util.Json;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Quick reports that use what a Quick report can do, on an in-memory database, for the conversion's tests (CWBA-262). */
public final class QuickReports {
  private static final String COLUMNS = "{\"id\":\"c\",\"column\":\"C\",\"caption\":\"Country\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"id\":\"p\",\"column\":\"P\",\"caption\":\"Line\",\"dataType\":\"STRING\",\"summary\":\"NONE\"},"
    + "{\"id\":\"s\",\"column\":\"S\",\"caption\":\"Sales\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\",\"format\":{\"category\":\"currency\",\"decimals\":2,\"currencySymbol\":\"$\"}},"
    + "{\"id\":\"q\",\"column\":\"Q\",\"caption\":\"Qty\",\"dataType\":\"NUMERIC\",\"summary\":\"AVERAGE\"}";
  private static final String QUERY = "\"exec\":{\"query\":{\"columns\":[{\"column\":\"T\"},{\"column\":\"C\"},{\"column\":\"P\"},{\"column\":\"S\"},{\"column\":\"Q\"}]}}";
  private static final String REGION = "{\"id\":\"g0\",\"column\":\"T\",\"caption\":\"Region\",\"showSummary\":true}";

  public static final Map<String, JsonNode> ALL = Map.of(
    "plain", Json.parse( "{\"kind\":\"report\",\"title\":\"Plain\",\"groups\":[],\"columns\":[" + COLUMNS + "]," + QUERY + ",\"options\":{\"template\":\"clean\",\"showGrandTotal\":true,\"showRowNumbers\":true}}" ),
    "grouped", Json.parse( "{\"kind\":\"report\",\"title\":\"Grouped\",\"groups\":[" + REGION.replace( "true}", "true,\"pageBreakBefore\":true,\"repeatHeader\":true,\"footerLabel\":\"All of {value}\"}" )
      + ",{\"id\":\"g1\",\"column\":\"C\",\"caption\":\"Country\",\"showSummary\":false,\"layout\":\"column\"}],"
      + "\"columns\":[" + COLUMNS.substring( COLUMNS.indexOf( "{\"id\":\"p\"" ) ) + "]," + QUERY + ",\"options\":{\"template\":\"corporate\",\"showGrandTotal\":true,\"subtitle\":\"By region\","
      + "\"page\":{\"size\":\"A4\",\"orientation\":\"landscape\",\"unit\":\"mm\",\"margins\":{\"top\":15,\"right\":10,\"bottom\":15,\"left\":10}},"
      + "\"bands\":{\"title\":true,\"header\":{\"left\":{\"token\":\"title\"},\"center\":{\"token\":\"none\"},\"right\":{\"token\":\"date\"},\"pages\":\"notFirst\"},"
      + "\"footer\":{\"left\":{\"token\":\"filters\"},\"center\":{\"token\":\"text\",\"text\":\"First: {field:C}\"},\"right\":{\"token\":\"page\"},\"pages\":\"all\"}}}}" ),
    "calculated", Json.parse( "{\"kind\":\"report\",\"title\":\"Calculated\",\"groups\":[" + REGION + "],\"columns\":["
      + COLUMNS.replace( "\"summary\":\"SUM\"", "\"summary\":\"SUM\",\"rules\":[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[300],\"style\":{\"color\":\"#c62828\",\"bold\":true}},"
        + "{\"kind\":\"scale\",\"scale\":{\"low\":\"#fde0dc\",\"high\":\"#c8e6c9\"}}]" )
      + calc( "unit", "Unit price", "{\"kind\":\"formula\",\"formula\":\"[S] / [Q]\"}" ) + calc( "share", "Share", "{\"kind\":\"pctGroup\",\"source\":\"S\",\"level\":0}" )
      + calc( "run", "Running", "{\"kind\":\"running\",\"source\":\"S\",\"level\":-1}" ) + calc( "diff", "Change", "{\"kind\":\"diffPrev\",\"source\":\"S\"}" )
      + "]," + QUERY + ",\"options\":{\"template\":\"compact\",\"showGrandTotal\":true}}" ),
    "ranked", Json.parse( "{\"kind\":\"report\",\"title\":\"Ranked\",\"groups\":[],\"columns\":["
      + COLUMNS.replace( "\"summary\":\"SUM\"", "\"summary\":\"SUM\",\"rules\":[{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":2},\"style\":{\"bold\":true}},{\"kind\":\"icons\",\"icons\":\"traffic\"}]" )
      + "]," + QUERY + ",\"options\":{\"template\":\"banded\",\"showGrandTotal\":false}}" ),
    "charts", Json.parse( "{\"kind\":\"report\",\"title\":\"Charts\",\"groups\":[" + REGION + "],\"columns\":[" + COLUMNS
      + ",{\"id\":\"t\",\"column\":\"S\",\"caption\":\"Trend\",\"dataType\":\"NUMERIC\",\"summary\":\"NONE\",\"sparkline\":{\"type\":\"line\"}}],"
      + "\"charts\":[{\"id\":\"c1\",\"type\":\"bar\",\"group\":0,\"band\":\"header\",\"category\":\"C\",\"measures\":[\"S\"],\"title\":\"Sales by country\"},"
      + "{\"id\":\"c2\",\"type\":\"pie\",\"group\":-1,\"band\":\"footer\",\"category\":\"P\",\"measures\":[\"S\"]},"
      + "{\"id\":\"c3\",\"type\":\"barLine\",\"group\":-1,\"band\":\"header\",\"category\":\"C\",\"measures\":[\"S\",\"Q\"],\"lineMeasure\":\"Q\"}],"
      + QUERY + ",\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" ),
    "links", Json.parse( "{\"kind\":\"report\",\"title\":\"Links\",\"groups\":[" + REGION.replace( "true}", "true,\"link\":{\"type\":\"url\",\"target\":\"https://example.com/region\",\"params\":[]}}" ) + "],\"columns\":["
      + COLUMNS.replace( "\"caption\":\"Country\",", "\"caption\":\"Country\",\"link\":{\"type\":\"url\",\"target\":\"https://example.com/detail\",\"params\":[{\"name\":\"c\",\"field\":\"C\"}]}," )
        .replace( "\"caption\":\"Line\",", "\"caption\":\"Line\",\"hideRepeated\":true," )
      + "]," + QUERY + ",\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}" ),
    "crosstab", Json.parse( "{\"kind\":\"report\",\"title\":\"Crosstab\",\"groups\":[],\"columns\":[" + COLUMNS + "],\"crosstab\":{\"rows\":[\"C\"],\"columns\":[\"P\"],\"measures\":[\"S\"],\"totals\":true},"
      + QUERY + ",\"options\":{\"template\":\"banded\",\"layout\":\"crosstab\",\"bands\":{\"title\":true}}}" ),
    "master-detail", Json.parse( "{\"kind\":\"report\",\"title\":\"Master-detail\",\"groups\":[" + REGION + "],\"columns\":[" + COLUMNS + "],"
      + "\"subreports\":[{\"id\":\"lines\",\"target\":\"/home/suzy/Lines.xtable\",\"group\":0,\"band\":\"footer\",\"params\":[{\"name\":\"f_region\",\"field\":\"T\"}]}],"
      + QUERY + ",\"options\":{\"template\":\"clean\",\"showGrandTotal\":false}}" ) );

  private static final JsonNode CHILD = Json.parse( "{\"kind\":\"report\",\"title\":\"Lines\",\"groups\":[],\"columns\":[" + COLUMNS + "],"
    + "\"filters\":[{\"id\":\"f_region\",\"column\":\"T\",\"op\":\"IN\",\"values\":[]}]," + QUERY + ",\"options\":{\"template\":\"compact\",\"showGrandTotal\":true}}" );

  private QuickReports() {
  }

  private static String calc( String name, String caption, String calc ) {
    return ",{\"id\":\"" + name + "\",\"column\":\"calc_" + name + "\",\"caption\":\"" + caption + "\",\"dataType\":\"NUMERIC\",\"summary\":\"NONE\",\"calc\":" + calc + "}";
  }

  public static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
    Class.forName( "org.hsqldb.jdbcDriver" );
    try ( Connection c = DriverManager.getConnection( "jdbc:hsqldb:mem:quick", "sa", "" ); Statement st = c.createStatement() ) {
      st.execute( "DROP TABLE SALES IF EXISTS" );
      st.execute( "CREATE TABLE SALES (T VARCHAR(20), C VARCHAR(20), P VARCHAR(20), S DOUBLE, Q DOUBLE)" );
      for ( Object[] r : ReportChartsTest.DATA ) {
        st.execute( "INSERT INTO SALES VALUES ('" + r[ 0 ] + "','" + r[ 1 ] + "','" + r[ 2 ] + "'," + r[ 3 ] + "," + r[ 4 ] + ")" );
      }
    }
  }

  /** The Quick report as the server runs it. */
  public static MasterReport report( String name ) throws Exception {
    JsonNode file = ALL.get( name );
    ZonedDateTime at = ZonedDateTime.parse( "2026-12-16T10:00:00Z" );
    MasterReport r = new MasterReport();
    r.setName( name );
    List<List<Object>> rows = java.util.Arrays.stream( ReportChartsTest.DATA ).map( java.util.Arrays::asList ).collect( java.util.stream.Collectors.toList() );
    ReportBands.Context ctx = new ReportBands.Context( at, "suzy", "No filters", null, null, () -> rows );
    ReportCompiler.layout( r, file, ctx );
    ReportSubreports.attach( r, file, ( def, query ) -> {
      MasterReport child = new MasterReport();
      ReportCompiler.layout( child, CHILD, new ReportBands.Context( at, "suzy", "", null, null ) );
      return new ReportSubreports.Child( child, query, "unused", Set.of( "f_region" ) );
    }, ( q, text ) -> { } );
    DriverConnectionProvider cp = new DriverConnectionProvider();
    cp.setDriver( "org.hsqldb.jdbcDriver" );
    cp.setUrl( "jdbc:hsqldb:mem:quick" );
    cp.setProperty( "user", "sa" );
    cp.setProperty( "password", "" );
    SQLReportDataFactory f = new SQLReportDataFactory( cp );
    f.setQuery( "default", "SELECT T, C, P, S, Q FROM SALES ORDER BY T, C, P", null, null );
    f.setQuery( "studio_sub_lines", "SELECT T, C, P, S, Q FROM SALES WHERE T = ${f_region} ORDER BY C, P", null, null );
    r.setDataFactory( f );
    r.setQuery( "default" );
    r.setQueryLimit( 7 );
    return r;
  }

  /** The same report as the conversion writes it. */
  public static byte[] prpt( String name ) throws Exception {
    return PrptExporter.write( report( name ), null, null );
  }
}
