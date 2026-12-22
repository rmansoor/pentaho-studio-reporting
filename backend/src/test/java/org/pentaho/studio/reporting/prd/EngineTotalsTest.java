package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-522 phase 2: the engine's subtotals and grand total of averages and distinct counts come from the database,
 * through queries in the report's own data source, for at most {@link EngineTotals#GROUP_LIMIT} groups per level.
 */
class EngineTotalsTest {
  private static final String REPORT = "{\"kind\":\"report\",\"title\":\"Health\","
    + "\"groups\":[{\"id\":\"g0\",\"column\":\"REGION\",\"caption\":\"Region\",\"dataType\":\"STRING\",\"showSummary\":true},"
    + "{\"id\":\"g1\",\"column\":\"SEGMENT\",\"caption\":\"Segment\",\"dataType\":\"STRING\",\"showSummary\":true}],"
    + "\"columns\":[{\"column\":\"INDUSTRY\",\"caption\":\"Industry\",\"dataType\":\"STRING\",\"aggregation\":\"NONE\",\"summary\":\"NONE\"},"
    + "{\"column\":\"HEALTH\",\"caption\":\"Health\",\"dataType\":\"NUMERIC\",\"aggregation\":\"AVERAGE\",\"summary\":\"AVERAGE\"},"
    + "{\"column\":\"COUNTRY\",\"caption\":\"Countries\",\"dataType\":\"STRING\",\"aggregation\":\"COUNT_DISTINCT\",\"summary\":\"COUNT_DISTINCT\"},"
    + "{\"column\":\"MRR\",\"caption\":\"MRR\",\"dataType\":\"NUMERIC\",\"aggregation\":\"SUM\",\"summary\":\"SUM\"}],"
    + "\"options\":{\"template\":\"clean\",\"showGrandTotal\":true}}";
  private static final String BASE = "{\"domain\":\"saas.xmi\",\"model\":\"BV_ACCOUNTS\",\"distinct\":false,\"limit\":5000,"
    + "\"columns\":[{\"column\":\"REGION\",\"aggregation\":\"NONE\"}],"
    + "\"filters\":[{\"column\":\"STATUS\",\"op\":\"EQUAL\",\"values\":[\"Active\"],\"combine\":\"AND\"},"
    + "{\"column\":\"CHANNEL\",\"op\":\"IN\",\"values\":[\"Referral\"],\"combine\":\"AND\",\"param\":\"f_channel\"}],"
    + "\"sorts\":[{\"column\":\"REGION\",\"aggregation\":\"NONE\",\"dir\":\"ASC\"}]}";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** The queries register adds, by name, as the JSON the MQL is built from. */
  private static Map<String, JsonNode> registered( JsonNode file, JsonNode base ) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    EngineTotals.register( file, base, JsonNode::toString, ( name, q ) -> out.put( name, Json.parse( q ) ) );
    return out;
  }

  @Test
  void oneQueryPerLevelAndColumnOverTheSameRowsWithTheGroupsAsParameters() {
    Map<String, JsonNode> q = registered( Json.parse( REPORT ), Json.parse( BASE ) );
    assertEquals( List.of(
      "studio-total|report|HEALTH|AVERAGE", "studio-total|report|COUNTRY|COUNT_DISTINCT",
      "studio-total|studio_group_0|HEALTH|AVERAGE", "studio-total|studio_group_0|COUNTRY|COUNT_DISTINCT",
      "studio-total|studio_group_1|HEALTH|AVERAGE", "studio-total|studio_group_1|COUNTRY|COUNT_DISTINCT" ), new ArrayList<>( q.keySet() ) );
    JsonNode inner = q.get( "studio-total|studio_group_1|HEALTH|AVERAGE" );
    assertEquals( Json.parse( "[{\"column\":\"HEALTH\",\"aggregation\":\"AVERAGE\"}]" ), inner.get( "columns" ) );
    assertEquals( 0, inner.get( "sorts" ).size() );
    assertFalse( inner.has( "limit" ) );
    // the report's own filters and prompt, then one per group down to the level, named after the group's field
    JsonNode f = inner.get( "filters" );
    assertEquals( 4, f.size() );
    assertEquals( Json.parse( BASE ).get( "filters" ).get( 1 ), f.get( 1 ) );
    assertEquals( "REGION", f.get( 2 ).path( "param" ).asText() );
    assertEquals( "SEGMENT", f.get( 3 ).path( "param" ).asText() );
    assertEquals( "EQUAL", f.get( 3 ).path( "op" ).asText() );
    assertEquals( 2, q.get( "studio-total|report|HEALTH|AVERAGE" ).get( "filters" ).size() );
  }

  @Test
  void noneOverOtherRowsNorForGroupsThatCantBeParameters() {
    ObjectNode having = (ObjectNode) Json.parse( BASE );
    having.withArray( "filters" ).addObject().put( "column", "HEALTH" ).put( "op", "GT" ).put( "aggregation", "AVERAGE" )
      .putArray( "values" ).add( "50" );
    assertTrue( registered( Json.parse( REPORT ), having ).isEmpty() );
    ObjectNode dated = (ObjectNode) Json.parse( REPORT );
    ( (ObjectNode) dated.withArray( "groups" ).get( 1 ) ).put( "dataType", "DATE" );
    // the region level and the grand total still ask; the date level doesn't
    assertEquals( 4, registered( dated, Json.parse( BASE ) ).size() );
    assertTrue( registered( Json.parse( REPORT.replace( "\"summary\":\"AVERAGE\"", "\"summary\":\"MINIMUM\"" )
      .replace( "\"summary\":\"COUNT_DISTINCT\"", "\"summary\":\"NONE\"" ) ), Json.parse( BASE ) ).isEmpty() );
  }

  @Test
  void footersRunTheQueryForAtMostTheLimitOfGroups() {
    JsonNode file = Json.parse( REPORT );
    Map<String, JsonNode> q = registered( file, Json.parse( BASE ) );
    MasterReport r = new MasterReport();
    TableDataFactory df = new TableDataFactory();
    q.keySet().forEach( n -> df.addTable( n, new DefaultTableModel() ) );
    r.setDataFactory( df );
    ReportCompiler.layout( r, file );

    String groupFormula = formula( ( (org.pentaho.reporting.engine.classic.core.RelationalGroup) r.getGroup( 1 ) ).getFooter(), "HEALTH" );
    assertEquals( "=IF([studio_studio_group_1_instances] <= " + EngineTotals.GROUP_LIMIT
      + "; SINGLEVALUEQUERY(\"studio-total|studio_group_1|HEALTH|AVERAGE\"; \"HEALTH\"); \"\")", groupFormula );
    assertEquals( "=SINGLEVALUEQUERY(\"studio-total|report|COUNTRY|COUNT_DISTINCT\"; \"COUNTRY\")",
      formula( r.getReportFooter(), "COUNTRY" ) );
    List<String> names = new ArrayList<>();
    for ( Expression e : r.getExpressions().getExpressions() ) {
      names.add( e.getName() );
    }
    assertTrue( names.contains( "studio_studio_group_0_instances" ) );
    assertTrue( names.contains( "studio_studio_group_1_instances" ) );
    // the engine's own functions add nothing up for these columns; sums still do
    assertFalse( names.stream().anyMatch( n -> n.endsWith( "_HEALTH" ) && !n.contains( "instances" ) ) );
    assertTrue( names.contains( "studio_total_3_MRR" ) );
  }

  @Test
  void onlyAggregationsTheModelOffersSurviveMql() {
    assertTrue( EngineTotals.kept( null, "SUM", List.of() ) );
    assertTrue( EngineTotals.kept( "AVERAGE", "AVERAGE", null ) );
    assertTrue( EngineTotals.kept( "COUNT_DISTINCT", "NONE", List.of( "SUM", "COUNT_DISTINCT" ) ) );
    // read back as the bare field: its total would be a field value, so there is no totals query
    assertFalse( EngineTotals.kept( "COUNT_DISTINCT", "NONE", List.of() ) );
    assertFalse( EngineTotals.kept( "COUNT_DISTINCT", null, null ) );
    Map<String, JsonNode> q = new LinkedHashMap<>();
    EngineTotals.register( Json.parse( REPORT ), Json.parse( BASE ), m -> m.toString().contains( "COUNT_DISTINCT" ) ? null : m.toString(),
      ( name, m ) -> q.put( name, Json.parse( m ) ) );
    assertEquals( 3, q.size() );
    assertTrue( q.keySet().stream().allMatch( n -> n.endsWith( "|AVERAGE" ) ) );
  }

  @Test
  void withoutItsQueryAFooterStaysEmpty() {
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, Json.parse( REPORT ) );
    assertNull( formula( r.getReportFooter(), "HEALTH" ) );
  }

  /** The formula of the footer cell whose total query selects this column, or null. */
  private static String formula( Band band, String column ) {
    for ( ReportElement e : all( band ) ) {
      Object x = ( (Element) e ).getAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE );
      if ( x instanceof FormulaExpression && ( (FormulaExpression) x ).getFormula().contains( "; \"" + column + "\")" ) ) {
        return ( (FormulaExpression) x ).getFormula();
      }
    }
    return null;
  }

  private static List<ReportElement> all( Band band ) {
    List<ReportElement> out = new ArrayList<>();
    for ( int i = 0; i < band.getElementCount(); i++ ) {
      ReportElement e = band.getElement( i );
      out.add( e );
      if ( e instanceof Band ) {
        out.addAll( all( (Band) e ) );
      }
    }
    return out;
  }
}
