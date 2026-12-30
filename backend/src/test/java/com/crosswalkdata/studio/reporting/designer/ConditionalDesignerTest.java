/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.NumberFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-2.5 (CWBA-243): Quick report's conditional formatting on a designer report, through the web save. */
class ConditionalDesignerTest {
  static final String CORE = DocumentSaveTest.CORE;
  static DefaultTableModel data;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
    data = new DefaultTableModel( new Object[] { "NAME", "AMOUNT" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 0 ? String.class : BigDecimal.class;
      }
    };
    for ( Object[] r : new Object[][] { { "a", -5 }, { "b", 3 }, { "c", 10 }, { "d", 40 } } ) {
      data.addRow( new Object[] { r[ 0 ], new BigDecimal( r[ 1 ].toString() ) } );
    }
  }

  static byte[] report() throws Exception {
    MasterReport r = new MasterReport();
    r.setDataFactory( new TableDataFactory( "q", data ) );
    r.setQuery( "q" );
    NumberFieldElementFactory f = new NumberFieldElementFactory();
    f.setFieldname( "AMOUNT" );
    f.setFormatString( "#,##0" );
    f.setMinimumWidth( 120f );
    f.setMinimumHeight( 14f );
    r.getItemBand().addElement( f.createElement() );
    return DocumentWriter.write( r );
  }

  static ObjectNode rules( String... kinds ) {
    ObjectNode req = JsonNodeFactory.instance.objectNode().put( "field", "AMOUNT" ).put( "format", "#,##0" );
    ArrayNode rs = req.putArray( "rules" );
    for ( String k : kinds ) {
      switch ( k ) {
        case "value":
          rs.add( Json.parse( "{\"kind\":\"value\",\"op\":\"LT\",\"values\":[0],\"style\":{\"color\":\"#c62828\"}}" ) );
          break;
        case "rank":
          rs.add( Json.parse( "{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":1},\"style\":{\"bold\":true,\"background\":\"#fff3cd\"}}" ) );
          break;
        case "scale":
          rs.add( Json.parse( "{\"kind\":\"scale\",\"scale\":{\"low\":\"#fde0dc\",\"high\":\"#c8e6c9\"}}" ) );
          break;
        default:
          rs.add( Json.parse( "{\"kind\":\"icons\",\"icons\":\"arrows\"}" ) );
      }
    }
    return req;
  }

  /** The compiled rules applied as the web designer applies them: the element's expressions, the report's new functions. */
  static byte[] applied( byte[] stored, JsonNode compiled ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode el = (ObjectNode) PaletteInsertTest.details( doc ).get( "children" ).get( 0 );
    for ( Iterator<Map.Entry<String, JsonNode>> it = compiled.get( "styleExpressions" ).fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> e = it.next();
      ( (ObjectNode) el.get( "styleExpressions" ) ).set( e.getKey(), e.getValue() );
    }
    if ( compiled.at( "/attributeExpressions" ).has( CORE ) ) {
      ( (ObjectNode) el.get( "attributeExpressions" ) ).with( CORE ).set( "format-string", compiled.at( "/attributeExpressions" ).get( CORE ).get( "format-string" ) );
    }
    ArrayNode fns = (ArrayNode) ( (ObjectNode) doc.get( "report" ) ).withArray( "expressions" );
    compiled.get( "functions" ).forEach( fns::add );
    return DocumentSave.save( stored, doc );
  }

  static String html( byte[] prpt ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    r.setDataFactory( new TableDataFactory( "q", data ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( r, out );
    return out.toString( "UTF-8" );
  }

  /** Acceptance: value, top/bottom, scale and arrows give Quick report's results on a designer report. */
  @Test
  void allFourKindsOfRuleWorkInTheReport() throws Exception {
    byte[] stored = report();
    MasterReport parsed = DocumentIO.parse( stored );
    JsonNode compiled = DesignerConditional.compile( rules( "value", "rank", "scale", "icons" ), parsed );
    assertTrue( compiled.get( "styleExpressions" ).has( "paint" ) && compiled.get( "styleExpressions" ).has( "background-color" )
      && compiled.get( "styleExpressions" ).has( "font-bold" ), compiled.get( "styleExpressions" ).toString() );
    assertEquals( 2, compiled.get( "functions" ).size(), "the per-report min and max" );
    assertTrue( compiled.has( "note" ), "top/bottom cut-offs come from today's data" );
    byte[] saved = applied( stored, compiled );
    String html = html( saved );
    String lower = html.toLowerCase();
    // arrows: 40 is in the top third, -5 in the bottom third (and red), 10 and 3 in the middle (3 is (3+5)/45 < 1/3)
    assertTrue( html.contains( "▲ 40" ), "top third gets ▲" );
    assertTrue( html.contains( "▼ -5" ), "bottom third gets ▼ before the minus" );
    assertTrue( lower.contains( "#c62828" ), "the negative is red" );
    assertTrue( lower.contains( "#fff3cd" ), "the top value gets its background" );
    assertTrue( lower.contains( "#c8e6c9" ) || lower.contains( "#fde0dc" ), "the colour scale" );
    assertTrue( lower.contains( "bold" ), "the top value is bold" );
    // and reopened as Report Designer reads it: the functions and the expressions are there
    MasterReport reopened = DocumentIO.parse( saved );
    assertEquals( 2, reopened.getExpressions().size() );
    assertNotNull( reopened.getItemBand().getElement( 0 ).getAttributeExpression( CORE, "format-string" ) );
  }

  @Test
  void theReportsFunctionsKeepTheirRules() throws Exception {
    byte[] stored = applied( report(), DesignerConditional.compile( rules( "scale" ), DocumentIO.parse( report() ) ) );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ArrayNode fns = (ArrayNode) doc.get( "report" ).get( "expressions" );
    assertEquals( 2, fns.size() );
    // RD-5.2: removing or changing one saves (the function editor)
    ObjectNode removed = doc.deepCopy();
    ( (ArrayNode) removed.get( "report" ).get( "expressions" ) ).remove( 0 );
    assertEquals( 1, DocumentIO.parse( DocumentSave.save( stored, removed ) ).getExpressions().size() );
    ObjectNode changed = doc.deepCopy();
    ( (ObjectNode) changed.get( "report" ).get( "expressions" ).get( 0 ).get( "properties" ) ).put( "field", "NAME" );
    assertEquals( "NAME", new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility(
      DocumentIO.parse( DocumentSave.save( stored, changed ) ).getExpressions().getExpression( 0 ) ).getPropertyAsString( "field" ) );
    // a new one with a name taken, or a restricted type, is refused
    ObjectNode dup = doc.deepCopy();
    ( (ArrayNode) dup.get( "report" ).get( "expressions" ) ).add( fns.get( 0 ).deepCopy() );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, dup ) );
    ObjectNode script = doc.deepCopy();
    ( (ArrayNode) script.get( "report" ).get( "expressions" ) ).addObject().put( "class", "org.pentaho.reporting.engine.classic.extensions.legacy.BSHExpression" )
      .put( "name", "x" ).putObject( "properties" ).put( "expression", "System.exit(0)" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, script ) );
  }

  @Test
  void rulesThatCantBeCompiledAreRefused() throws Exception {
    MasterReport parsed = DocumentIO.parse( report() );
    ObjectNode bad = rules( "value" );
    ( (ObjectNode) bad.get( "rules" ).get( 0 ) ).put( "op", "LIKE" );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerConditional.compile( bad, parsed ) );
    ObjectNode badColour = rules( "value" );
    ( (ObjectNode) badColour.get( "rules" ).get( 0 ).get( "style" ) ).put( "color", "red;background:url(x)" );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerConditional.compile( badColour, parsed ) );
    ObjectNode many = rules( "value", "value", "value", "value", "value", "value", "value", "value", "value", "value", "value" );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerConditional.compile( many, parsed ) );
    // top/bottom without readable data
    MasterReport noData = DocumentIO.parse( BlankReport.create( "x" ) );
    assertThrows( DocumentApplier.Refused.class, () -> DesignerConditional.compile( rules( "rank" ), noData ) );
  }
}
