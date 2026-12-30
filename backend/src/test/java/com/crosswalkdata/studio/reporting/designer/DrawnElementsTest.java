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
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentType;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.metadata.ElementTypeRegistry;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.BarcodeTypePropertyEditor;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.SimpleBarcodesType;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.SimpleBarcodesUtility;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RD-8.3 (CWBA-265): barcodes, sparklines and survey scales are added and edited, and a bad barcode value is named. */
class DrawnElementsTest {
  static final String CORE = DocumentSaveTest.CORE;
  static final String BARCODE = "http://reporting.pentaho.org/namespaces/engine/classic/extensions/sbarcodes/1.0";
  static final String SPARK = "http://reporting.pentaho.org/namespaces/engine/classic/extensions/sparkline/1.0";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot(); // the palette's defaults, and no network
  }

  /** One row a value, each with a text field "row: VALUE" next to what is tested. */
  static MasterReport data( Object... values ) {
    MasterReport r = new MasterReport();
    DefaultTableModel t = new DefaultTableModel( new String[] { "ROW", "V" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 0 || values.length == 0 || values[ 0 ] == null ? String.class : values[ 0 ].getClass();
      }
    };
    for ( int i = 0; i < values.length; i++ ) {
      t.addRow( new Object[] { "row" + i + ".", values[ i ] } );
    }
    r.setDataFactory( new TableDataFactory( "q", t ) );
    r.setQuery( "q" );
    Element text = ReportPreviewTest.element( new TextFieldType(), "field", "ROW" );
    text.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, 50f );
    r.getItemBand().addElement( text );
    return r;
  }

  /** Adds a palette element next to the text, as the designer does, and previews the edited report. */
  static ObjectNode preview( MasterReport r, String type, Consumer<ObjectNode> edit ) throws Exception {
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode n = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), type, 0 );
    ( (ObjectNode) n.get( "styles" ) ).put( "x", "60" ).put( "y", "0" ).put( "min-width", "200" ).put( "min-height", "40" );
    edit.accept( n );
    return ReportPreviewTest.render( ReportPreview.edited( stored, doc ), null, 0 );
  }

  static ObjectNode attrs( ObjectNode el, String ns ) {
    ObjectNode a = (ObjectNode) el.get( "attributes" );
    return a.has( ns ) ? (ObjectNode) a.get( ns ) : a.putObject( ns );
  }

  static Consumer<ObjectNode> field( String name ) {
    return n -> attrs( n, CORE ).put( "field", name );
  }

  static Consumer<ObjectNode> formula( String attribute, String text ) {
    return n -> n.withObject( "/attributeExpressions" ).withObjectProperty( CORE ).putObject( attribute )
      .put( "class", FormulaExpression.class.getName() ).putObject( "properties" ).put( "formula", text );
  }

  static Consumer<ObjectNode> barcode( String type, Consumer<ObjectNode> more ) {
    return n -> {
      attrs( n, BARCODE ).put( "type", type );
      more.accept( n );
    };
  }

  static List<String> images( ObjectNode out ) {
    List<String> all = new ArrayList<>();
    Matcher m = Pattern.compile( "data:image/[^\"')]+" ).matcher( out.path( "html" ).asText() );
    while ( m.find() ) {
      all.add( m.group() );
    }
    return all;
  }

  /** Pixels that aren't (nearly) white. */
  static int ink( String dataUri ) throws Exception {
    java.awt.image.BufferedImage i = javax.imageio.ImageIO.read( new java.io.ByteArrayInputStream(
      java.util.Base64.getDecoder().decode( dataUri.substring( dataUri.indexOf( ',' ) + 1 ) ) ) );
    int n = 0;
    for ( int x = 0; x < i.getWidth(); x++ ) {
      for ( int y = 0; y < i.getHeight(); y++ ) {
        int p = i.getRGB( x, y );
        n += ( p >>> 24 ) > 40 && ( ( p >> 16 & 255 ) < 200 || ( p >> 8 & 255 ) < 200 || ( p & 255 ) < 200 ) ? 1 : 0;
      }
    }
    return n;
  }

  static String notes( ObjectNode out ) {
    return out.get( "notes" ).toString();
  }

  static JsonNode attribute( String type, String ns, String name ) {
    for ( JsonNode a : PropertyRoundTripTest.element( type ).get( "attributes" ) ) {
      if ( ns.equals( a.get( "namespace" ).asText() ) && name.equals( a.get( "name" ).asText() ) ) {
        return a;
      }
    }
    throw new IllegalStateException( type + " " + name );
  }

  @Test
  void theBarcodeTypeIsAChoiceOfEveryTypeTheEngineDraws() throws Exception {
    PropertyRoundTripTest.md = DesignerMetadata.get( Locale.US );
    Set<String> offered = new HashSet<>();
    JsonNode type = attribute( "simple-barcodes", BARCODE, "type" );
    type.get( "values" ).forEach( v -> offered.add( v.asText() ) );
    assertFalse( type.has( "suggestions" ) );
    Set<String> all = new HashSet<>();
    for ( java.lang.reflect.Field f : SimpleBarcodesUtility.class.getFields() ) {
      if ( f.getName().startsWith( "BARCODE_" ) ) {
        all.add( (String) f.get( null ) );
      }
    }
    assertEquals( all, offered );
    assertEquals( 7, attribute( "survey-scale", "http://reporting.pentaho.org/namespaces/engine/classic/extensions/survey-scale/1.0", "default-shape" ).get( "values" ).size() );
  }

  /** The engine's own sample for a type; those for 2of5int and ean128 aren't valid as the engine draws them. */
  static String good( String type ) {
    return "2of5int".equals( type ) ? "1234567" : "ean128".equals( type ) ? "12345678" : SimpleBarcodesUtility.getBarcodeSampleData( type );
  }

  @Test
  void everyBarcodeTypeDrawsAGoodValueWithoutANote() throws Exception {
    for ( String type : new BarcodeTypePropertyEditor().getTags() ) {
      ObjectNode out = preview( data( good( type ) ), "simple-barcodes", barcode( type, field( "V" ) ) );
      assertEquals( "[]", notes( out ), type );
      assertEquals( 1, images( out ).size(), type );
      int ink = ink( images( out ).get( 0 ) );
      assertTrue( ink > 200, type + ": " + ink + " dark pixels" );
    }
  }

  @Test
  void inventorysBarcodeEdits() throws Exception {
    byte[] stored = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Inventory.prpt" ).toPath() );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode barcode = ReadOnlyFallbackTest.ofType( doc.get( "report" ), "simple-barcodes", new ArrayList<>() ).get( 0 );
    assertFalse( barcode.has( "readOnly" ) );
    attrs( barcode, BARCODE ).put( "type", "code39" ).put( "show-text", "false" ).put( "bar-height", "24" );
    ( (ObjectNode) barcode.get( "styles" ) ).put( "min-width", "180.0" );
    ObjectNode after = DocumentSaveTest.doc( DocumentSave.save( stored, doc ) );
    assertEquals( List.of(), DocumentSaveTest.diff( doc, after ), "the edits are saved and nothing else changed" );
  }

  @Test
  void anInvalidValueFromAFieldShowsAMessageAndTheRestOfTheReport() throws Exception {
    ObjectNode good = preview( data( "123456789012" ), "simple-barcodes", barcode( "ean13", field( "V" ) ) );
    ObjectNode out = preview( data( "123456789012", "not a number", null, "77" ), "simple-barcodes", barcode( "ean13", field( "V" ) ) );
    String text = ReportPreviewTest.text( out );
    for ( int i = 0; i < 4; i++ ) {
      assertTrue( text.contains( "row" + i + "." ), text );
    }
    assertTrue( notes( out ).contains( "ean13" ) && notes( out ).contains( "not a number" ) && notes( out ).contains( "77" ), notes( out ) );
    assertFalse( notes( out ).contains( "123456789012" ), "the good one isn't named: " + notes( out ) );
    assertEquals( 1, out.get( "notes" ).size() );
    List<String> images = images( out );
    assertEquals( 3, images.size(), "a barcode and two messages; an empty value stays empty" );
    assertEquals( ink( images( good ).get( 0 ) ), ink( images.get( 0 ) ), "the good barcode is drawn as before" );
    assertTrue( ink( images.get( 1 ) ) > 100, "a message in its place" );
  }

  @Test
  void invalidValuesFromAFormulaOrFixedAndMissingTypesAreNamedToo() throws Exception {
    ObjectNode f = preview( data( "12" ), "simple-barcodes", barcode( "ean13", formula( "value", "=\"no \" & [V]" ) ) );
    assertTrue( notes( f ).contains( "no 12" ) && ReportPreviewTest.text( f ).contains( "row0." ), notes( f ) );
    ObjectNode fixed = preview( data( "12" ), "simple-barcodes", barcode( "upca", n -> attrs( n, CORE ).put( "value", "x<b>" ) ) );
    assertTrue( fixed.get( "notes" ).get( 0 ).asText().contains( "\"x<b>\"" ), notes( fixed ) );
    ObjectNode none = preview( data( "12" ), "simple-barcodes", n -> {
      attrs( n, BARCODE ).remove( "type" );
      field( "V" ).accept( n );
    } );
    assertTrue( notes( none ).contains( "has no barcode type" ), notes( none ) );
  }

  @Test
  void noBarcodeTypeAndValueFailsThePreview() throws Exception {
    String[] odd = { "", " ", "12", "héllo wörld!", "ABC-12", "1234567890123456789012345678901234567890", "\u0001\n", "😀", "B31HQ1A", "01234567094987654321" };
    Object[] values = odd;
    for ( String type : new BarcodeTypePropertyEditor().getTags() ) {
      ObjectNode out = preview( data( values ), "simple-barcodes", barcode( type, field( "V" ) ) );
      String text = ReportPreviewTest.text( out );
      assertTrue( text.contains( "row0." ) && text.contains( "row" + ( odd.length - 1 ) + "." ), type + ": " + text );
    }
  }

  /** Types that only find out that a value isn't valid while they are measured or drawn. */
  @Test
  void valuesThatOnlyFailWhileDrawingAreNamedToo() throws Exception {
    for ( String[] c : new String[][] { { "ean8", "12" }, { "code39ext", "héllo" }, { "postnet", "ABC-12" }, { "upce", "12" }, { "royalmail", "a-b" }, { "uspsintelligentmail", "12" } } ) {
      ObjectNode o = preview( data( c[ 1 ] ), "simple-barcodes", barcode( c[ 0 ], field( "V" ) ) );
      // without the check: the engine shows the rest of the page, and says nothing
      MasterReport r = data( c[ 1 ] );
      Element b = ReportPreviewTest.below( ReportPreviewTest.element( new SimpleBarcodesType(), "field", "V" ) );
      b.setAttribute( BARCODE, "type", c[ 0 ] );
      r.getItemBand().addElement( b );
      try ( PreviewRun run = PreviewRun.start( "suzy", "test", 0 ) ) {
        ObjectNode own = JsonNodeFactory.instance.objectNode().put( "html", PreviewHtml.render( r, 0, run ).html() );
        assertTrue( ReportPreviewTest.text( own ).contains( "row0." ), c[ 0 ] );
      }
      assertTrue( notes( o ).contains( c[ 1 ] ) && ReportPreviewTest.text( o ).contains( "row0." ), c[ 0 ] + ": " + notes( o ) );
    }
  }

  /** What the notes say a type takes is what the engine takes. */
  @Test
  void theHintsAreRight() throws Exception {
    String[][] good = { { "2of5", "12345" }, { "2of5int", "123" }, { "codabar", "12-3$:/.+" }, { "code39", "AB 1-.$/+%" }, { "ean13", "123456789012" }, { "ean8", "1234567" },
      { "ean8", "12345670" }, { "isbn", "0123456789" }, { "postnet", "12345" }, { "royalmail", "B31HQ1A" }, { "upca", "12345678901" }, { "upce", "0425261" },
      { "uspsintelligentmail", "01234567094987654321" } };
    String[][] bad = { { "2of5", "1a" }, { "2of5int", "1234" }, { "codabar", "1_2" }, { "code39", "ab" }, { "ean13", "1234567890128" }, { "ean8", "12345671" }, { "isbn", "012345678" },
      { "postnet", "1a" }, { "royalmail", "b31" }, { "upca", "123456789012" }, { "upce", "9425261" }, { "uspsintelligentmail", "012345670949876543210" } };
    for ( String[] g : good ) {
      assertEquals( "[]", notes( preview( data( g[ 1 ] ), "simple-barcodes", barcode( g[ 0 ], field( "V" ) ) ) ), g[ 0 ] );
    }
    for ( String[] b : bad ) {
      String n = notes( preview( data( b[ 1 ] ), "simple-barcodes", barcode( b[ 0 ], field( "V" ) ) ) );
      assertTrue( n.contains( PreviewBarcodes.HINTS.get( b[ 0 ] ) ), b[ 0 ] + ": " + n );
    }
    assertEquals( "[]", notes( preview( data( "1234" ), "simple-barcodes", barcode( "2of5int", n -> {
      attrs( n, BARCODE ).put( "checksum", "false" );
      field( "V" ).accept( n );
    } ) ) ) );
  }

  @Test
  void aPieSparklinesColoursAreKept() throws Exception {
    byte[] blank = BlankReport.create( "Pie colours" );
    for ( String one : new String[] { "low", "medium", "high" } ) {
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode n = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "pie-sparkline", 0 );
      ( (ObjectNode) n.get( "styles" ) ).put( "-x-pentaho-sparklines-" + one + "color", "#123456" );
      JsonNode styles = PaletteInsertTest.details( DocumentSaveTest.doc( DocumentSave.save( blank, doc ) ) ).get( "children" ).get( 0 ).get( "styles" );
      assertEquals( "#123456", styles.path( "-x-pentaho-sparklines-" + one + "color" ).asText(), one );
    }
  }

  @Test
  void notesStayShort() throws Exception {
    Object[] many = new Object[ 300 ];
    Arrays.setAll( many, i -> "bad " + i + " " + "x".repeat( 500 ) );
    ObjectNode out = preview( data( many ), "simple-barcodes", barcode( "ean13", field( "V" ) ) );
    assertEquals( 1, out.get( "notes" ).size() );
    assertTrue( notes( out ).length() < 400 && notes( out ).contains( "other values" ), notes( out ) );
  }

  @Test
  void sparklinesAndSurveyScalesDrawTheirValues() throws Exception {
    ObjectNode low = preview( data( 0.1 ), "pie-sparkline", field( "V" ) );
    ObjectNode high = preview( data( 0.9 ), "pie-sparkline", field( "V" ) );
    assertEquals( 1, images( low ).size() );
    assertTrue( ink( images( low ).get( 0 ) ) > 20, "a pie from a field: " + ink( images( low ).get( 0 ) ) );
    assertTrue( !images( low ).get( 0 ).equals( images( high ).get( 0 ) ), "it shows the value" );
    assertEquals( images( high ), images( preview( data( 0.9 ), "pie-sparkline", formula( "value", "=[V]" ) ) ), "or from a formula" );
    for ( String type : new String[] { "bar-sparkline", "line-sparkline", "survey-scale" } ) {
      ObjectNode a = preview( data( "1,2,5,3" ), type, field( "V" ) );
      ObjectNode b = preview( data( "5,1,1,4" ), type, field( "V" ) );
      assertEquals( 1, images( a ).size(), type );
      assertTrue( ink( images( a ).get( 0 ) ) > 20, type );
      assertTrue( type.equals( "survey-scale" ) || !images( a ).equals( images( b ) ), type + " shows its values" );
      assertEquals( 1, images( preview( data( "x" ), type, formula( "value", "=CSVARRAY(\"1,2,5,3\")" ) ) ).size(), type + " from a formula" );
    }
  }

  /**
   * The engine fetches the null value of every element that draws content, also where its metadata declares plain text
   * (a barcode's), so it takes the same addresses as an image and no formula.
   */
  @Test
  void whatTheServerFetchesIsCheckedOnEveryType() throws Exception {
    byte[] blank = BlankReport.create( "Fetched" );
    int checked = 0;
    for ( String type : WebEditable.PALETTE ) {
      if ( "band".equals( type ) || !( ElementTypeRegistry.getInstance().getElementType( type ).create() instanceof ContentType ) ) {
        continue;
      }
      checked++;
      for ( String address : new String[] { "http://127.0.0.1/x.png", "file:///etc/x.png", "https://intranet.example.com/a.png" } ) {
        refused( blank, type, n -> attrs( n, CORE ).put( "null-value", address ) );
      }
      refused( blank, type, formula( "null-value", "=\"http://127.0.0.1/x.png\"" ) );
      refused( blank, type, formula( "content-base", "=\"http://127.0.0.1/\"" ) );
      refused( blank, type, n -> attrs( n, CORE ).put( "content-base", "http://127.0.0.1/" ) );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      attrs( PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), type, 0 ), CORE ).put( "null-value", "https://example.com/none.png" );
      assertNotNull( DocumentSave.save( blank, doc ), type + " takes a web address" );
    }
    assertTrue( checked >= 8, "checked " + checked );
  }

  private static void refused( byte[] blank, String type, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( blank );
    edit.accept( PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), type, 0 ) );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), type );
  }

  /** Only the preview's copy is changed: the saved report has the engine's own barcode. */
  @Test
  void theReportItselfKeepsTheEnginesBarcode() throws Exception {
    MasterReport r = data( "x" );
    Element b = ReportPreviewTest.element( new SimpleBarcodesType(), "field", "V" );
    r.getReportHeader().addElement( b );
    PreviewBarcodes.watch( DocumentIO.parse( DocumentWriter.write( r ) ) );
    assertEquals( SimpleBarcodesType.class, b.getElementType().getClass() );
  }
}
