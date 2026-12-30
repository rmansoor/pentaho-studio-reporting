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

  @Test
  void chartsMoveAndResize() throws Exception {
    save( pie, d -> ( (ObjectNode) charts( d ).get( 0 ).get( "styles" ) ).put( "min-width", "300.0" ) );
  }

  /** A report with the columns the web test's new charts read (charts.test.ts). */
  static byte[] withData() throws Exception {
    MasterReport r = new MasterReport();
    r.setDataFactory( new org.pentaho.reporting.engine.classic.core.TableDataFactory( "q", new javax.swing.table.DefaultTableModel( new Object[][] {
      { "Cars", 2025, java.sql.Date.valueOf( "2025-03-01" ), 120.5, 80.0, 12 }, { "Planes", 2025, java.sql.Date.valueOf( "2025-03-04" ), 60.0, 45.5, 5 },
      { "Ships", 2025, java.sql.Date.valueOf( "2025-03-09" ), 30.25, 20.0, 8 } }, new String[] { "LINE", "YEAR", "DAY", "SALES", "COST", "QTY" } ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return getValueAt( 0, c ).getClass();
      }
    } ) );
    r.setQuery( "q" );
    return DocumentWriter.write( r );
  }

  static ObjectNode reportHeader( ObjectNode doc ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> "report-header".equals( n.path( "type" ).asText() ) );
  }

  static byte[] add( byte[] stored, JsonNode chart ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    reportHeader( doc ).withArray( "children" ).add( chart );
    return DocumentSave.save( stored, doc );
  }

  /**
   * RD-8.2's acceptance: each type is created from scratch and previews. The charts are the ones the web designer makes
   * for a report with these columns: its own test writes and checks the file.
   */
  @Test
  void everyTypeIsAddedAndDrawsItsData() throws Exception {
    JsonNode added = org.pentaho.studio.util.Json.MAPPER.readTree( new File( "src/test/resources/new-charts.json" ) );
    java.util.Set<String> types = new java.util.TreeSet<>();
    byte[] stored = withData();
    for ( JsonNode chart : added ) {
      String cls = chart.at( "/attributeExpressions" ).get( DocumentSaveTest.CORE ).get( "value" ).get( "class" ).asText();
      types.add( cls );
      byte[] saved = add( stored, chart );
      assertEquals( cls, chart( DocumentSaveTest.doc( saved ) ).get( "class" ).asText() );
      // its data is drawn, not only its axes: the marks are the only colours once the legend is off
      byte[] plain = save( saved, d -> props( chart( d ) ).put( "showLegend", "false" ).put( "titleText", "" ) );
      if ( cls.endsWith( "ThermometerChartExpression" ) ) {
        ObjectNode other = DocumentSaveTest.doc( plain );
        props( collector( other, "primary" ) ).put( "valueColumn", "COST" );
        assertNotEquals( image( DocumentSave.save( plain, other ) ), image( plain ), "a thermometer shows its value" );
      } else {
        int marks = coloured( image( plain ) );
        assertTrue( marks > 40, chart.get( "id" ) + " draws its data: " + marks + " coloured pixels" );
      }
    }
    java.util.Set<String> offered = new java.util.TreeSet<>();
    DesignerMetadata.get( Locale.US ).get( "expressions" ).forEach( x -> {
      if ( "chart".equals( x.path( "chart" ).asText() ) && !x.path( "hidden" ).asBoolean() && !x.path( "deprecated" ).asBoolean() ) {
        offered.add( x.get( "class" ).asText() );
      }
    } );
    assertEquals( offered, types, "every type the dialog offers" );
    assertEquals( 17, types.size() );
  }

  static int coloured( String dataUri ) throws Exception {
    java.awt.image.BufferedImage i = javax.imageio.ImageIO.read( new java.io.ByteArrayInputStream( java.util.Base64.getDecoder().decode( dataUri.substring( dataUri.indexOf( ',' ) + 1 ) ) ) );
    int n = 0;
    for ( int x = 0; x < i.getWidth(); x++ ) {
      for ( int y = 0; y < i.getHeight(); y++ ) {
        java.awt.Color c = new java.awt.Color( i.getRGB( x, y ) );
        int max = Math.max( c.getRed(), Math.max( c.getGreen(), c.getBlue() ) );
        int min = Math.min( c.getRed(), Math.min( c.getGreen(), c.getBlue() ) );
        n += max - min > 60 ? 1 : 0;
      }
    }
    return n;
  }

  @Test
  void aNewChartFollowsTheRulesOfAnEditedOne() throws Exception {
    JsonNode bar = org.pentaho.studio.util.Json.MAPPER.readTree( new File( "src/test/resources/new-charts.json" ) ).get( 0 );
    byte[] stored = withData();
    java.util.Map<String, Consumer<ObjectNode>> bad = new java.util.LinkedHashMap<>();
    bad.put( "needs a chart type", c -> c.putObject( "attributeExpressions" ) );
    bad.put( "isn't a chart type", c -> expression( c ).put( "class", FunctionEditorTest.SUM ).putObject( "properties" ) );
    bad.put( "can't be set or changed on the web", c -> props( expression( c ) ).put( "postProcessingScript", "return chart;" ) );
    bad.put( "private network", c -> props( expression( c ) ).put( "backgroundImage", "http://127.0.0.1/x.png" ) );
    bad.put( "not allowed on the web", c -> props( expression( c ) ).put( "tooltipFormula", "=SINGLEVALUEQUERY(\"q\")" ) );
    bad.put( "isn't a chart's data collector", c -> ( (ObjectNode) c.at( "/attributes" ).get( CHARTING ).get( "primary-dataset-expression" ).get( "$expression" ) ).put( "class", FunctionEditorTest.SUM ).putObject( "properties" ) );
    for ( java.util.Map.Entry<String, Consumer<ObjectNode>> e : bad.entrySet() ) {
      ObjectNode c = bar.deepCopy();
      e.getValue().accept( c );
      String message = assertThrows( DocumentApplier.Refused.class, () -> add( stored, c ), e.getKey() ).getMessage();
      assertTrue( message.contains( e.getKey() ), message );
    }
  }

  /** A stored chart as the web designer pastes it: the same parts in a new element. */
  static ObjectNode copied( ObjectNode doc ) {
    ObjectNode c = charts( doc ).get( 0 ).deepCopy();
    c.put( "id", "new:copy" );
    return c;
  }

  /** RD-8.2: every sample's chart can be copied into another report, and comes out the same. */
  @Test
  void aCopiedChartIsTheSameInAnotherReport() throws Exception {
    byte[] other = withData();
    for ( File f : new File( DocumentReaderTest.CORPUS, "Charts" ).listFiles( ( d, n ) -> n.endsWith( ".prpt" ) ) ) {
      ObjectNode from = DocumentSaveTest.doc( Files.readAllBytes( f.toPath() ) );
      ObjectNode got = DocumentSaveTest.doc( add( other, copied( from ) ) );
      assertEquals( chart( from ).get( "properties" ), chart( got ).get( "properties" ), f.getName() );
      JsonNode data = charts( from ).get( 0 ).at( "/attributes" ).get( CHARTING );
      data.fieldNames().forEachRemaining( n -> assertEquals( data.get( n ).at( "/$expression/properties" ),
        charts( got ).get( 0 ).at( "/attributes" ).get( CHARTING ).get( n ).at( "/$expression/properties" ), f.getName() + ": " + n ) );
    }
  }

  /**
   * A copy is a new chart, so what its report may keep doesn't come along: its script, or an image only the server may
   * check. The web designer leaves these out of a paste; this is what stops anything else that sends them.
   */
  @Test
  void aCopiedChartBringsNoScriptOrUncheckedImage() throws Exception {
    byte[] scripted = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Advanced/LineChartwPostProcessor-Marker.prpt" ).toPath() );
    ObjectNode from = DocumentSaveTest.doc( scripted );
    assertFalse( props( chart( from ) ).get( "postProcessingScript" ).asText().isBlank(), "the sample has a script" );
    byte[] other = withData();
    // into another report, into its own, and inside a pasted band
    assertTrue( refusedCopy( other, copied( from ) ).contains( "can't be set or changed on the web" ) );
    assertTrue( refusedCopy( scripted, copied( from ) ).contains( "can't be set or changed on the web" ) );
    ObjectNode band = org.pentaho.studio.util.Json.MAPPER.createObjectNode().put( "id", "new:band" ).put( "type", "band" );
    for ( String part : new String[] { "attributes", "styles", "attributeExpressions", "styleExpressions" } ) {
      band.putObject( part );
    }
    band.putArray( "children" ).add( copied( from ) );
    assertTrue( refusedCopy( other, band ).contains( "can't be set or changed on the web" ) );
    // a script a formula works out
    ObjectNode computed = copied( DocumentSaveTest.doc( pie ) );
    props( expression( computed ) ).putObject( "expressionMap" ).put( "class", "java.util.LinkedHashMap" ).putObject( "$map" ).putObject( "postProcessingScript" )
      .set( "$expression", FunctionEditorTest.fn( null, FunctionEditorTest.FORMULA, "formula", "=[NAME]" ) );
    assertTrue( refusedCopy( other, computed ).contains( "expressionMap" ) );
    // images: the server's own network, a file on the server, a file inside the report it came from
    for ( String image : new String[] { "http://127.0.0.1/x.png", "file:///etc/x.png", "resources/image0.png" } ) {
      ObjectNode c = copied( DocumentSaveTest.doc( pie ) );
      props( expression( c ) ).put( "backgroundImage", image );
      assertTrue( refusedCopy( other, c ).contains( "image" ), image );
    }
    // without its script, the same chart is fine
    ObjectNode clean = copied( from );
    props( expression( clean ) ).remove( List.of( "postProcessingScript", "postProcessingLanguage" ) );
    assertFalse( props( chart( DocumentSaveTest.doc( add( other, clean ) ) ) ).has( "postProcessingScript" ) );
  }

  static String refusedCopy( byte[] into, JsonNode element ) {
    return assertThrows( DocumentApplier.Refused.class, () -> add( into, element ) ).getMessage();
  }

  /** The one property whose type has a fixed set of values: the thermometer's units. */
  @Test
  void aThermometersUnitsAreChosen() throws Exception {
    JsonNode units = null;
    for ( JsonNode x : DesignerMetadata.get( Locale.US ).get( "expressions" ) ) {
      for ( JsonNode p : x.get( "class" ).asText().equals( P + "ThermometerChartExpression" ) ? x.get( "properties" ) : List.<JsonNode>of() ) {
        units = p.get( "name" ).asText().equals( "thermometerUnits" ) ? p : units;
      }
    }
    assertNotNull( units );
    assertEquals( "[\"None\",\"Fahrenheit\",\"Celsius\",\"Kelvin\"]", units.get( "values" ).toString() );
    ObjectNode thermometer = null;
    for ( JsonNode c : org.pentaho.studio.util.Json.MAPPER.readTree( new File( "src/test/resources/new-charts.json" ) ) ) {
      thermometer = c.get( "id" ).asText().contains( "Thermometer" ) ? (ObjectNode) c : thermometer;
    }
    byte[] celsius = add( withData(), thermometer );
    byte[] kelvin = save( celsius, d -> props( chart( d ) ).put( "thermometerUnits", "Kelvin" ) );
    assertNotEquals( image( celsius ), image( kelvin ) );
    ObjectNode bad = DocumentSaveTest.doc( celsius );
    props( chart( bad ) ).put( "thermometerUnits", "Rankine" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( celsius, bad ) );
  }

  static ObjectNode expression( ObjectNode chart ) {
    return (ObjectNode) chart.get( "attributeExpressions" ).get( DocumentSaveTest.CORE ).get( "value" );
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
  static final java.util.Map<Class<?>, String[]> TRY = java.util.Map.of( String.class, new String[] { "Zz", "red", "#123456", "left", "#,##0" }, String[].class, new String[] { "Zz" },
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
