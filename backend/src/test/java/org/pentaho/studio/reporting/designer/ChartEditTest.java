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

  static ObjectNode title( ObjectNode doc, String text ) {
    return props( chart( doc ) ).put( "titleText", text );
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
    title( ring, "New" );
    ObjectNode savedRing = DocumentSaveTest.doc( DocumentSave.save( titled, ring ) );
    assertEquals( P + "RingChartExpression", chart( savedRing ).get( "class" ).asText() );
    assertEquals( "{1} ({2})", props( chart( savedRing ) ).get( "pieLabelFormat" ).asText(), "the shared properties came along" );
    assertEquals( "New", props( chart( savedRing ) ).get( "titleText" ).asText() );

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

  /** Text values to try for each type a property may have. */
  static final java.util.Map<Class<?>, String[]> TRY = java.util.Map.of( String.class, new String[] { "Zz" }, String[].class, new String[] { "Zz" },
    boolean.class, new String[] { "true", "false" }, Boolean.class, new String[] { "true", "false" }, java.awt.Color.class, new String[] { "#123456" },
    java.awt.Font.class, new String[] { "Serif-bold-31" }, int.class, new String[] { "7" }, double.class, new String[] { "7.5" }, Double.class, new String[] { "7.5" },
    float.class, new String[] { "0.25" } );

  /**
   * The document gives every value of a chart once. With two names for one value, the browser's document, which isn't
   * read again after a save, would hold the old value under the second name, and the next save would bring it back.
   */
  @Test
  void noValueIsInTheDocumentTwice() throws Exception {
    java.util.Set<String> twice = new java.util.TreeSet<>();
    for ( var md : org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry.getInstance().getAllExpressionMetaDatas() ) {
      if ( md.isHidden() || !md.getExpressionType().getName().startsWith( P ) ) {
        continue;
      }
      for ( var d : new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility( md.create() ).getPropertyInfos() ) {
        if ( d.getWriteMethod() == null || "name".equals( d.getName() ) || ChartSources.secondName( md.getExpressionType(), d.getName() ) ) {
          continue;
        }
        for ( String value : TRY.getOrDefault( d.getPropertyType() == null ? Void.class : d.getPropertyType(), new String[ 0 ] ) ) {
          var x = (org.pentaho.reporting.engine.classic.core.function.Expression) md.create();
          JsonNode before = DocumentReader.read( x ).get( "properties" );
          new org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility( x ).setPropertyAsString( d.getName(), value );
          JsonNode after = DocumentReader.read( x ).get( "properties" );
          after.fieldNames().forEachRemaining( n -> {
            if ( !n.equals( d.getName() ) && !DocumentApplier.same( before.get( n ), after.get( n ) ) ) {
              twice.add( md.getExpressionType().getSimpleName() + ": " + d.getName() + " = " + n );
            }
          } );
        }
      }
    }
    assertEquals( java.util.Set.of(), twice );
  }

  /** A cleared property is the engine's default again, also where it can't be empty. */
  @Test
  void aClearedPropertyGoesBackToItsDefault() throws Exception {
    byte[] edited = save( pie, d -> title( d, "T" ).put( "showLegend", "false" ).put( "plotForegroundAlpha", "0.5" ) );
    ObjectNode doc = DocumentSaveTest.doc( edited );
    props( chart( doc ) ).remove( List.of( "titleText", "showLegend", "plotForegroundAlpha" ) );
    ObjectNode p = props( chart( DocumentSaveTest.doc( DocumentSave.save( edited, doc ) ) ) );
    assertFalse( p.has( "titleText" ) );
    ObjectNode defaults = DocumentReader.read( new org.pentaho.plugin.jfreereport.reportcharts.PieChartExpression() );
    for ( String name : new String[] { "showLegend", "plotForegroundAlpha" } ) {
      assertEquals( defaults.get( "properties" ).get( name ), p.get( name ), name );
    }
  }

  /** Lists go both ways as the engine's text; commas and quotes in an item survive. */
  @Test
  void itemsWithCommasAndQuotes() throws Exception {
    byte[] stored = sample( "Bar Line Chart" );
    String text = "\"Sales, net\",\"the \"\"best\"\"\",plain";
    ObjectNode saved = DocumentSaveTest.doc( save( stored, d -> props( collector( d, "primary" ) ).put( "seriesName", text ) ) );
    assertEquals( text, props( collector( saved, "primary" ) ).get( "seriesName" ).asText() );
    MasterReport r = DocumentIO.parse( DocumentSave.save( stored, saved ) == null ? stored : DocumentSave.save( stored, saved ) );
    String[][] names = { null };
    PreviewRules.walk( r, e -> {
      if ( e.getAttribute( CHARTING, "primary-dataset-expression" ) instanceof org.pentaho.plugin.jfreereport.reportcharts.collectors.CategorySetDataCollector c ) {
        names[ 0 ] = c.getSeriesName();
      }
    } );
    assertArrayEquals( new String[] { "Sales, net", "the \"best\"", "plain" }, names[ 0 ] );
  }

  /** A chart inside a sub-report is edited, saved in the parent's file, and drawn with its edit. */
  @Test
  void aChartInASubReportIsEditedAndDrawn() throws Exception {
    MasterReport parent = ReportPreviewTest.report( 1 );
    MasterReport p = DocumentIO.parse( pie );
    org.pentaho.reporting.engine.classic.core.SubReport sub = new org.pentaho.reporting.engine.classic.core.SubReport();
    sub.setDataFactory( p.getDataFactory().derive() );
    sub.setQuery( p.getQuery() );
    sub.setReportHeader( (org.pentaho.reporting.engine.classic.core.ReportHeader) p.getReportHeader().derive( true ) );
    parent.getReportFooter().addSubReport( sub );
    byte[] stored = DocumentWriter.write( parent );
    assertTrue( charts( DocumentSaveTest.doc( stored ) ).get( 0 ).get( "id" ).asText().contains( ".s0." ), "inside the sub-report" );
    byte[] saved = save( stored, d -> {
      title( d, "Edited in a sub-report" );
      props( collector( d, "primary" ) ).put( "resetGroup", "Edited" );
    } );
    assertNotEquals( image( stored ), image( saved ) );
    // and a Report Designer sample, whose sub-report charts need its database to draw
    byte[] summary = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    save( summary, d -> title( d, "Edited in a sub-report" ) );
  }

  @Test
  void theMetadataSaysWhatTheDialogNeeds() {
    java.util.Map<String, JsonNode> types = new java.util.HashMap<>();
    DesignerMetadata.get( Locale.US ).get( "expressions" ).forEach( x -> types.put( x.get( "class" ).asText(), x ) );
    assertEquals( "chart", types.get( P + "PieChartExpression" ).get( "chart" ).asText() );
    assertFalse( types.get( P + "PieChartExpression" ).get( "secondData" ).asBoolean() );
    assertTrue( types.get( P + "BarLineChartExpression" ).get( "secondData" ).asBoolean() );
    assertEquals( "data", types.get( P + "collectors.PieDataSetCollector" ).get( "chart" ).asText() );
    assertFalse( types.get( FunctionEditorTest.SUM ).has( "chart" ) );
    java.util.Map<String, JsonNode> bar = new java.util.HashMap<>();
    types.get( P + "BarChartExpression" ).get( "properties" ).forEach( x -> bar.put( x.get( "name" ).asText(), x ) );
    assertEquals( "color", bar.get( "backgroundColor" ).get( "format" ).asText() );
    assertEquals( "color", bar.get( "seriesColor" ).path( "format" ).asText() );
    assertEquals( "font", bar.get( "titleFont" ).get( "format" ).asText() );
    assertEquals( "font", bar.get( "rangeTitleFont" ).get( "format" ).asText() );
    assertTrue( bar.get( "legendLocation" ).get( "suggestions" ).toString().contains( "bottom" ) );
    assertTrue( bar.get( "drawBarOutline" ).get( "hidden" ).asBoolean(), "one name for each value" );
  }
}
