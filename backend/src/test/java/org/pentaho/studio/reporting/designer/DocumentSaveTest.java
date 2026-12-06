package org.pentaho.studio.reporting.designer;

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
    // structure: deleting a child
    ObjectNode del = doc( invoices );
    ObjectNode band = find( del.get( "report" ), n -> n.path( "children" ).size() > 1 && "band".equals( n.path( "type" ).asText() ) );
    ( (ArrayNode) band.get( "children" ) ).remove( 0 );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( invoices, del ) );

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
