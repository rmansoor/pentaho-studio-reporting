/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.pentaho.studio.util.Json;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** RD-0.2 (CWBA-224): edits in the designer document are saved into the .prpt and nothing else changes. */
class DocumentSaveTest {
  static final String CORE = "http://reporting.pentaho.org/namespaces/engine/attributes/core";
  static byte[] invoices;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    invoices = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Production Reports/Invoice Statements.prpt" ).toPath() );
  }

  static ObjectNode doc( byte[] prpt ) throws Exception {
    return DocumentReader.read( DocumentIO.parse( prpt ), Locale.US );
  }

  static ObjectNode find( JsonNode n, Predicate<JsonNode> p ) {
    if ( p.test( n ) ) return (ObjectNode) n;
    for ( String list : new String[] { "children", "subreports" } ) {
      for ( JsonNode c : n.path( list ) ) {
        ObjectNode f = find( c, p );
        if ( f != null ) return f;
      }
    }
    return null;
  }

  static ObjectNode byId( JsonNode doc, String id ) {
    return find( doc.get( "report" ), n -> id.equals( n.path( "id" ).asText() ) );
  }

  static List<String> diff( JsonNode a, JsonNode b ) {
    List<String> d = new ArrayList<>();
    RoundTripConformanceTest.diff( "", RoundTripConformanceTest.normalised( (ObjectNode) a ), RoundTripConformanceTest.normalised( (ObjectNode) b ), d );
    return d;
  }

  @Test
  void noChangesMeansNoSave() throws Exception {
    assertNull( DocumentSave.save( invoices, doc( invoices ) ) );
  }

  @Test
  void attributeStyleAndNameEditsAreSavedAndNothingElseChanges() throws Exception {
    ObjectNode edited = doc( invoices );
    ObjectNode label = find( edited.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) && n.at( "/attributes" ).has( CORE ) );
    String id = label.get( "id" ).asText();
    ( (ObjectNode) label.at( "/attributes" ).get( CORE ) ).put( "value", "Invoice (edited on the web)" );
    ObjectNode styles = (ObjectNode) label.get( "styles" );
    styles.put( "font-size", "18" );
    styles.put( "font-bold", "true" );
    label.put( "name", "editedLabel" );

    byte[] saved = DocumentSave.save( invoices, edited );
    assertNotNull( saved );
    ObjectNode reopened = doc( saved );
    ObjectNode l2 = byId( reopened, id );
    assertEquals( "Invoice (edited on the web)", l2.at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    assertEquals( "18", l2.at( "/styles/font-size" ).asText() );
    assertEquals( "true", l2.at( "/styles/font-bold" ).asText() );
    assertEquals( "editedLabel", l2.get( "name" ).asText() );
    assertEquals( List.of(), diff( edited, reopened ), "only the edits changed" );
  }

  @Test
  void removingAStyleAndEditingExpressions() throws Exception {
    byte[] income = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Financial Reports/Income Statement.prpt" ).toPath() );
    ObjectNode edited = doc( income );
    ObjectNode withExpr = find( edited.get( "report" ), n -> n.path( "styleExpressions" ).size() > 0 );
    String id = withExpr.get( "id" ).asText();
    String key = withExpr.get( "styleExpressions" ).fieldNames().next();
    ObjectNode expr = (ObjectNode) withExpr.get( "styleExpressions" ).get( key );
    ( (ObjectNode) expr.get( "properties" ) ).put( "formula", "=IF(1>0;\"#ff0000\";\"#0000ff\")" );
    // a new style expression on another element
    ObjectNode other = find( edited.get( "report" ), n -> "text-field".equals( n.path( "type" ).asText() ) && n.path( "styleExpressions" ).size() == 0 );
    String otherId = other.get( "id" ).asText();
    ObjectNode fx = ( (ObjectNode) other.get( "styleExpressions" ) ).putObject( "visible" );
    fx.put( "class", "org.pentaho.reporting.engine.classic.core.function.FormulaExpression" );
    fx.putObject( "properties" ).put( "formula", "=TRUE()" );
    // and remove one own style
    ObjectNode styled = find( edited.get( "report" ), n -> n.path( "styles" ).has( "font-size" ) && !n.path( "id" ).asText().equals( otherId ) );
    String styledId = styled.get( "id" ).asText();
    ( (ObjectNode) styled.get( "styles" ) ).remove( "font-size" );

    ObjectNode reopened = doc( DocumentSave.save( income, edited ) );
    assertEquals( "=IF(1>0;\"#ff0000\";\"#0000ff\")", byId( reopened, id ).at( "/styleExpressions/" + key + "/properties/formula" ).asText() );
    assertEquals( "=TRUE()", byId( reopened, otherId ).at( "/styleExpressions/visible/properties/formula" ).asText() );
    assertFalse( byId( reopened, styledId ).path( "styles" ).has( "font-size" ) );
    // a new expression reopens with the engine's defaults (active, dependencyLevel...) and named after its style key
    List<String> d = diff( edited, reopened );
    d.removeIf( x -> x.contains( "/styleExpressions/visible/" ) && x.contains( "(absent)" ) );
    assertEquals( List.of(), d, "only the edits changed" );
  }

  @Test
  void editsTheDesignerCantApplyYetAreRefused() throws Exception {
    // fixed structure: removing the report header from the report
    ObjectNode del = doc( invoices );
    ( (ArrayNode) del.at( "/report/children" ) ).remove( 1 );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, del ) );

    // the same element twice
    ObjectNode twice = doc( invoices );
    ObjectNode band2 = find( twice.get( "report" ), n -> n.path( "children" ).size() > 1 && "band".equals( n.path( "type" ).asText() ) );
    ( (ArrayNode) band2.get( "children" ) ).add( band2.get( "children" ).get( 0 ).deepCopy() );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, twice ) );

    // an unknown element type
    ObjectNode unknown = doc( invoices );
    ObjectNode b3 = find( unknown.get( "report" ), n -> "band".equals( n.path( "type" ).asText() ) );
    ( (ArrayNode) b3.get( "children" ) ).addObject().put( "id", "new:1" ).put( "type", "no-such-type" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, unknown ) );

    // a script expression
    ObjectNode script = doc( invoices );
    ObjectNode tf = find( script.get( "report" ), n -> "text-field".equals( n.path( "type" ).asText() ) );
    ObjectNode bsh = ( (ObjectNode) tf.get( "styleExpressions" ) ).putObject( "visible" );
    bsh.put( "class", "org.pentaho.reporting.engine.classic.core.function.BSHExpression" );
    bsh.putObject( "properties" ).put( "expression", "Runtime.getRuntime().exec(\"id\")" );
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, script ) );
    assertTrue( r.getMessage().contains( "scripts" ) );

    // a value of the wrong type
    ObjectNode bad = doc( invoices );
    ObjectNode l = find( bad.get( "report" ), n -> n.path( "styles" ).has( "font-size" ) );
    ( (ObjectNode) l.get( "styles" ) ).put( "font-size", "large" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, bad ) );

    // a structured value
    ObjectNode page = doc( invoices );
    ObjectNode attrs = (ObjectNode) page.at( "/report/attributes" ).get( CORE );
    if ( attrs != null && attrs.has( "page-definition" ) ) {
      attrs.put( "page-definition", "A4" );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, page ) );
    }

    // another designer version
    ObjectNode old = doc( invoices );
    old.put( "version", 0 );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, old ) );
  }

  /** RD-0.5 (CWBA-227): elements inserted, deleted and moved between bands are saved. */
  @Test
  void insertDeleteAndMoveInBands() throws Exception {
    ObjectNode edited = doc( invoices );
    List<ObjectNode> bandsWithKids = new ArrayList<>();
    collectBands( edited.get( "report" ), bandsWithKids );
    ObjectNode from = bandsWithKids.get( 0 );
    ObjectNode to = bandsWithKids.get( 1 );
    String fromId = from.get( "id" ).asText();
    String toId = to.get( "id" ).asText();
    int fromCount = from.get( "children" ).size();
    int toCount = to.get( "children" ).size();
    // move the first child of one band to the end of another
    JsonNode moved = from.get( "children" ).get( 0 );
    String movedType = moved.get( "type" ).asText();
    ( (ArrayNode) from.get( "children" ) ).remove( 0 );
    ( (ArrayNode) to.get( "children" ) ).add( moved );
    // delete the (new) first child of the first band
    String deletedType = from.get( "children" ).get( 0 ).get( "type" ).asText();
    ( (ArrayNode) from.get( "children" ) ).remove( 0 );
    // insert a new label with a value and a style
    ObjectNode label = ( (ArrayNode) from.get( "children" ) ).addObject();
    label.put( "id", "new:label-1" ).put( "type", "label" ).put( "name", "addedOnTheWeb" );
    label.putObject( "attributes" ).putObject( CORE ).put( "value", "Added on the web" );
    label.putObject( "styles" ).put( "font-size", "14" ).put( "x", "10" ).put( "y", "5" ).put( "min-width", "120" ).put( "min-height", "16" );
    label.putObject( "attributeExpressions" );
    label.putObject( "styleExpressions" );

    ObjectNode reopened = doc( DocumentSave.save( invoices, edited ) );
    ObjectNode f2 = byId( reopened, fromId );
    ObjectNode t2 = byId( reopened, toId );
    assertEquals( fromCount - 1, f2.get( "children" ).size(), "moved out one, deleted one, added one" );
    assertEquals( toCount + 1, t2.get( "children" ).size() );
    assertEquals( movedType, t2.get( "children" ).get( toCount ).get( "type" ).asText() );
    ObjectNode added = find( f2, n -> "addedOnTheWeb".equals( n.path( "name" ).asText() ) );
    assertNotNull( added, "the new label is saved" );
    assertEquals( "Added on the web", added.at( "/attributes" ).get( CORE ).get( "value" ).asText() );
    assertEquals( "14", added.at( "/styles/font-size" ).asText() );
    assertNotNull( deletedType );
  }

  static void collectBands( JsonNode n, List<ObjectNode> out ) {
    if ( "band".equals( n.path( "type" ).asText() ) && n.path( "children" ).size() >= 2 ) out.add( (ObjectNode) n );
    for ( JsonNode c : n.path( "children" ) ) collectBands( c, out );
  }

  /** Review of #34: only registered, unrestricted expression types are built; nothing named is loaded or initialised. */
  @Test
  void onlyRegisteredExpressionTypesAreBuiltAndNothingElseIsInitialised() throws Exception {
    for ( String cls : new String[] { ExpressionProbes.class.getName() + "$NotAnExpression",
      ExpressionProbes.class.getName() + "$UnregisteredExpression", "java.lang.ProcessBuilder" } ) {
      ObjectNode edited = doc( invoices );
      ObjectNode tf = find( edited.get( "report" ), n -> "text-field".equals( n.path( "type" ).asText() ) );
      ObjectNode x = ( (ObjectNode) tf.get( "styleExpressions" ) ).putObject( "visible" );
      x.put( "class", cls );
      x.putObject( "properties" );
      DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, edited ), cls );
      assertTrue( r.getMessage().contains( "isn't an expression type" ), r.getMessage() );
    }
    assertFalse( ExpressionProbes.notAnExpressionInitialised, "a named non-expression class was initialised" );
    assertFalse( ExpressionProbes.unregisteredInitialised, "an unregistered Expression subclass was initialised" );
  }

  /** A browser's JSON drops ".0" from whole numbers (612.0 becomes 612); that alone is no edit (live check, :8090). */
  @Test
  void numbersThatOnlyLostTheirFractionAreNotEdits() throws Exception {
    byte[] blank = BlankReport.create( "Live check" );
    ObjectNode doc = doc( blank );
    ObjectNode asBrowser = (ObjectNode) Json.MAPPER.readTree( Json.MAPPER.writeValueAsString( doc ).replaceAll( "(\\d)\\.0([,}\\]])", "$1$2" ) );
    assertNotEquals( doc, asBrowser, "the browser form differs textually" );
    assertNull( DocumentSave.save( blank, asBrowser ), "but it is the same document" );
    // and an edit next to such values still saves
    ObjectNode header = find( asBrowser.get( "report" ), n -> "report-header".equals( n.path( "type" ).asText() ) );
    header.put( "name", "edited" );
    assertNotNull( DocumentSave.save( blank, asBrowser ) );
  }
}
