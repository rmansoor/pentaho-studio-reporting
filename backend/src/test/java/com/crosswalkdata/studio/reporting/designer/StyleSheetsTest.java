/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** RD-10.1 (CWBA-267): the stylesheet's rules, style files and style classes edit, and a rule change restyles. */
class StyleSheetsTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;
  /** The External Style Definitions sample, with a table instead of its database. */
  static byte[] sample;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Advanced/External Style Definitions.prpt" ).toPath() ) );
    DefaultTableModel rows = new DefaultTableModel( new Object[] { "CUSTOMERNUMBER", "CUSTOMERNAME", "CREDITLIMIT", "TERRITORY" }, 0 );
    rows.addRow( new Object[] { 1, "Atelier graphique", 21000, "EMEA" } );
    r.setDataFactory( new TableDataFactory( r.getQuery(), rows ) );
    sample = DocumentWriter.write( r );
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
  }

  @AfterEach
  void ended() {
    assertEquals( 0, PreviewRun.running(), "every run is ended" );
  }

  private static String html( byte[] prpt ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "styles", 0, ReportPreviewTest.PLENTY ) ) {
      return ReportPreview.render( prpt, null, 0, run, Locale.US ).path( "html" ).asText();
    }
  }

  /** The CSS the preview gives the element that prints this text (its class rules, together). */
  static String cssOf( String html, String text ) {
    int at = html.indexOf( text, html.indexOf( "<body" ) );
    assertTrue( at > 0, text + " is printed: " + html );
    int cls = html.lastIndexOf( "class=\"", at );
    String names = html.substring( cls + 7, html.indexOf( '"', cls + 7 ) );
    StringBuilder css = new StringBuilder();
    for ( String c : names.split( "\\s+" ) ) {
      Matcher r = Pattern.compile( "\\." + Pattern.quote( c ) + "\\s*\\{([^}]*)\\}" ).matcher( html );
      while ( r.find() ) {
        css.append( r.group( 1 ) ).append( ';' );
      }
    }
    return css.toString().replace( " ", "" );
  }

  private static ArrayNode rules( JsonNode doc ) {
    return (ArrayNode) doc.get( StyleSheets.FIELD ).get( "rules" );
  }

  @Test
  void theSamplesRulesAreReadAsReportDesignerShowsThem() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ArrayNode rules = rules( doc );
    assertEquals( 3, rules.size(), rules.toString() );
    assertEquals( ".header1", rules.get( 0 ).get( "selectors" ).asText() );
    assertEquals( "20", rules.get( 0 ).get( "styles" ).get( "font-size" ).asText() );
    assertEquals( "true", rules.get( 0 ).get( "styles" ).get( "font-bold" ).asText() );
    assertTrue( rules.get( 1 ).get( "selectors" ).asText().startsWith( "text-field[" ), rules.get( 1 ).toString() );
    assertTrue( doc.get( StyleSheets.FIELD ).get( "reference" ).isNull() );
    assertFalse( doc.at( "/report/attributes" ).path( CORE ).has( "style-sheet" ), "the stylesheet isn't an attribute of the document too" );
    // the label's style class is an attribute like any other
    ObjectNode header = DocumentSaveTest.find( doc.get( "report" ), n -> "header1".equals( n.at( "/attributes" ).path( CORE ).path( "style-class" ).asText() ) );
    assertNotNull( header );
    assertNull( DocumentSave.save( sample, doc ), "the rules sent back as they are change nothing" );
  }

  @Test
  void aRuleChangeRestylesTheMatchingElements() throws Exception {
    assertTrue( cssOf( html( sample ), "This uses style-class .header1" ).contains( "font-size:20pt" ), cssOf( html( sample ), "This uses style-class .header1" ) );
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ).get( "styles" ) ).put( "font-size", "28" );
    byte[] saved = DocumentSave.save( sample, doc );
    String css = cssOf( html( saved ), "This uses style-class .header1" );
    assertTrue( css.contains( "font-size:28pt" ), css );
    assertEquals( "28", rules( DocumentSaveTest.doc( saved ) ).get( 0 ).get( "styles" ).get( "font-size" ).asText() );

    // a new rule for a type, and a style class given to an element: both print
    ObjectNode again = DocumentSaveTest.doc( saved );
    rules( again ).addObject().put( "selectors", "number-field" ).putObject( "styles" ).put( "paint", "#0000ff" );
    rules( again ).addObject().put( "selectors", ".note" ).putObject( "styles" ).put( "font-italic", "true" );
    ObjectNode plain = DocumentSaveTest.find( again.get( "report" ), n -> "label".equals( n.path( "type" ).asText() )
      && !n.at( "/attributes" ).path( CORE ).has( "style-class" ) );
    ( (ObjectNode) plain.get( "attributes" ).get( CORE ) ).put( "style-class", "note" );
    byte[] twice = DocumentSave.save( saved, again );
    String page = html( twice );
    assertTrue( cssOf( page, "21,000" ).contains( "color:blue" ), cssOf( page, "21,000" ) ); // the engine names the colours it can
    assertTrue( cssOf( page, "&lt;--" ).contains( "font-style:italic" ), cssOf( page, "&lt;--" ) );

    // removing a rule takes its styles away
    ObjectNode third = DocumentSaveTest.doc( twice );
    rules( third ).remove( 0 );
    String gone = cssOf( html( DocumentSave.save( twice, third ) ), "This uses style-class .header1" );
    assertFalse( gone.contains( "font-size:28pt" ), gone );
  }

  @Test
  void theLayoutSaysWhichRuleGivesAnElementItsStyles() throws Exception {
    MasterReport r = DocumentIO.parse( sample );
    ObjectNode layout = DesignLayout.layout( r );
    ObjectNode doc = DocumentReader.read( r, Locale.US );
    String header = DocumentSaveTest.find( doc.get( "report" ), n -> "header1".equals( n.at( "/attributes" ).path( CORE ).path( "style-class" ).asText() ) ).get( "id" ).asText();
    JsonNode got = layout.path( "ruled" ).path( header );
    assertEquals( "20", got.path( "font-size" ).path( "value" ).asText(), layout.path( "ruled" ).toString() );
    assertEquals( ".header1", got.path( "font-size" ).path( "rule" ).asText() );
    String important = DocumentSaveTest.find( doc.get( "report" ), n -> "important".equals( n.at( "/attributes" ).path( CORE ).path( "style-class" ).asText() ) ).get( "id" ).asText();
    assertEquals( "Courier", layout.path( "ruled" ).path( important ).path( "font" ).path( "value" ).asText(), layout.path( "ruled" ).toString() );
    assertEquals( "report-header label.important", layout.path( "ruled" ).path( important ).path( "font" ).path( "rule" ).asText() );

    // an element no rule matches isn't listed; a report without rules has none
    String footer = doc.at( "/report/children" ).get( doc.at( "/report/children" ).size() - 1 ).get( "id" ).asText();
    assertFalse( layout.path( "ruled" ).has( footer ) );
    assertFalse( DesignLayout.layout( DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "evaluation_blank.prpt" ).toPath() ) ) ).has( "ruled" ) );
  }

  @Test
  void whereRulesDisagreeTheLayoutNamesTheValueTheReportPrints() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    // two more rules for the same label and style, one more specific and one less
    rules( doc ).addObject().put( "selectors", "report-header label.header1" ).putObject( "styles" ).put( "font-size", "30" );
    rules( doc ).addObject().put( "selectors", "label" ).putObject( "styles" ).put( "font-size", "12" );
    byte[] saved = DocumentSave.save( sample, doc );
    String printed = cssOf( html( saved ), "This uses style-class .header1" ).replaceAll( "(?s).*font-size:(\\d+)pt.*", "$1" );
    MasterReport r = DocumentIO.parse( saved );
    ObjectNode read = DocumentReader.read( r, Locale.US );
    String header = DocumentSaveTest.find( read.get( "report" ), n -> "header1".equals( n.at( "/attributes" ).path( CORE ).path( "style-class" ).asText() ) ).get( "id" ).asText();
    assertEquals( printed, DesignLayout.layout( r ).path( "ruled" ).path( header ).path( "font-size" ).path( "value" ).asText() );
  }

  @Test
  void aStyleFileTheReportHoldsIsEditedAndUsed() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ObjectNode file = ( (ArrayNode) doc.get( BundleResources.FIELD ) ).addObject().put( "path", "corporate.prptstyle" );
    file.putArray( BundleResources.RULES ).addObject().put( "selectors", "number-field" ).putObject( "styles" ).put( "paint", "#ff0000" );
    ( (ObjectNode) doc.get( StyleSheets.FIELD ) ).put( "reference", "corporate.prptstyle" );
    byte[] saved = DocumentSave.save( sample, doc );

    Map<String, byte[]> zip = BundleResourcesTest.zip( saved );
    String xml = new String( zip.get( "corporate.prptstyle" ), StandardCharsets.UTF_8 );
    assertTrue( xml.contains( "<selector>number-field</selector>" ), xml );
    assertTrue( cssOf( html( saved ), "21,000" ).contains( "color:#ff0000" ), "the report prints with its style file" );
    ObjectNode again = DocumentSaveTest.doc( saved );
    assertEquals( "corporate.prptstyle", again.get( StyleSheets.FIELD ).get( "reference" ).asText() );
    assertFalse( again.get( StyleSheets.FIELD ).has( "referenceKept" ) );
    JsonNode listed = null;
    for ( JsonNode f : again.get( BundleResources.FIELD ) ) {
      if ( "corporate.prptstyle".equals( f.path( "path" ).asText() ) ) {
        listed = f;
      }
    }
    assertNotNull( listed );
    assertEquals( "red", listed.at( "/rules/0/styles/paint" ).asText(), "as the engine writes the colour" );
    assertNull( DocumentSave.save( saved, again ), "the file's rules sent back as they are change nothing" );

    // the file's rules edit
    ( (ObjectNode) listed.at( "/rules/0/styles" ) ).put( "paint", "#00aa00" );
    byte[] edited = DocumentSave.save( saved, again );
    assertTrue( cssOf( html( edited ), "21,000" ).contains( "color:#00aa00" ) );

    // the file can't go while the report uses it; it can with the reference
    ObjectNode drop = DocumentSaveTest.doc( edited );
    ArrayNode files = (ArrayNode) drop.get( BundleResources.FIELD );
    for ( int i = files.size() - 1; i >= 0; i-- ) {
      if ( files.get( i ).path( "path" ).asText().endsWith( ".prptstyle" ) ) {
        files.remove( i );
      }
    }
    String why = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( edited, drop ) ).getMessage();
    assertTrue( why.contains( "uses the style file corporate.prptstyle" ), why );
    ( (ObjectNode) drop.get( StyleSheets.FIELD ) ).putNull( "reference" );
    byte[] without = DocumentSave.save( edited, drop );
    assertNull( BundleResourcesTest.zip( without ).get( "corporate.prptstyle" ) );
    assertFalse( cssOf( html( without ), "21,000" ).contains( "color:#00aa00" ) );
  }

  @Test
  void anUploadedStyleFileIsReadAndWrittenAgain() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    String upload = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
      + "<style-definition xmlns=\"http://reporting.pentaho.org/namespaces/engine/classic/bundle/style/1.0\">\n"
      + "  <!-- made elsewhere -->\n"
      + "  <rule><selector>label</selector><styles><text-styles font-size=\"7\"/></styles></rule>\n"
      + "</style-definition>\n";
    ( (ArrayNode) doc.get( BundleResources.FIELD ) ).addObject().put( "path", "brand.prptstyle" ).putObject( "$embed" )
      .put( "name", "brand.prptstyle" ).put( "mimeType", "text/xml" ).put( "data", Base64.getEncoder().encodeToString( upload.getBytes( StandardCharsets.UTF_8 ) ) );
    byte[] saved = DocumentSave.save( sample, doc );
    String stored = new String( BundleResourcesTest.zip( saved ).get( "brand.prptstyle" ), StandardCharsets.UTF_8 );
    assertFalse( stored.contains( "made elsewhere" ), "only the rules are stored: " + stored );
    assertTrue( stored.contains( "font-size=\"7\"" ), stored );

    ObjectNode bad = DocumentSaveTest.doc( sample );
    ( (ArrayNode) bad.get( BundleResources.FIELD ) ).addObject().put( "path", "bad.prptstyle" ).putObject( "$embed" )
      .put( "name", "bad.prptstyle" ).put( "mimeType", "text/xml" ).put( "data", Base64.getEncoder().encodeToString( "<html/>".getBytes( StandardCharsets.UTF_8 ) ) );
    String why = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, bad ) ).getMessage();
    assertTrue( why.contains( "isn't a style file" ), why );
  }

  @Test
  void rulesAndReferencesAreChecked() throws Exception {
    // a selector the engine can't read
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ) ).put( "selectors", "label[[" );
    assertTrue( refused( doc ).contains( "isn't a selector" ), refused( doc ) );
    // no selector
    doc = DocumentSaveTest.doc( sample );
    rules( doc ).addObject().put( "selectors", " " ).putObject( "styles" );
    assertTrue( refused( doc ).contains( "needs a selector" ) );
    // a style the engine doesn't know, and a value that doesn't convert
    doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ).get( "styles" ) ).put( "no-such-style", "1" );
    assertTrue( refused( doc ).contains( "isn't a style the engine knows" ) );
    doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ).get( "styles" ) ).put( "font-size", "big" );
    assertTrue( refused( doc ).contains( "isn't a valid" ), refused( doc ) );
    // a link a rule would give every matching element is checked as an element's is
    doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ).get( "styles" ) ).put( "href-target", "javascript:alert(1)" );
    assertNotNull( refused( doc ) );
    // a rule that isn't stored
    doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 0 ) ).put( "id", "7" );
    assertTrue( refused( doc ).contains( "has no rule 7" ) );
    doc = DocumentSaveTest.doc( sample );
    ( (ObjectNode) rules( doc ).get( 1 ) ).put( "id", "0" );
    assertTrue( refused( doc ).contains( "has no rule 0" ), "one stored rule can't become two" );

    // only a style file the report holds; never a file or address outside it
    for ( String ref : new String[] { "missing.prptstyle", "http://example.com/x.prptstyle", "file:/etc/x.prptstyle", "/public/x.prptstyle", "styles.xml" } ) {
      ObjectNode d = DocumentSaveTest.doc( sample );
      ( (ObjectNode) d.get( StyleSheets.FIELD ) ).put( "reference", ref );
      assertTrue( refused( d ).contains( "only a style file" ), ref );
    }
    // nor as an attribute of the report, around the checks
    ObjectNode attr = DocumentSaveTest.doc( sample );
    ObjectNode attrs = (ObjectNode) attr.at( "/report/attributes" );
    ( attrs.has( CORE ) ? (ObjectNode) attrs.get( CORE ) : attrs.putObject( CORE ) ).put( "style-sheet-reference", "http://example.com/x.prptstyle" );
    assertTrue( refused( attr ).contains( "changed with Styles" ), refused( attr ) );
    // a style file's name is a plain one at the top of the report
    ObjectNode d = DocumentSaveTest.doc( sample );
    ( (ArrayNode) d.get( BundleResources.FIELD ) ).addObject().put( "path", "styles/../x.prptstyle" ).putArray( BundleResources.RULES );
    assertNotNull( refused( d ) );
  }

  @Test
  void aReferenceOutsideTheReportIsKeptNotLoaded() throws Exception {
    MasterReport r = DocumentIO.parse( sample );
    r.setAttribute( CORE, AttributeNames.Core.STYLE_SHEET_REFERENCE, "/public/Steel Wheels/corporate.prptstyle" );
    byte[] withRef = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( withRef );
    JsonNode sheet = doc.get( StyleSheets.FIELD );
    assertEquals( "/public/Steel Wheels/corporate.prptstyle", sheet.get( "reference" ).asText() );
    assertTrue( sheet.get( "referenceKept" ).asBoolean() );
    // another edit keeps it
    ( (ObjectNode) rules( doc ).get( 0 ).get( "styles" ) ).put( "font-size", "22" );
    byte[] saved = DocumentSave.save( withRef, doc );
    assertEquals( "/public/Steel Wheels/corporate.prptstyle", DocumentSaveTest.doc( saved ).get( StyleSheets.FIELD ).get( "reference" ).asText() );
    // and it can be removed
    ObjectNode again = DocumentSaveTest.doc( saved );
    ( (ObjectNode) again.get( StyleSheets.FIELD ) ).putNull( "reference" );
    assertTrue( DocumentSaveTest.doc( DocumentSave.save( saved, again ) ).get( StyleSheets.FIELD ).get( "reference" ).isNull() );
  }

  private static String refused( ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, doc ) ).getMessage();
  }
}
