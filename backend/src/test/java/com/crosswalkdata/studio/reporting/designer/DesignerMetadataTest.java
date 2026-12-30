/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-0.3 (CWBA-225): the designer's metadata comes from the engine's registries. */
class DesignerMetadataTest {
  static ObjectNode md;
  static long buildMs;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
    long t = System.nanoTime();
    md = DesignerMetadata.get( Locale.US );
    buildMs = ( System.nanoTime() - t ) / 1_000_000;
  }

  static Map<String, JsonNode> byName( String list ) {
    Map<String, JsonNode> m = new HashMap<>();
    md.get( list ).forEach( n -> m.put( n.get( "name" ).asText(), n ) );
    return m;
  }

  @Test
  void elementsWithTheirAttributesAndStyles() {
    Map<String, JsonNode> els = byName( "elements" );
    for ( String t : new String[] { "label", "text-field", "number-field", "date-field", "message", "content", "content-field",
      "rectangle", "ellipse", "horizontal-line", "vertical-line", "band", "sub-report", "resource-label", "relational-group",
      "page-header", "report-header", "itemband", "no-data-band", "watermark", "crosstab" } ) {
      assertTrue( els.containsKey( t ), "element type " + t );
    }
    JsonNode label = els.get( "label" );
    // the engine's own display names: English uses the type name, other locales translate it
    assertEquals( "label", label.get( "label" ).asText() );
    JsonNode de = null;
    for ( JsonNode n : DesignerMetadata.get( Locale.GERMAN ).get( "elements" ) ) {
      if ( "label".equals( n.get( "name" ).asText() ) ) de = n;
    }
    assertEquals( "Beschriftung", de.get( "label" ).asText(), "localised per locale" );
    assertFalse( label.get( "hidden" ).asBoolean() );
    boolean value = false;
    for ( JsonNode a : label.get( "attributes" ) ) {
      value |= "value".equals( a.get( "name" ).asText() ) && a.hasNonNull( "namespace" ) && a.hasNonNull( "type" );
    }
    assertTrue( value, "label has its core:value attribute" );
    assertTrue( label.get( "styles" ).size() > 30, "label declares its style keys" );
    assertTrue( els.get( "band" ).get( "container" ).asBoolean() );
    assertTrue( els.get( "itemband" ).get( "hidden" ).asBoolean(), "bands that aren't in the palette are flagged hidden" );
  }

  @Test
  void styleKeys() {
    Map<String, JsonNode> st = byName( "styles" );
    assertTrue( st.size() >= 95, "style keys: " + st.size() );
    for ( String k : new String[] { "font-size", "font-bold", "paint", "background-color", "padding-left", "border-bottom-width",
      "visible", "min-width", "x", "y" } ) {
      assertTrue( st.containsKey( k ), "style key " + k );
    }
    assertTrue( st.get( "font-size" ).get( "inheritable" ).asBoolean() );
  }

  @Test
  void expressionsAndFunctions() {
    Map<String, JsonNode> ex = new HashMap<>();
    md.get( "expressions" ).forEach( n -> ex.put( n.get( "class" ).asText().replaceAll( ".*\\.", "" ), n ) );
    JsonNode sum = ex.get( "ItemSumFunction" );
    assertNotNull( sum );
    assertTrue( sum.get( "function" ).asBoolean() );
    boolean field = false;
    for ( JsonNode p : sum.get( "properties" ) ) {
      field |= "field".equals( p.get( "name" ).asText() );
    }
    assertTrue( field, "ItemSumFunction's field property" );
    assertNotNull( ex.get( "FormulaExpression" ) );
    assertFalse( ex.get( "FormulaExpression" ).get( "function" ).asBoolean() );
    long visible = 0;
    for ( JsonNode n : md.get( "expressions" ) ) {
      visible += n.get( "hidden" ).asBoolean() || n.get( "deprecated" ).asBoolean() ? 0 : 1;
    }
    assertTrue( visible >= 40, "visible expressions: " + visible );
  }

  /** CWBA-441: the chart dialog shows what an option is when it isn't set, as the engine's own chart has it. */
  @Test
  void yesNoPropertiesSayWhatTheyAreByDefault() {
    var bar = new org.pentaho.plugin.jfreereport.reportcharts.BarChartExpression();
    Map<String, String> defaults = new HashMap<>();
    for ( JsonNode x : md.get( "expressions" ) ) {
      if ( bar.getClass().getName().equals( x.get( "class" ).asText() ) ) {
        x.get( "properties" ).forEach( p -> defaults.put( p.get( "name" ).asText(), p.path( "default" ).asText( null ) ) );
      }
      for ( JsonNode p : x.get( "properties" ) ) {
        assertTrue( !p.has( "default" ) || p.get( "type" ).asText().toLowerCase().endsWith( "boolean" ), p.toString() );
      }
    }
    assertEquals( String.valueOf( bar.isShowLegend() ), defaults.get( "showLegend" ) );
    assertEquals( "true", defaults.get( "drawLegendBorder" ) );
    assertEquals( String.valueOf( bar.isStacked() ), defaults.get( "stacked" ) );
    assertNull( defaults.get( "titleText" ) );
  }

  @Test
  void dataSources() {
    Map<String, JsonNode> ds = new HashMap<>();
    md.get( "dataSources" ).forEach( n -> ds.put( n.get( "class" ).asText().replaceAll( ".*\\.", "" ), n ) );
    assertTrue( ds.containsKey( "SQLReportDataFactory" ) );
    assertTrue( ds.containsKey( "TableDataFactory" ) );
    assertTrue( ds.get( "SQLReportDataFactory" ).hasNonNull( "label" ) );
    assertFalse( ds.get( "SQLReportDataFactory" ).get( "restricted" ).asBoolean() );
  }

  @Test
  void codeRunningTypesAreRestricted() {
    assertNotNull( DesignerMetadata.restriction( "org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory" ) );
    assertNotNull( DesignerMetadata.restriction( "org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory" ) );
    assertNotNull( DesignerMetadata.restriction( "org.pentaho.reporting.engine.classic.core.function.BSHExpression" ) );
    assertNull( DesignerMetadata.restriction( "org.pentaho.reporting.engine.classic.core.function.ItemSumFunction" ) );
    int restricted = 0;
    for ( com.fasterxml.jackson.databind.JsonNode n : md.get( "expressions" ) ) {
      if ( n.get( "restricted" ).asBoolean() ) {
        restricted++;
        assertTrue( n.hasNonNull( "restrictedReason" ) );
      }
    }
    assertTrue( restricted > 0, "script expressions are flagged" );
  }

  @Test
  void cachedAndFast() {
    long t = System.nanoTime();
    assertSame( md, DesignerMetadata.get( Locale.US ) );
    assertTrue( ( System.nanoTime() - t ) / 1_000_000 < 200, "warm under 200 ms" );
    System.out.println( "designer metadata: built in " + buildMs + " ms; " + md.get( "elements" ).size() + " elements, "
      + md.get( "styles" ).size() + " style keys, " + md.get( "expressions" ).size() + " expressions, "
      + md.get( "dataSources" ).size() + " data sources" );
  }
}
