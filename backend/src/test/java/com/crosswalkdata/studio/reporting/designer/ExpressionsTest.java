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
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory;
import org.pentaho.reporting.engine.classic.core.elementfactory.TextFieldElementFactory;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** RD-2.3 (CWBA-241): formulas on any property, and what they may not compute (links, HTML, raw markup). */
class ExpressionsTest {
  static final String CORE = DocumentSaveTest.CORE;
  static final String HTML_NS = "http://reporting.pentaho.org/namespaces/engine/attributes/html";
  static final String FX = "org.pentaho.reporting.engine.classic.core.function.FormulaExpression";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
  }

  static ObjectNode formula( ObjectNode holder, String key, String formula ) {
    ObjectNode x = holder.putObject( key );
    x.put( "class", FX );
    x.putObject( "properties" ).put( "formula", formula );
    return x;
  }

  @Test
  void linksComputedByFormulasMustStartWithAFixedSafeStart() {
    for ( String ok : new String[] { "=\"https://example.com/order?id=\" & [ID]", "=CONCATENATE(\"/pentaho/api/repos/\"; [P]; \"/generatedContent\")",
      "=\"#row\" & [N]", "=\"mailto:\" & [EMAIL]", "=\"?region=\" & URLENCODE([R])", "=\"https://x.com\"" } ) {
      assertNull( LinkTargets.formulaReason( ok ), ok );
    }
    for ( String bad : new String[] { "=[URL]", "=IF([A]; \"https://x\"; \"javascript:alert(1)\")", "=\"java\" & \"script:alert(1)\"",
      "=\"javascript:alert(1)\"", "=OPENINMANTLETAB(\"x\"; \"/pentaho\")", "=DRILLDOWN(\"local-prpt\"; NA(); {\"a\"; 1})", "=LOWER(\"HTTPS://x\")",
      "=\"jav&#x09;ascript:\" & [X]", "=\"data:\" & [X]", "=\"abc\" & [X]", "=", "=[A] + 1" } ) {
      assertNotNull( LinkTargets.formulaReason( bad ), bad );
    }
  }

  @Test
  void theSaveAppliesTheRules() throws Exception {
    String[][] cases = {
      // { what, element type, rich text type or "", where the formula goes, formula, expected }
      { "a safe link formula", "label", "", "style:href-target", "=\"https://example.com/?id=\" & [ID]", "ok" },
      { "an unchecked link formula", "label", "", "style:href-target", "=[URL]", "refused" },
      { "a colour formula", "text-field", "", "style:paint", "=IF([A] < 0; \"#ff0000\"; \"#000000\")", "ok" },
      { "a visibility formula", "label", "", "style:visible", "=[A] > 0", "ok" },
      { "a text formula on a label", "label", "", "attr:value", "=\"Total: \" & [A]", "ok" },
      { "raw html by formula", "label", "", "html:onclick", "=\"alert(1)\"", "refused" },
      { "switching to html by formula", "label", "", "attr:rich-text-type", "=\"text/html\"", "refused" },
      { "html text by formula", "label", "text/html", "attr:value", "=\"<a href='\" & [U] & \"'>x</a>\"", "refused" },
    };
    for ( String[] c : cases ) {
      byte[] blank = BlankReport.create( "Expr" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), c[ 1 ], 0 );
      if ( !c[ 2 ].isEmpty() ) {
        ( (ObjectNode) el.get( "attributes" ) ).with( CORE ).put( "rich-text-type", c[ 2 ] ).put( "value", "<b>x</b>" );
      }
      String[] where = c[ 3 ].split( ":" );
      if ( where[ 0 ].equals( "style" ) ) {
        formula( (ObjectNode) el.get( "styleExpressions" ), where[ 1 ], c[ 4 ] );
      } else {
        formula( ( (ObjectNode) el.get( "attributeExpressions" ) ).with( where[ 0 ].equals( "html" ) ? HTML_NS : CORE ), where[ 1 ], c[ 4 ] );
      }
      if ( c[ 5 ].equals( "ok" ) ) {
        assertNotNull( DocumentSave.save( blank, doc ), c[ 0 ] );
      } else {
        assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), c[ 0 ] );
      }
    }
  }

  @Test
  void htmlRichTextOnlyOnLabels() throws Exception {
    for ( String[] c : new String[][] { { "label", "ok" }, { "text-field", "refused" }, { "message", "refused" } } ) {
      byte[] blank = BlankReport.create( "Rich" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), c[ 0 ], 0 );
      ( (ObjectNode) el.get( "attributes" ) ).with( CORE ).put( "rich-text-type", "text/html" );
      if ( c[ 1 ].equals( "ok" ) ) {
        assertNotNull( DocumentSave.save( blank, doc ), c[ 0 ] );
      } else {
        assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), c[ 0 ] );
      }
    }
    // a label whose text is a formula can't become HTML
    byte[] blank = BlankReport.create( "Rich" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    formula( ( (ObjectNode) el.get( "attributeExpressions" ) ).with( CORE ), "value", "=[A]" );
    ( (ObjectNode) el.get( "attributes" ) ).with( CORE ).put( "rich-text-type", "text/html" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ) );
  }

  /** Acceptance: a conditional colour and visibility set from the web work when the report runs, and in Report Designer's file. */
  @Test
  void conditionalColourAndVisibilityWorkInTheReport() throws Exception {
    MasterReport r = new MasterReport();
    DefaultTableModel data = new DefaultTableModel( new Object[] { "NAME", "AMOUNT" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return c == 0 ? String.class : Integer.class;
      }
    };
    data.addRow( new Object[] { "Loss", -5 } );
    data.addRow( new Object[] { "Gain", 10 } );
    r.setDataFactory( new TableDataFactory( "q", data ) );
    r.setQuery( "q" );
    TextFieldElementFactory tf = new TextFieldElementFactory();
    tf.setFieldname( "NAME" );
    tf.setMinimumWidth( 100f );
    tf.setMinimumHeight( 14f );
    r.getItemBand().addElement( tf.createElement() );
    LabelElementFactory lf = new LabelElementFactory();
    lf.setText( "POSITIVE" );
    lf.setX( 120f );
    lf.setMinimumWidth( 80f );
    lf.setMinimumHeight( 14f );
    r.getItemBand().addElement( lf.createElement() );
    byte[] stored = DocumentWriter.write( r );

    // what the web designer sends after two formulas are added from the property sheet
    ObjectNode doc = DocumentSaveTest.doc( stored );
    JsonNode band = PaletteInsertTest.details( doc ).get( "children" );
    formula( (ObjectNode) band.get( 0 ).get( "styleExpressions" ), "paint", "=IF([AMOUNT] < 0; \"#ff0000\"; \"#000000\")" );
    formula( (ObjectNode) band.get( 1 ).get( "styleExpressions" ), "visible", "=[AMOUNT] > 0" );
    byte[] saved = DocumentSave.save( stored, doc );

    // Report Designer reads them back as style expressions
    MasterReport reopened = DocumentIO.parse( saved );
    assertNotNull( reopened.getItemBand().getElement( 0 ).getStyleExpression( ElementStyleKeys.PAINT ) );
    assertNotNull( reopened.getItemBand().getElement( 1 ).getStyleExpression( ElementStyleKeys.VISIBLE ) );

    // and the report runs with them: the loss in red, POSITIVE only next to the gain
    reopened.setDataFactory( new TableDataFactory( "q", data ) );
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    HtmlReportUtil.createStreamHTML( reopened, out );
    String html = out.toString( "UTF-8" );
    assertTrue( html.contains( "Loss" ) && html.contains( "Gain" ), "both rows" );
    assertTrue( html.toLowerCase().contains( "#ff0000" ) || html.toLowerCase().contains( "color: red" ), "the loss is red" );
    assertEquals( 1, html.split( "POSITIVE", -1 ).length - 1, "POSITIVE is shown for the gain only" );
  }

  /** Review of #52: an image's source is fetched when the report runs, so it can't be computed by a formula. */
  @Test
  void imageSourcesCantBeComputedByFormulas() throws Exception {
    for ( String f : new String[] { "=\"http://169.254.169.254/latest/meta-data/\"", "=\"file:///etc/passwd\"", "=\"http://\" & [HOST] & \"/logo.png\"",
      "=\"https://example.com/logo.png\"" } ) {
      for ( String attr : new String[] { "value", "null-value" } ) {
        byte[] blank = BlankReport.create( "Img" );
        ObjectNode doc = DocumentSaveTest.doc( blank );
        ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "content", 0 );
        formula( ( (ObjectNode) el.get( "attributeExpressions" ) ).with( CORE ), attr, f );
        DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), attr + " = " + f );
        assertTrue( r.getMessage().contains( "fetches it when the report runs" ), r.getMessage() );
      }
    }
    // a fixed public image still works (through ImageValues)
    java.util.function.Function<String, java.net.InetAddress[]> real = ImageValues.resolver;
    ImageValues.resolver = h -> {
      try {
        return new java.net.InetAddress[] { java.net.InetAddress.getByAddress( h, new byte[] { 93, (byte) 184, (byte) 215, 14 } ) };
      } catch ( java.net.UnknownHostException e ) {
        throw new IllegalArgumentException( e );
      }
    };
    try {
      byte[] blank = BlankReport.create( "Img" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "content", 0 );
      PaletteInsertTest.core( el ).put( "value", "https://example.com/logo.png" );
      assertNotNull( DocumentSave.save( blank, doc ) );
    } finally {
      ImageValues.resolver = real;
    }
  }

  @Test
  void aMorphCantCarryAFormulaOntoAnImageSource() throws Exception {
    // a label whose text is a formula, saved; then morphed into an image (the formula would become its source)
    byte[] blank = BlankReport.create( "Morph" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    formula( ( (ObjectNode) el.get( "attributeExpressions" ) ).with( CORE ), "value", "=\"http://169.254.169.254/\" & [P]" );
    byte[] stored = DocumentSave.save( blank, doc );
    ObjectNode later = DocumentSaveTest.doc( stored );
    ObjectNode got = (ObjectNode) PaletteInsertTest.details( later ).get( "children" ).get( 0 );
    got.put( "type", "content" );
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, later ) );
    assertTrue( r.getMessage().contains( "image source" ), r.getMessage() );
  }
}
