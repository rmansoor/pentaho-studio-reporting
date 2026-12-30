/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** RD-5.2 (CWBA-255): report functions added, edited, renamed, reordered and removed, saved and read back. */
class FunctionEditorTest {
  static final String SUM = "org.pentaho.reporting.engine.classic.core.function.ItemSumFunction";
  static final String TOTAL = "org.pentaho.reporting.engine.classic.core.function.TotalGroupSumFunction";
  static final String FORMULA = "org.pentaho.reporting.engine.classic.core.function.FormulaExpression";
  static byte[] withFunctions;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    byte[] blank = BlankReport.create( "Functions" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode fx = doc.get( "report" ).withArray( "expressions" );
    fx.add( fn( "Sum", SUM, "field", "AMOUNT" ) );
    fx.add( fn( "GroupTotal", TOTAL, "field", "AMOUNT" ) );
    fx.add( fn( "Double", FORMULA, "formula", "=[AMOUNT] * 2" ) );
    withFunctions = DocumentSave.save( blank, doc );
  }

  /** A new function: its type, name and text properties (name, value pairs). */
  static ObjectNode fn( String name, String cls, String... props ) {
    ObjectNode n = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    n.put( "class", cls ).put( "name", name );
    ObjectNode p = n.putObject( "properties" );
    for ( int i = 0; i + 1 < props.length; i += 2 ) {
      p.put( props[ i ], props[ i + 1 ] );
    }
    return n;
  }

  /** The property object's parent: the function. */
  static ObjectNode named( JsonNode doc, String name ) {
    for ( JsonNode f : doc.get( "report" ).get( "expressions" ) ) {
      if ( name.equals( f.path( "name" ).asText() ) ) {
        return (ObjectNode) f;
      }
    }
    return null;
  }

  static java.util.List<String> names( MasterReport r ) {
    java.util.List<String> out = new java.util.ArrayList<>();
    for ( Expression x : r.getExpressions().getExpressions() ) {
      out.add( x.getName() );
    }
    return out;
  }

  @Test
  void eachFunctionHasAnIdAndTheMetadataItsProperties() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( withFunctions );
    assertEquals( java.util.List.of( "f0", "f1", "f2" ), java.util.stream.StreamSupport.stream( doc.get( "report" ).get( "expressions" ).spliterator(), false )
      .map( f -> f.get( "id" ).asText() ).toList() );
    long visible = 0;
    JsonNode sum = null;
    for ( JsonNode x : DesignerMetadata.get( Locale.US ).get( "expressions" ) ) {
      if ( !x.path( "hidden" ).asBoolean() ) {
        visible++;
      }
      if ( SUM.equals( x.path( "class" ).asText() ) ) {
        sum = x;
      }
    }
    assertTrue( visible > 40, "the engine's visible expression types: " + visible );
    assertNotNull( sum );
    JsonNode props = sum.get( "properties" );
    assertTrue( props.toString().contains( "\"name\":\"field\"" ) && props.toString().contains( "\"name\":\"group\"" ), props.toString() );
  }

  @Test
  void editRenameReorderRemoveAndAdd() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( withFunctions );
    ArrayNode fx = (ArrayNode) doc.get( "report" ).get( "expressions" );
    ObjectNode sum = named( doc, "Sum" );
    ObjectNode dbl = named( doc, "Double" );
    ( (ObjectNode) sum.get( "properties" ) ).put( "group", "Customer" ).put( "field", "PRICE" );
    sum.put( "name", "LineSum" );
    ( (ObjectNode) dbl.get( "properties" ) ).put( "formula", "=[AMOUNT] * 3" );
    ArrayNode next = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
    next.add( dbl );   // moved first
    next.add( sum );   // GroupTotal removed
    next.add( fn( "Count", "org.pentaho.reporting.engine.classic.core.function.ItemCountFunction", "group", "Customer" ) );
    doc.with( "report" ).set( "expressions", next );
    byte[] saved = DocumentSave.save( withFunctions, doc );
    MasterReport r = DocumentIO.parse( saved );
    assertEquals( java.util.List.of( "Double", "LineSum", "Count" ), names( r ) );
    ItemSumFunction s = (ItemSumFunction) r.getExpressions().getExpression( 1 );
    assertEquals( "PRICE", s.getField() );
    assertEquals( "Customer", s.getGroup() );
    assertEquals( "=[AMOUNT] * 3", ( (org.pentaho.reporting.engine.classic.core.function.FormulaExpression) r.getExpressions().getExpression( 0 ) ).getFormula() );
    assertEquals( "Customer", new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility( r.getExpressions().getExpression( 2 ) ).getPropertyAsString( "group" ) );
  }

  @Test
  void whatCantBeDoneIsRefused() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( withFunctions );
    named( doc, "Sum" ).put( "class", TOTAL );
    assertTrue( refused( doc ).contains( "can't change its type" ) );

    doc = DocumentSaveTest.doc( withFunctions );
    named( doc, "Sum" ).put( "name", "Double" );
    assertTrue( refused( doc ).contains( "two functions are named Double" ) );

    doc = DocumentSaveTest.doc( withFunctions );
    ( (ObjectNode) named( doc, "Double" ).get( "properties" ) ).put( "formula", "=SINGLEVALUEQUERY(\"q\")" );
    assertFalse( refused( doc ).isEmpty(), "a formula that runs a query is refused" );

    doc = DocumentSaveTest.doc( withFunctions );
    named( doc, "Sum" ).put( "id", "f9" );
    assertTrue( refused( doc ).contains( "isn't in the stored report" ) );

    doc = DocumentSaveTest.doc( withFunctions );
    doc.with( "report" ).withArray( "expressions" ).add( fn( "", SUM ) );
    assertTrue( refused( doc ).contains( "needs a name" ) );
  }

  @Test
  void unchangedFunctionsStayAsTheyAre() throws Exception {
    assertNull( DocumentSave.save( withFunctions, DocumentSaveTest.doc( withFunctions ) ), "nothing changed, nothing to save" );
    ObjectNode doc = DocumentSaveTest.doc( withFunctions );
    doc.with( "report" ).put( "name", "Renamed report" );
    byte[] saved = DocumentSave.save( withFunctions, doc );
    assertEquals( DocumentSaveTest.doc( withFunctions ).get( "report" ).get( "expressions" ), DocumentSaveTest.doc( saved ).get( "report" ).get( "expressions" ) );
  }

  private static String refused( ObjectNode edited ) {
    try {
      DocumentSave.save( withFunctions, edited );
      return fail( "saved" );
    } catch ( DocumentApplier.Refused r ) {
      return r.getMessage();
    } catch ( Exception e ) {
      return fail( e );
    }
  }
}
