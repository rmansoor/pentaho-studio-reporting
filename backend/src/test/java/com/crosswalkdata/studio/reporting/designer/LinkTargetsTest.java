/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Review of #49: link targets and raw HTML from the web designer can't put script into the HTML output. */
class LinkTargetsTest {
  static final String HTML = "http://reporting.pentaho.org/namespaces/engine/attributes/html";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
  }

  @Test
  void webAddressesMailPathsAndAnchorsAreAllowed() {
    for ( String ok : new String[] { "https://example.com/a?b=c", "http://example.com", "HTTPS://Example.com", "mailto:sales@example.com",
      "/pentaho/api/repos/:public:Steel%20Wheels:Sales.prpt/generatedContent", "report.prpt?region=EMEA", "#top", "?page=2", "../x.html",
      "path/with:colon/later", "" } ) {
      assertNull( LinkTargets.reason( ok ), ok );
    }
  }

  @Test
  void scriptAndLocalSchemesAreRefusedHoweverTheyAreWritten() {
    for ( String bad : new String[] {
      "javascript:alert(1)", "JavaScript:alert(1)", " javascript:alert(1)", "\tjavascript:alert(1)", "java\tscript:alert(1)",
      "java\nscript:alert(1)", "java\rscript:alert(1)", "\u0000javascript:alert(1)", "java\u0000script:alert(1)", "\u200bjavascript:alert(1)",
      "java\u00adscript:alert(1)", "\ufeffjavascript:alert(1)", "jav&#x09;ascript:alert(1)", "jav&#9;ascript:alert(1)", "&#106;avascript:alert(1)",
      "&#x6A;avascript:alert(1)", "javascript&colon;alert(1)", "javascript&#58;alert(1)", "java&Tab;script:alert(1)", "&amp;#106;avascript:alert(1)",
      "vbscript:msgbox(1)", "VBScript:msgbox(1)", "data:text/html,<script>alert(1)</script>", "DATA:text/html;base64,PHNjcmlwdD4=",
      "file:///etc/passwd", "FILE:///C:/Windows/win.ini", "jar:file:/x.jar!/a" } ) {
      assertNotNull( LinkTargets.reason( bad ), bad.replace( "\u0000", "\\0" ) );
    }
  }

  @Test
  void theSaveRefusesThemAndKeepsAllowedOnes() throws Exception {
    for ( String[] c : new String[][] { { "javascript:alert(document.cookie)", "refused" }, { " JAVA\tSCRIPT:alert(1)", "refused" }, { "https://example.com", "ok" } } ) {
      byte[] blank = BlankReport.create( "Links" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
      ( (ObjectNode) el.get( "styles" ) ).put( "href-target", c[ 0 ] );
      if ( c[ 1 ].equals( "refused" ) ) {
        assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), c[ 0 ] );
      } else {
        assertEquals( c[ 0 ], PaletteInsertTest.details( DocumentSaveTest.doc( DocumentSave.save( blank, doc ) ) ).get( "children" ).get( 0 ).at( "/styles/href-target" ).asText() );
      }
    }
  }

  @Test
  void onlyPlainHtmlAttributesAreEditable() throws Exception {
    for ( String name : new String[] { "append-header", "append-body", "append-body-footer", "usemap", "onerror", "surpress-content", "extra-raw-header-content" } ) {
      assertNotNull( WebEditable.attributeReason( HTML, name ), name );
    }
    for ( String name : WebEditable.HTML_EDITABLE ) {
      assertNull( WebEditable.attributeReason( HTML, name ), name );
    }
    // through the save: an allowed one saves, another is refused
    byte[] blank = BlankReport.create( "Html" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    ( (ObjectNode) el.get( "attributes" ) ).putObject( HTML ).put( "title", "Total \"sales\" <b>" );
    assertNotNull( DocumentSave.save( blank, doc ) );
    ObjectNode report = DocumentSaveTest.doc( blank );
    ( (ObjectNode) report.at( "/report/attributes" ) ).putObject( HTML ).put( "append-body", "<script>alert(1)</script>" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, report ) );
  }

  /**
   * HTML rich text: the engine's output drops its scripts and event handlers. Its links are checked when the report is
   * saved, whatever the engine does with them (from CWBA-297 on it leaves script links out; before, it wrote them).
   */
  @Test
  void htmlRichTextHasNoScriptsAndItsLinksAreCheckedOnSave() throws Exception {
    MasterReport r = new MasterReport();
    LabelElementFactory f = new LabelElementFactory();
    f.setText( "<b>bold</b><script>alert('s')</script><img src=x onerror=alert('e')><a href=\"javascript:alert('a')\">x</a>" );
    f.setMinimumWidth( 400f );
    f.setMinimumHeight( 40f );
    Element e = f.createElement();
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.RICH_TEXT_TYPE, "text/html" );
    r.getReportHeader().addElement( e );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( r, out );
    String html = out.toString( "UTF-8" ).toLowerCase();
    assertTrue( html.contains( "bold" ), "the text is there" );
    assertFalse( html.contains( "<script" ) || html.contains( "onerror" ), "scripts and handlers are dropped" );

    // the save checks rich text links: refused when the text or the type changes, allowed links pass
    String core = AttributeNames.Core.NAMESPACE;
    for ( String[] c : new String[][] {
      { "<a href=\"javascript:alert(1)\">x</a>", "refused" }, { "<a href='JaVa\tScRiPt:alert(1)'>x</a>", "refused" },
      { "<a href=jav&#x09;ascript:alert(1)>x</a>", "refused" }, { "<img src=\"data:text/html,x\">", "refused" },
      { "<a href=\"https://example.com\">ok</a> and <a href=\"#top\">top</a>", "ok" }, { "<b>no links</b>", "ok" } } ) {
      byte[] blank = BlankReport.create( "Rich" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
      ( (ObjectNode) el.get( "attributes" ) ).with( core ).put( "rich-text-type", "text/html" ).put( "value", c[ 0 ] );
      if ( c[ 1 ].equals( "refused" ) ) {
        assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), c[ 0 ] );
      } else {
        assertNotNull( DocumentSave.save( blank, doc ), c[ 0 ] );
      }
    }
    // switching existing text to HTML checks it too
    byte[] blank = BlankReport.create( "Rich" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    ( (ObjectNode) el.get( "attributes" ) ).with( core ).put( "value", "<a href=\"vbscript:x\">x</a>" );
    byte[] plain = DocumentSave.save( blank, doc );
    ObjectNode later = DocumentSaveTest.doc( plain );
    ( (ObjectNode) PaletteInsertTest.details( later ).get( "children" ).get( 0 ).get( "attributes" ) ).with( core ).put( "rich-text-type", "text/html" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( plain, later ) );
  }
}
