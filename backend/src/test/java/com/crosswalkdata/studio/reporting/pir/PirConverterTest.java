/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.pir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-174: .prpti -> .xtable. The bundles are built here in the shape of the CWBA-86 spike corpus (the Steel Wheels
 * PIR samples and the PIR plugin's fixtures), so no Pentaho sample files are copied into this repository.
 */
class PirConverterTest {
  static final Map<String, String> TYPES = Map.of( "BC_CUSTOMER_W_TER_TERRITORY", "STRING", "BC_PRODUCTS_PRODUCTVENDOR", "STRING",
    "BC_PRODUCTS_PRODUCTNAME", "STRING", "BC_ORDERDETAILS_TOTAL", "NUMERIC", "BC_PRODUCTS_PRODUCTLINE", "STRING",
    "BC_ORDERS_ORDERNUMBER", "NUMERIC", "BC_CUSTOMER_W_TER_CONTACT", "STRING", "BC_CUSTOMER_W_TER_CUSTOMERNUMBER", "NUMERIC",
    "BC_CUSTOMER_W_TER_STATE", "STRING", "BC_ORDERS_SHIPPEDDATE", "DATE" );

  /** Steel Wheels as the server lists it: domain "steel-wheels.xmi", models BV_ORDERS and BV_INVENTORY. */
  static final PirConverter.Models MODELS = new PirConverter.Models() {
    @Override
    public List<JsonNode> list() {
      List<JsonNode> out = new ArrayList<>();
      out.add( Json.parse( "{\"domain\":\"other\",\"model\":\"BV_ORDERS\",\"name\":\"Other orders\"}" ) );
      out.add( Json.parse( "{\"domain\":\"steel-wheels.xmi\",\"model\":\"BV_ORDERS\",\"name\":\"Orders\"}" ) );
      return out;
    }

    @Override
    public JsonNode model( String domain, String model ) {
      ObjectNode m = Json.MAPPER.createObjectNode().put( "name", "Orders" );
      ObjectNode cat = m.putArray( "categories" ).addObject().put( "id", "CAT" );
      ArrayNode cols = cat.putArray( "columns" );
      TYPES.forEach( ( id, t ) -> cols.addObject().put( "id", id ).put( "category", "CAT" ).put( "dataType", t ) );
      return m;
    }
  };

  static String esc( String s ) {
    return s.replace( "&", "&amp;" ).replace( "<", "&lt;" ).replace( ">", "&gt;" ).replace( "\"", "&quot;" );
  }

  /** A .prpti bundle: MQL (selections, constraints, orders, parameters), wizard fields/groups, parameters, layout. */
  static byte[] prpti( String domain, String params, String selections, String conditions, String orders, String fields, String groups,
                       String paramDefs, String title, String template ) throws Exception {
    String mql = "<mql><domain_type>relational</domain_type><domain_id>" + domain + "</domain_id><model_id>BV_ORDERS</model_id>"
      + "<options><disable_distinct>false</disable_distinct></options><parameters>" + params + "</parameters><selections>" + selections
      + "</selections><constraints>" + conditions + "</constraints><orders>" + orders + "</orders></mql>";
    String pmd = "<data:pmd-datasource xmlns:data=\"http://reporting.pentaho.org/namespaces/datasources/pmd\">"
      + "<data:config domain=\"" + domain + "\" xmi-file=\"pentaho2://x\"/><data:query-definitions><data:query name=\"default\">"
      + "<data:static-query>" + esc( mql ) + "</data:static-query></data:query></data:query-definitions></data:pmd-datasource>";
    String ws = "<wizard:wizard-specification xmlns:wizard=\"http://reporting.pentaho.org/namespaces/engine/classic/bundle/wizard-specification/1.0\">"
      + "<wizard:detail-fields>" + fields + "</wizard:detail-fields><wizard:group-definitions>" + groups + "</wizard:group-definitions>"
      + "<wizard:watermark-specification visible=\"true\"/></wizard:wizard-specification>";
    String dd = "<data-definition xmlns=\"http://reporting.pentaho.org/namespaces/engine/classic/bundle/data/1.0\"><parameter-definition>"
      + paramDefs + "</parameter-definition></data-definition>";
    String layout = "<layout xmlns=\"x\" xmlns:core=\"c\" xmlns:wizard=\"w\" wizard:template=\"" + template + "\"><report-header><message>"
      + "<core:value>" + esc( title ) + "</core:value></message></report-header><report-footer><message><core:value>x</core:value></message></report-footer></layout>";
    Map<String, String> files = new LinkedHashMap<>();
    files.put( "mimetype", "application/vnd.pentaho.interactive-report" );
    files.put( "datasources/pmd-ds.xml", pmd );
    files.put( "wizard-specification.xml", ws );
    files.put( "datadefinition.xml", dd );
    files.put( "layout.xml", layout );
    return zip( files );
  }

  static byte[] zip( Map<String, String> files ) throws Exception {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( b ) ) {
      for ( Map.Entry<String, String> e : files.entrySet() ) {
        z.putNextEntry( new ZipEntry( e.getKey() ) );
        z.write( e.getValue().getBytes( StandardCharsets.UTF_8 ) );
        z.closeEntry();
      }
    }
    return b.toByteArray();
  }

  static String sel( String col, String agg ) {
    return "<selection><table>CAT</table><column>" + col + "</column><aggregation>" + agg + "</aggregation></selection>";
  }

  static String cond( String op, String c ) {
    return "<constraint><operator>" + op + "</operator><condition><![CDATA[" + c + "]]></condition></constraint>";
  }

  static String field( String col, String name, String extra ) {
    return "<wizard:detail-field field=\"" + col + "\" display-name=\"" + name + "\" font-color=\"#464f57\" font-name=\"Arial\" " + extra + "/>";
  }

  static String listParam( String name, String label, boolean multi ) {
    return "<list-parameter name=\"" + name + "\" allow-multi-selection=\"" + multi + "\" mandatory=\"false\" type=\"[Ljava.lang.String;\">"
      + "<attribute namespace=\"core\" name=\"label\">" + label + "</attribute></list-parameter>";
  }

  /** The Vendor Sales Report sample: two groups, two prompts (EQUAL), a summed column, a title placeholder. */
  static byte[] vendorSales() throws Exception {
    return prpti( "steel-wheels",
      "<parameter defaultValue=\"&quot;APAC&quot;\" name=\"region\" type=\"STRING\"/><parameter defaultValue=\"&quot;Classic Cars&quot;\" name=\"Product Line\" type=\"STRING\"/>",
      sel( "BC_CUSTOMER_W_TER_TERRITORY", "NONE" ) + sel( "BC_PRODUCTS_PRODUCTVENDOR", "NONE" ) + sel( "BC_PRODUCTS_PRODUCTNAME", "NONE" )
        + sel( "BC_ORDERDETAILS_TOTAL", "SUM" ),
      cond( "AND", "AND(EQUALS([BC_CUSTOMER_W_TER_.BC_CUSTOMER_W_TER_TERRITORY];[param:region]);EQUALS([CAT_PRODUCTS.BC_PRODUCTS_PRODUCTLINE];[param:Product Line]))" ),
      "<order><direction>ASC</direction><view_id>V</view_id><column_id>BC_PRODUCTS_PRODUCTNAME</column_id></order>",
      field( "BC_PRODUCTS_PRODUCTNAME", "Product Name", "" )
        + field( "BC_ORDERDETAILS_TOTAL", "Sales", "aggregation-function=\"org.pentaho.reporting.engine.classic.core.function.ItemSumFunction\" data-format=\"$#,###\"" ),
      "<wizard:group-definition field=\"BC_CUSTOMER_W_TER_TERRITORY\" display-name=\"Territory\" group-type=\"RELATIONAL\"/>"
        + "<wizard:group-definition field=\"BC_PRODUCTS_PRODUCTVENDOR\" display-name=\"Product Vendor\" group-type=\"RELATIONAL\"/>",
      listParam( "region", "Region", true ) + listParam( "Product Line", "Product Line", false ),
      "Vendor Sales Report - $(Product Line)", "0_crystal_1_left_aligned.prpt" );
  }

  @Test
  void vendorSalesReport() throws Exception {
    PirConverter.Result r = new PirConverter( MODELS ).convert( "Vendor Sales.prpti", vendorSales() );
    ObjectNode s = r.spec;
    assertNotNull( s, r.notMapped.toString() );
    assertEquals( "steel-wheels.xmi", s.path( "domain" ).asText(), "matched by model id, preferring the same domain name" );
    assertEquals( "Vendor Sales Report - {prompt:f_Product_Line}", s.path( "title" ).asText() );
    assertEquals( 2, s.path( "groups" ).size() );
    JsonNode sales = s.path( "columns" ).get( 1 );
    assertEquals( "SUM", sales.path( "aggregation" ).asText() );
    assertEquals( "SUM", sales.path( "summary" ).asText() );
    assertEquals( "currency", sales.path( "format" ).path( "category" ).asText() );
    assertEquals( "ASC", s.path( "columns" ).get( 0 ).path( "sort" ).asText() );
    JsonNode f = s.path( "filters" );
    assertEquals( 2, f.size() );
    assertEquals( "f_region", f.get( 0 ).path( "id" ).asText() );
    assertEquals( "EQUAL", f.get( 0 ).path( "op" ).asText() );
    assertEquals( "APAC", f.get( 0 ).path( "values" ).get( 0 ).asText() );
    assertEquals( "Region", f.get( 0 ).path( "prompt" ).path( "label" ).asText() );
    assertFalse( f.get( 0 ).has( "_param" ), "internal keys are not saved" );
    assertEquals( "clean", s.path( "options" ).path( "template" ).asText() );
    assertTrue( s.path( "options" ).path( "bands" ).path( "title" ).asBoolean(), "the title band prints" );
    // the exec snapshot: groups first, filters as parameters
    JsonNode q = s.path( "exec" ).path( "query" );
    assertEquals( "BC_CUSTOMER_W_TER_TERRITORY", q.path( "columns" ).get( 0 ).path( "column" ).asText() );
    assertEquals( "f_region", q.path( "filters" ).get( 0 ).path( "param" ).asText() );
    assertEquals( 2, s.path( "exec" ).path( "params" ).size() );
    assertTrue( r.approximated.stream().anyMatch( x -> x.contains( "template" ) ) );
    assertTrue( r.notMapped.isEmpty(), r.notMapped.toString() );
  }

  @Test
  void paramsFixture() throws Exception {
    // PIR's params fixture: BEGINSWITH, AVERAGE >= (a filter on a total), IN with a multi default, a date >=
    byte[] b = prpti( "steel-wheels",
      "<parameter defaultValue=\"&quot;B&quot;\" name=\"BC_CUSTOMER_W_TER_CONTACT\" type=\"UNKNOWN\"/>"
        + "<parameter defaultValue=\"250\" name=\"BC_CUSTOMER_W_TER_CUSTOMERNUMBER\" type=\"NUMERIC\"/>"
        + "<parameter defaultValue=\"&quot;BC&quot;|&quot;CA&quot;|&quot;CT&quot;\" name=\"BC_CUSTOMER_W_TER_STATE\" type=\"STRING\"/>"
        + "<parameter defaultValue=\"&quot;2003-10-19&quot;\" name=\"BC_ORDERS_SHIPPEDDATE\" type=\"DATE\"/>",
      sel( "BC_CUSTOMER_W_TER_CONTACT", "NONE" ) + sel( "BC_CUSTOMER_W_TER_STATE", "NONE" ) + sel( "BC_ORDERS_SHIPPEDDATE", "NONE" ),
      cond( "AND", "BEGINSWITH([BC_CUSTOMER_W_TER_.BC_CUSTOMER_W_TER_CONTACT];[param:BC_CUSTOMER_W_TER_CONTACT])" )
        + cond( "AND", "[BC_CUSTOMER_W_TER_.BC_CUSTOMER_W_TER_CUSTOMERNUMBER.AVERAGE] >=[param:BC_CUSTOMER_W_TER_CUSTOMERNUMBER]" )
        + cond( "AND", "IN([BC_CUSTOMER_W_TER_.BC_CUSTOMER_W_TER_STATE];[param:BC_CUSTOMER_W_TER_STATE])" )
        + cond( "AND", "[CAT_ORDERS.BC_ORDERS_SHIPPEDDATE] >=[param:BC_ORDERS_SHIPPEDDATE]" ),
      "",
      field( "BC_CUSTOMER_W_TER_CONTACT", "Contact", "" ) + field( "BC_CUSTOMER_W_TER_STATE", "State", "" )
        + field( "BC_ORDERS_SHIPPEDDATE", "Shipped", "data-format=\"MM-dd-yyyy\"" ),
      "", listParam( "BC_CUSTOMER_W_TER_STATE", "State", true ), "", "pentaho.prpt" );
    PirConverter.Result r = new PirConverter( MODELS ).convert( "params.prpti", b );
    assertNotNull( r.spec, r.notMapped.toString() );
    JsonNode f = r.spec.path( "filters" );
    assertEquals( List.of( "BEGINS_WITH", "GTE", "IN", "GTE" ), List.of( f.get( 0 ).path( "op" ).asText(), f.get( 1 ).path( "op" ).asText(),
      f.get( 2 ).path( "op" ).asText(), f.get( 3 ).path( "op" ).asText() ) );
    assertEquals( "AVERAGE", f.get( 1 ).path( "aggregation" ).asText(), "a filter on a total (CWBA-175)" );
    assertEquals( "NUMERIC", f.get( 1 ).path( "dataType" ).asText() );
    assertEquals( "AVERAGE", r.spec.path( "exec" ).path( "query" ).path( "filters" ).get( 1 ).path( "aggregation" ).asText() );
    assertEquals( "[\"BC\",\"CA\",\"CT\"]", f.get( 2 ).path( "values" ).toString() );
    assertTrue( f.get( 2 ).path( "prompt" ).path( "multi" ).asBoolean() );
    assertEquals( "date", f.get( 3 ).path( "prompt" ).path( "control" ).asText() );
    assertEquals( "short", r.spec.path( "columns" ).get( 2 ).path( "format" ).path( "date" ).asText() );
    assertEquals( "params", r.spec.path( "title" ).asText(), "no title: the file name" );
    assertEquals( "corporate", r.spec.path( "options" ).path( "template" ).asText() );
    assertTrue( r.notMapped.isEmpty(), r.notMapped.toString() );
  }

  @Test
  void excludesOrAndWhatDoesNotMap() throws Exception {
    byte[] b = prpti( "", "",
      sel( "BC_PRODUCTS_PRODUCTLINE", "NONE" ) + sel( "BC_ORDERS_ORDERNUMBER", "COUNT_DISTINCT" ),
      cond( "AND", "steel-wheels" ) // PIR writes the domain id as an empty condition
        + cond( "AND", "NOT(IN([C.BC_PRODUCTS_PRODUCTLINE];\"Ships\";\"Trains\"))" )
        + cond( "OR", "[C.BC_ORDERS_ORDERNUMBER] > 10100" )
        + cond( "AND", "CONTAINS([C.BC_PRODUCTS_PRODUCTLINE.COUNT];\"x\")" )
        + cond( "AND", "SOMEFUNC([C.BC_PRODUCTS_PRODUCTLINE])" ),
      "",
      field( "BC_PRODUCTS_PRODUCTLINE", "Line", "underline=\"true\"" ) + field( "BC_ORDERS_ORDERNUMBER", "# Orders", "data-format=\"#\"" ),
      "<wizard:group-definition field=\"BC_PRODUCTS_PRODUCTLINE\" display-name=\"Line\" group-type=\"CROSSTAB_COLUMN\"/>",
      "", "Lines", "1_jade_6_dashboard_grid.prpt" );
    PirConverter.Result r = new PirConverter( MODELS ).convert( "x.prpti", b );
    assertNotNull( r.spec );
    assertEquals( "other", r.spec.path( "domain" ).asText(), "no domain name: the first model with that id" );
    JsonNode f = r.spec.path( "filters" );
    assertEquals( 2, f.size(), f.toString() );
    assertEquals( "NOT_IN", f.get( 0 ).path( "op" ).asText() );
    assertEquals( "[\"Ships\",\"Trains\"]", f.get( 0 ).path( "values" ).toString() );
    assertFalse( f.get( 0 ).has( "prompt" ), "literal values: a plain filter" );
    assertEquals( "GT", f.get( 1 ).path( "op" ).asText() );
    assertEquals( "OR", f.get( 1 ).path( "combine" ).asText() );
    assertEquals( "10100", f.get( 1 ).path( "values" ).get( 0 ).asText() );
    assertEquals( "COUNT_DISTINCT", r.spec.path( "columns" ).get( 1 ).path( "aggregation" ).asText() );
    String not = String.join( "\n", r.notMapped );
    assertTrue( not.contains( "COUNT of BC_PRODUCTS_PRODUCTLINE with operator CONTAINS" ), not );
    assertTrue( not.contains( "SOMEFUNC" ), not );
    assertTrue( not.contains( "CROSSTAB_COLUMN group" ), not );
    assertTrue( not.contains( "underline" ), not );
    assertEquals( "banded", r.spec.path( "options" ).path( "template" ).asText() );
  }

  @Test
  void olderBundlesWithoutStaticQuery() throws Exception {
    // older PIR bundles (e.g. the Product Line Sales sample) put the MQL straight in <data:query name="default">
    java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( vendorSales() ) );
    Map<String, String> files = new LinkedHashMap<>();
    for ( java.util.zip.ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
      files.put( e.getName(), new String( in.readAllBytes(), StandardCharsets.UTF_8 ) );
    }
    files.put( "datasources/pmd-ds.xml", files.get( "datasources/pmd-ds.xml" )
      .replace( "<data:query-definitions>", "" ).replace( "</data:query-definitions>", "" )
      .replace( "<data:static-query>", "" ).replace( "</data:static-query>", "" ) );
    PirConverter.Result r = new PirConverter( MODELS ).convert( "old.prpti", zip( files ) );
    assertNotNull( r.spec, r.notMapped.toString() );
    assertEquals( 2, r.spec.path( "filters" ).size() );
    // and with an XML declaration before the MQL (the params fixture)
    files.put( "datasources/pmd-ds.xml", files.get( "datasources/pmd-ds.xml" ).replace( "&lt;mql&gt;", "&lt;?xml version=&quot;1.0&quot;?&gt;&lt;mql&gt;" ) );
    assertNotNull( new PirConverter( MODELS ).convert( "decl.prpti", zip( files ) ).spec );
  }

  @Test
  void notAPirReport() throws Exception {
    PirConverter.Result r = new PirConverter( MODELS ).convert( "a.prpti", zip( Map.of( "layout.xml", "<layout/>" ) ) );
    assertNull( r.spec );
    assertTrue( r.notMapped.get( 0 ).contains( "not a PIR report" ) );
    r = new PirConverter( MODELS ).convert( "b.prpti", "not a zip".getBytes( StandardCharsets.UTF_8 ) );
    assertNull( r.spec );
    PirConverter.Models none = new PirConverter.Models() {
      @Override
      public List<JsonNode> list() {
        return List.of();
      }

      @Override
      public JsonNode model( String d, String m ) {
        throw new AssertionError();
      }
    };
    r = new PirConverter( none ).convert( "v.prpti", vendorSales() );
    assertNull( r.spec );
    assertTrue( r.notMapped.get( 0 ).contains( "is not on this server" ), r.notMapped.toString() );
  }

  @Test
  void rejectsDoctypes() {
    assertThrows( Exception.class, () -> PirConverter.xml( "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>".getBytes( StandardCharsets.UTF_8 ) ) );
  }
}
