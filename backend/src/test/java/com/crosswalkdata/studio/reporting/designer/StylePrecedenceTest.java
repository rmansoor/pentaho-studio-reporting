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
import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.style.ResolverStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.resolver.SimpleStyleResolver;
import com.crosswalkdata.studio.reporting.designer.layout.DesignLayout;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Which of two rules gives a label its style when they disagree (review of CWBA-267). The desktop Report Designer
 * shows rules only in its preview, which runs the engine (its canvas resolves an element's own styles, without rules);
 * the server's preview runs the same engine; the web designer's layout names the same value.
 */
class StylePrecedenceTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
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

  /** A blank report with a label of class big, and the rules given (selector, font-size), in this order. */
  private static byte[] report( String[]... rules ) throws Exception {
    byte[] blank = BlankReport.create( "Precedence" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode header = SubReportInsertTest.band( doc, "report-header" ).withArray( "children" );
    PaletteInsertTest.boot();
    ObjectNode label = PaletteInsertTest.insert( header, "label", 0 );
    ObjectNode core = (ObjectNode) label.get( "attributes" ).get( CORE );
    core.put( "value", "Which size" ).put( "style-class", "big" );
    for ( String[] r : rules ) {
      ( (ArrayNode) doc.get( StyleSheets.FIELD ).get( "rules" ) ).addObject().put( "selectors", r[ 0 ] ).putObject( "styles" ).put( "font-size", r[ 1 ] );
    }
    return DocumentSave.save( blank, doc );
  }

  private static String printed( byte[] prpt ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "precedence", 0, ReportPreviewTest.PLENTY ) ) {
      String html = ReportPreview.render( prpt, null, 0, run, Locale.US ).path( "html" ).asText();
      return StyleSheetsTest.cssOf( html, "Which size" ).replaceAll( "(?s).*font-size:(\\d+)pt.*", "$1" );
    }
  }

  private static String laidOut( byte[] prpt ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    JsonNode ruled = DesignLayout.layout( r ).path( "ruled" );
    return ruled.elements().next().path( "font-size" ).path( "value" ).asText();
  }

  /** What the desktop designer's canvas shows: the label's own styles, resolved without the report's rules. */
  private static Object canvas( byte[] prpt ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    ReportElement label = r.getReportHeader().getElement( 0 );
    ResolverStyleSheet s = new ResolverStyleSheet();
    new SimpleStyleResolver( true ).resolve( label, s );
    return s.getStyleProperty( TextStyleKeys.FONTSIZE );
  }

  /**
   * A class rule and a type rule for the same style: CSS gives the class rule (30), the engine gives the type rule
   * (12), in either order. The engine keeps a value only while no lighter rule sets it (CSSStyleResolver
   * performSelectionStep). The web designer names what the report prints; the desktop canvas shows neither.
   */
  @Test
  void theLighterRuleWins() throws Exception {
    byte[] classFirst = report( new String[] { ".big", "30" }, new String[] { "label", "12" } );
    byte[] typeFirst = report( new String[] { "label", "12" }, new String[] { ".big", "30" } );
    assertEquals( "12", printed( classFirst ) );
    assertEquals( "12", printed( typeFirst ) );
    assertEquals( "12", laidOut( classFirst ) );
    assertEquals( "12", laidOut( typeFirst ) );
    assertEquals( 10, ( (Number) canvas( classFirst ) ).intValue(), "the desktop canvas resolves no rules" );
  }

  /** Two rules of the same weight: CSS gives the later one (12), the engine the first one (30). */
  @Test
  void amongEqualRulesTheFirstWins() throws Exception {
    byte[] two = report( new String[] { ".big", "30" }, new String[] { ".big", "12" } );
    assertEquals( "30", printed( two ) );
    assertEquals( "30", laidOut( two ) );
  }
}
