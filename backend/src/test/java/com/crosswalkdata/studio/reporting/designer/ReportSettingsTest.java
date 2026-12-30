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
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.reporting.libraries.docbundle.ODFMetaAttributeNames;

import java.awt.print.PageFormat;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-2.6 (CWBA-244): the report's properties (title, author, description, subject, keywords), its HTML and CSV
 * encodings and its page setup round-trip and change the output as in Report Designer; bad values are refused
 * (page sizes and margins within bounds, encodings from a list, lengths), and code-bearing attributes of other outputs
 * stay as they are.
 */
class ReportSettingsTest {
  static final String CORE = DocumentSaveTest.CORE;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
  }

  static byte[] saved( byte[] prpt, ObjectNode doc ) throws Exception {
    byte[] out = DocumentSave.save( prpt, doc );
    assertNotNull( out, "the edit should save" );
    return out;
  }

  static String refusal( byte[] prpt, ObjectNode doc ) {
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( prpt, doc ) );
    return r.getMessage();
  }

  static ObjectNode page( ObjectNode doc ) {
    return (ObjectNode) doc.get( "report" ).get( "attributes" ).get( CORE ).get( "page-definition" ).get( "$page" ).get( "pages" ).get( 0 );
  }

  @Test
  void propertiesRoundTripIntoTheBundleMetadata() throws Exception {
    byte[] blank = BlankReport.create( "Props" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode p = (ObjectNode) doc.get( "properties" );
    p.put( "title", "Quarterly sales" ).put( "author", "Finance team" ).put( "description", "Sales by region\nper quarter" )
      .put( "subject", "Sales" ).put( "keywords", "sales, quarterly" );
    byte[] out = saved( blank, doc );
    JsonNode back = DocumentSaveTest.doc( out ).get( "properties" );
    assertEquals( "Quarterly sales", back.get( "title" ).asText() );
    assertEquals( "Finance team", back.get( "author" ).asText() );
    assertEquals( "Sales by region\nper quarter", back.get( "description" ).asText() );
    assertEquals( "Sales", back.get( "subject" ).asText() );
    assertEquals( "sales, quarterly", back.get( "keywords" ).asText() );
    MasterReport r = DocumentIO.parse( out );
    assertEquals( "Quarterly sales", r.getBundle().getMetaData().getBundleAttribute( ODFMetaAttributeNames.DublinCore.NAMESPACE, ODFMetaAttributeNames.DublinCore.TITLE ) );
    // the report's title, as Report Designer's Report Properties set it (the engine's own outputs take titles from
    // their export settings, not from the report)
    assertEquals( "Quarterly sales", r.getTitle() );
    // clearing a property removes it
    ObjectNode again = DocumentSaveTest.doc( out );
    ( (ObjectNode) again.get( "properties" ) ).remove( "subject" );
    assertFalse( DocumentSaveTest.doc( saved( out, again ) ).get( "properties" ).has( "subject" ) );
  }

  @Test
  void htmlEncodingRoundTripsAndChangesTheHtml() throws Exception {
    byte[] blank = BlankReport.create( "Enc" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ( (ObjectNode) doc.get( "properties" ) ).put( "htmlEncoding", "ISO-8859-1" ).put( "csvEncoding", "UTF-16" );
    byte[] out = saved( blank, doc );
    JsonNode back = DocumentSaveTest.doc( out ).get( "properties" );
    assertEquals( "ISO-8859-1", back.get( "htmlEncoding" ).asText() );
    assertEquals( "UTF-16", back.get( "csvEncoding" ).asText() );
    ByteArrayOutputStream html = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( DocumentIO.parse( out ), html );
    assertTrue( html.toString( StandardCharsets.ISO_8859_1 ).toLowerCase().contains( "iso-8859-1" ), "the HTML's charset" );
  }

  @Test
  void pageSetupRoundTripsAndChangesThePdfPage() throws Exception {
    byte[] blank = BlankReport.create( "Page" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    // US legal, landscape, half-inch margins
    page( doc ).put( "width", 612 ).put( "height", 1008 ).put( "imageableX", 36 ).put( "imageableY", 36 )
      .put( "imageableWidth", 540 ).put( "imageableHeight", 936 ).put( "orientation", "landscape" );
    byte[] out = saved( blank, doc );
    ObjectNode back = page( DocumentSaveTest.doc( out ) );
    assertEquals( 612, back.get( "width" ).asDouble(), 0.01 );
    assertEquals( 1008, back.get( "height" ).asDouble(), 0.01 );
    assertEquals( 36, back.get( "imageableX" ).asDouble(), 0.01 );
    assertEquals( 540, back.get( "imageableWidth" ).asDouble(), 0.01 );
    assertEquals( "landscape", back.get( "orientation" ).asText() );
    MasterReport r = DocumentIO.parse( out );
    PageFormat f = r.getPageDefinition().getPageFormat( 0 );
    assertEquals( PageFormat.LANDSCAPE, f.getOrientation() );
    assertEquals( 1008, f.getWidth(), 0.01 );
    ByteArrayOutputStream pdf = new ByteArrayOutputStream();
    PdfReportUtil.createPDF( r, pdf );
    String s = pdf.toString( StandardCharsets.ISO_8859_1 );
    assertTrue( s.matches( "(?s).*/MediaBox\\s*\\[\\s*0\\s+0\\s+1008(\\.0+)?\\s+612(\\.0+)?\\s*\\].*" ), "a landscape legal page in the PDF" );
  }

  @Test
  void pageSizesAndMarginsOutsideTheBoundsAreRefused() throws Exception {
    byte[] blank = BlankReport.create( "Bounds" );
    Object[][] bad = {
      { "width", 0 }, { "width", -612 }, { "height", 20 }, { "width", 100_000 }, { "height", 1e300 },
      { "imageableX", -1 }, { "imageableY", -36 }, { "imageableWidth", 10 }, { "imageableHeight", 0 },
      { "imageableWidth", 600 }, // runs off the paper
      { "width", "NaN" }, { "height", "wide" } };
    for ( Object[] b : bad ) {
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode p = page( doc );
      if ( b[ 1 ] instanceof String ) {
        p.put( (String) b[ 0 ], (String) b[ 1 ] );
      } else {
        p.put( (String) b[ 0 ], ( (Number) b[ 1 ] ).doubleValue() );
      }
      String why = refusal( blank, doc );
      assertTrue( why.contains( "page" ), b[ 0 ] + "=" + b[ 1 ] + ": " + why );
    }
    // two page formats, or none
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode pages = (ArrayNode) doc.get( "report" ).get( "attributes" ).get( CORE ).get( "page-definition" ).get( "$page" ).get( "pages" );
    pages.add( pages.get( 0 ).deepCopy() );
    assertTrue( refusal( blank, doc ).contains( "one page format" ) );
    doc = DocumentSaveTest.doc( blank );
    ( (ObjectNode) doc.get( "report" ).get( "attributes" ).get( CORE ) ).remove( "page-definition" );
    assertTrue( refusal( blank, doc ).contains( "one page format" ) );
  }

  @Test
  void encodingsOutsideTheListAndOverlongTextAreRefused() throws Exception {
    byte[] blank = BlankReport.create( "Refuse" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ( (ObjectNode) doc.get( "properties" ) ).put( "htmlEncoding", "x-evil\"><script>" );
    assertTrue( refusal( blank, doc ).contains( "encoding" ) );
    doc = DocumentSaveTest.doc( blank );
    ( (ObjectNode) doc.get( "properties" ) ).put( "title", "t".repeat( ReportSettings.MAX_SHORT + 1 ) );
    assertTrue( refusal( blank, doc ).contains( "at most" ) );
    doc = DocumentSaveTest.doc( blank );
    ( (ObjectNode) doc.get( "properties" ) ).put( "description", "d".repeat( ReportSettings.MAX_LONG + 1 ) );
    assertTrue( refusal( blank, doc ).contains( "at most" ) );
  }

  @Test
  void codeInOtherOutputsCantBeSet() throws Exception {
    byte[] blank = BlankReport.create( "Code" );
    String[][] code = {
      { "http://reporting.pentaho.org/namespaces/engine/attributes/pdf", "script", "app.alert(1)" },
      { "http://reporting.pentaho.org/namespaces/engine/attributes/swing", "action", "java.lang.Runtime" },
      { "http://reporting.pentaho.org/namespaces/engine/attributes/excel", "formula", "=HYPERLINK(\"http://x\")" } };
    for ( String[] c : code ) {
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ( (ObjectNode) doc.get( "report" ).get( "attributes" ) ).withObject( "/" + c[ 0 ].replace( "/", "~1" ) ).put( c[ 1 ], c[ 2 ] );
      String why = refusal( blank, doc );
      assertTrue( why.contains( "Report Designer" ), c[ 0 ] + " " + c[ 1 ] + ": " + why );
    }
    assertNotNull( WebEditable.attributeReason( "http://reporting.pentaho.org/namespaces/engine/attributes/pdf", "scriptAction" ) );
    assertNotNull( WebEditable.attributeReason( "http://reporting.pentaho.org/namespaces/engine/attributes/swing", "action" ) );
    assertNotNull( WebEditable.attributeReason( "http://reporting.pentaho.org/namespaces/engine/attributes/excel", "formula" ) );
    assertNull( WebEditable.attributeReason( "http://reporting.pentaho.org/namespaces/engine/attributes/excel", "sheet-name" ) );
  }

  @Test
  void unchangedSettingsSaveNothing() throws Exception {
    byte[] blank = BlankReport.create( "Same" );
    assertNull( DocumentSave.save( blank, DocumentSaveTest.doc( blank ) ) );
  }

  /** Review of #54: one save adds at most 50 report functions. */
  @Test
  void oneSaveAddsAtMostFiftyFunctions() throws Exception {
    ConditionalDesignerTest.boot();
    byte[] stored = ConditionalDesignerTest.report();
    JsonNode compiled = DesignerConditional.compile( ConditionalDesignerTest.rules( "scale" ), DocumentIO.parse( stored ) );
    JsonNode fn = compiled.get( "functions" ).get( 0 );
    for ( int n : new int[] { DocumentApplier.MAX_NEW_FUNCTIONS, DocumentApplier.MAX_NEW_FUNCTIONS + 1 } ) {
      ObjectNode doc = DocumentSaveTest.doc( stored );
      ArrayNode fns = ( (ObjectNode) doc.get( "report" ) ).withArray( "expressions" );
      int had = fns.size();
      for ( int i = 0; i < n; i++ ) {
        ObjectNode f = fn.deepCopy();
        if ( f.has( "name" ) ) {
          f.put( "name", f.get( "name" ).asText() + "_" + i );
        }
        fns.add( f );
      }
      if ( n <= DocumentApplier.MAX_NEW_FUNCTIONS ) {
        assertEquals( had + n, DocumentIO.parse( saved( stored, doc ) ).getExpressions().size() );
      } else {
        assertTrue( refusal( stored, doc ).contains( "at most " + DocumentApplier.MAX_NEW_FUNCTIONS ) );
      }
    }
  }

  /** Review of #54: reading rows for top/bottom gives the asked columns' values, in the asked order. */
  @Test
  void rowsGiveOnlyTheAskedColumns() {
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
    MasterReport r = DesignerFieldsTest.report( new org.pentaho.reporting.engine.classic.core.TableDataFactory() );
    java.util.List<Object[]> rows = DesignerFields.rows( r, new String[] { "AMOUNT", "NAME" } );
    assertNotNull( rows );
    assertEquals( 1, rows.size() );
    assertArrayEquals( new Object[] { 1, "a" }, rows.get( 0 ) );
    assertNull( DesignerFields.rows( r, new String[] { "NOPE" } ), "an unknown column gives no rows" );
  }
}
