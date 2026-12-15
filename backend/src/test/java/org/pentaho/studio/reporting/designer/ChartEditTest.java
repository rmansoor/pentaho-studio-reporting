package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** RD-8.1 (CWBA-263): a chart's type, properties and data collectors are edited, and nothing else in it changes. */
class ChartEditTest {
  static final String CHARTING = "http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0";
  static final String P = "org.pentaho.plugin.jfreereport.reportcharts.";
  static byte[] pie;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    pie = sample( "Pie" );
  }

  static byte[] sample( String name ) throws Exception {
    return Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Charts/" + name + ".prpt" ).toPath() );
  }

  static List<ObjectNode> charts( ObjectNode doc ) {
    return ReadOnlyFallbackTest.ofType( doc.get( "report" ), "legacy-chart", new ArrayList<>() );
  }

  /** The chart expression of the first chart. */
  static ObjectNode chart( ObjectNode doc ) {
    return (ObjectNode) charts( doc ).get( 0 ).get( "attributeExpressions" ).get( DocumentSaveTest.CORE ).get( "value" );
  }

  static ObjectNode collector( ObjectNode doc, String which ) {
    return (ObjectNode) charts( doc ).get( 0 ).get( "attributes" ).get( CHARTING ).get( which + "-dataset-expression" ).get( "$expression" );
  }

  static ObjectNode props( ObjectNode expression ) {
    return (ObjectNode) expression.get( "properties" );
  }

  /** The engine has two names for a chart's title, and the document shows both. */
  static ObjectNode title( ObjectNode doc, String text ) {
    return props( chart( doc ) ).put( "titleText", text ).put( "title", text );
  }

  static byte[] save( byte[] stored, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    edit.accept( doc );
    byte[] saved = DocumentSave.save( stored, doc );
    assertNotNull( saved, "the edit is a change" );
    assertEquals( List.of(), DocumentSaveTest.diff( doc, DocumentSaveTest.doc( saved ) ), "the edit, and only the edit, is saved" );
    return saved;
  }

  /** Acceptance: the 17 chart samples open, stay as they are when nothing changes, and take an edit to the chart and to its data. */
  @Test
  void everySampleRoundTripsWithAnEditToTheChartAndItsData() throws Exception {
    File[] samples = new File( DocumentReaderTest.CORPUS, "Charts" ).listFiles( ( d, n ) -> n.endsWith( ".prpt" ) );
    assertEquals( 17, samples.length );
    for ( File f : samples ) {
      byte[] stored = Files.readAllBytes( f.toPath() );
      ObjectNode doc = DocumentSaveTest.doc( stored );
      assertEquals( 1, charts( doc ).size(), f.getName() );
      assertFalse( charts( doc ).get( 0 ).has( "readOnly" ), f.getName() );
      assertNull( DocumentSave.save( stored, doc ), f.getName() + ": no changes, no save" );
      save( stored, d -> {
        title( d, "Edited on the web" ).put( "showLegend", "false" );
        props( collector( d, "primary" ) ).put( "resetGroup", "Edited" );
      } );
    }
  }

  @Test
  void bothCollectorsAndListsAreEdited() throws Exception {
    // a list reads back as the engine writes it, as one text; both forms are taken
    byte[] stored = sample( "Bar Line Chart" );
    byte[] text = save( stored, d -> props( collector( d, "secondary" ) ).put( "seriesName", "Target,Actual" ) );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    props( collector( doc, "secondary" ) ).putObject( "seriesName" ).put( "of", "java.lang.String" ).putArray( "$array" ).add( "Target" ).add( "Actual" );
    ObjectNode list = DocumentSaveTest.doc( DocumentSave.save( stored, doc ) );
    assertEquals( "Target,Actual", props( collector( list, "secondary" ) ).get( "seriesName" ).asText() );
    assertEquals( List.of(), DocumentSaveTest.diff( DocumentSaveTest.doc( text ), list ) );
    assertEquals( collector( DocumentSaveTest.doc( stored ), "primary" ), collector( list, "primary" ), "the other collector stays" );
  }

  /** Another type starts as the engine makes it and takes the properties given. */
  @Test
  void theChartAndCollectorTypesChange() throws Exception {
    byte[] titled = save( pie, d -> title( d, "Old" ) );
    ObjectNode ring = DocumentSaveTest.doc( titled );
    chart( ring ).put( "class", P + "RingChartExpression" );
    props( chart( ring ) ).put( "titleText", "New" ); // its other name, title, still says Old
    ObjectNode savedRing = DocumentSaveTest.doc( DocumentSave.save( titled, ring ) );
    assertEquals( P + "RingChartExpression", chart( savedRing ).get( "class" ).asText() );
    assertEquals( "{1} ({2})", props( chart( savedRing ) ).get( "pieLabelFormat" ).asText(), "the shared properties came along" );
    assertEquals( "New", props( chart( savedRing ) ).get( "titleText" ).asText(), "the edit wins over the old value" );

    ObjectNode doc = DocumentSaveTest.doc( pie );
    collector( doc, "primary" ).put( "class", P + "collectors.ValueDataSetCollector" );
    ObjectNode values = props( collector( doc, "primary" ) );
    values.removeAll();
    values.put( "valueColumn", "Sales" );
    ObjectNode saved = DocumentSaveTest.doc( DocumentSave.save( pie, doc ) );
    assertEquals( P + "collectors.ValueDataSetCollector", collector( saved, "primary" ).get( "class" ).asText() );
    assertEquals( "Sales", props( collector( saved, "primary" ) ).get( "valueColumn" ).asText() );
  }

  @Test
  void theEditedChartIsDrawn() throws Exception {
    byte[] titled = save( pie, d -> title( d, "Edited on the web" ) );
    String before = image( pie );
    assertEquals( before, image( pie ), "the same chart draws the same image" );
    assertNotEquals( before, image( titled ) );
    byte[] otherData = save( pie, d -> props( collector( d, "primary" ) ).put( "seriesColumn", "Sales" ) );
    assertNotEquals( before, image( otherData ) );
  }

  static String image( byte[] prpt ) throws Exception {
    String html = ReportPreviewTest.render( prpt, null, 0 ).get( "html" ).asText();
    int at = html.indexOf( "data:image" );
    assertTrue( at > 0, "the chart is an image in the page" );
    return html.substring( at, html.indexOf( '"', at ) );
  }

  static void refused( String why, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( pie );
    edit.accept( doc );
    String message = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( pie, doc ), why ).getMessage();
    assertTrue( message.contains( why ), message );
  }

  @Test
  void onlyChartsAndCollectorsWithTheExpressionRules() throws Exception {
    String sum = FunctionEditorTest.SUM;
    refused( "isn't a chart type", d -> chart( d ).put( "class", sum ).putObject( "properties" ) );
    refused( "isn't a chart's data collector", d -> collector( d, "primary" ).put( "class", sum ).putObject( "properties" ) );
    refused( "isn't an expression type", d -> chart( d ).put( "class", "java.io.File" ).putObject( "properties" ) );
    refused( "scripts", d -> collector( d, "primary" ).put( "class", "org.pentaho.reporting.engine.classic.core.modules.misc.bsf.BSFExpression" ).putObject( "properties" ) );
    refused( "comes from a data collector", d -> ( (ObjectNode) charts( d ).get( 0 ).get( "attributes" ).get( CHARTING ) ).put( "primary-dataset-expression", "text" ) );
    refused( "needs its chart type", d -> ( (ObjectNode) charts( d ).get( 0 ).get( "attributeExpressions" ).get( DocumentSaveTest.CORE ) ).remove( "value" ) );
    refused( "can't be set or changed on the web", d -> props( chart( d ) ).put( "postProcessingScript", "return chart;" ) );
    // the rules hold for the values a new type takes as well
    refused( "can't be set or changed on the web", d -> {
      chart( d ).put( "class", P + "RingChartExpression" );
      props( chart( d ) ).put( "postProcessingScript", "return chart;" );
    } );
    refused( "private network", d -> props( chart( d ) ).put( "backgroundImage", "http://127.0.0.1/x.png" ) );
    refused( "not allowed on the web", d -> props( chart( d ) ).put( "tooltipFormula", "=SINGLEVALUEQUERY(\"q\")" ) );
    refused( "has no property", d -> props( chart( d ) ).put( "noSuchThing", "x" ) );
    refused( "isn't true or false", d -> props( chart( d ) ).put( "showLegend", "maybe" ) );
  }

  /** Charts move and resize like any element; new ones wait for RD-8.2. */
  @Test
  void chartsMoveAndResizeButArentAddedYet() throws Exception {
    save( pie, d -> ( (ObjectNode) charts( d ).get( 0 ).get( "styles" ) ).put( "min-width", "300.0" ) );
    refused( "can't be added on the web yet", d -> {
      ObjectNode copy = charts( d ).get( 0 ).deepCopy();
      copy.put( "id", "new:c" );
      ( (ArrayNode) ReadOnlyFallbackTest.parentOf( d.get( "report" ), charts( d ).get( 0 ).get( "id" ).asText() ).get( "children" ) ).add( copy );
    } );
  }

  /** The layout applies edits to a copy of a cached report: the cached one must stay as stored. */
  @Test
  void editingACopyLeavesTheReportItCameFrom() throws Exception {
    MasterReport cached = DocumentIO.parse( pie );
    JsonNode stored = DocumentReader.read( cached, Locale.US );
    ObjectNode edited = stored.deepCopy();
    props( chart( edited ) ).put( "titleText", "Edited" );
    props( collector( edited, "primary" ) ).put( "resetGroup", "Edited" );
    assertTrue( DocumentApplier.apply( (MasterReport) cached.derive( true ), stored, edited ) > 0 );
    assertEquals( stored, DocumentReader.read( cached, Locale.US ) );
  }
}
