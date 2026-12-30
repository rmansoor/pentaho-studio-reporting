/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.3 (CWBA-261): drill-down links into this server, to reports the author can open, or to allowed addresses. */
class DrilldownLinksTest {
  static final Set<String> CAN_OPEN = Set.of( "/public/Steel Wheels/Reports/Inventory.prpt", "/steel-wheels/reports/Inventory.prpt", "/home/suzy/My Orders.xtable",
    "/home/suzy/Orders.xtable", "/home/suzy/Board.xboard" );

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
  }

  @AfterEach
  void reset() {
    LinkTargets.readable = p -> false;
  }

  static String why( String formula ) {
    LinkTargets.readable = CAN_OPEN::contains;
    return LinkTargets.formulaReason( formula );
  }

  @Test
  void drillDownsToReportsTheAuthorCanOpen() {
    // what the designer writes
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\" | \"line\"; [PRODUCTLINE]})" ) );
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/suzy/Orders.xtable\" | \"Region\"; [REGION] & \"\"})" ) );
    // Report Designer 3.x, as the Steel Wheels samples have them: solution / path / name
    assertNull( why( "=DRILLDOWN(\"local-prpt\"; NA(); {\"::TabName\"; [PRODUCTNAME] | \"::TabActive\"; TRUE() | \"solution\"; \"steel-wheels\" | "
      + "\"path\"; \"reports\" | \"name\"; \"Inventory.prpt\" | \"line\"; [PRODUCTLINE]})" ) );
    // exactly what the designer's link editor writes (links.test.ts WRITTEN)
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/Steel%20Wheels/Reports/Inventory.prpt\" | \"line\"; [PRODUCTLINE] | \"note\"; \"it\"\"s\"})" ) );
    assertNull( why( "=DRILLDOWN(\"generic-url\"; ENV(\"pentahoBaseURL\") & \"api/repos/:home:suzy:My%20Orders.xtable/xtable.view\"; {\"Region\"; [REGION]})" ) );
    // a web address
    assertNull( why( "=DRILLDOWN(\"generic-url\"; \"https://example.com/orders\"; {\"id\"; [ORDERNUMBER]})" ) );
  }

  /** The href the engine writes for a link formula, rendering one row to HTML. */
  static String href( String formula ) throws Exception {
    org.pentaho.reporting.engine.classic.core.MasterReport r = ReportPreviewTest.report( 1 );
    r.getReportConfiguration().setConfigProperty( "org.pentaho.reporting.engine.classic.core.environment.pentahoBaseURL", "http://server/pentaho/" );
    org.pentaho.reporting.engine.classic.core.Element e = (org.pentaho.reporting.engine.classic.core.Element) r.getItemBand().getElement( 0 );
    org.pentaho.reporting.engine.classic.core.function.FormulaExpression x = new org.pentaho.reporting.engine.classic.core.function.FormulaExpression();
    x.setFormula( formula );
    e.setStyleExpression( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.HREF_TARGET, x );
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil.createStreamHTML( r, out );
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "href=\"([^\"]*)\"" ).matcher( out.toString( java.nio.charset.StandardCharsets.UTF_8 ) );
    assertTrue( m.find(), "the engine wrote a link for " + formula );
    return m.group( 1 ).replace( "&amp;", "&" );
  }

  @Test
  void eachKindOfLinkOpensWhatWasChecked() throws Exception {
    // review of #81: evaluate one of each with the engine and compare with the checked target
    String sugar = "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\" | \"line\"; [NAME]})";
    assertNull( why( sugar ) );
    assertTrue( href( sugar ).startsWith( "http://server/pentaho/api/repos/:public:Steel Wheels:Reports:Inventory.prpt/viewer?" ), href( sugar ) );
    assertTrue( href( sugar ).contains( "line=row0." ), href( sugar ) );

    String prpt = "=DRILLDOWN(\"local-prpt\"; NA(); {\"solution\"; \"steel-wheels\" | \"path\"; \"reports\" | \"name\"; \"Inventory.prpt\" | \"line\"; [NAME]})";
    assertNull( why( prpt ) );
    String h = href( prpt );
    assertTrue( h.startsWith( "http://server/pentaho/content/reporting/reportviewer/report.html?" ) && h.contains( "solution=steel-wheels" )
      && h.contains( "path=reports" ) && h.contains( "name=Inventory.prpt" ), h );

    String studio = "=DRILLDOWN(\"generic-url\"; ENV(\"pentahoBaseURL\") & \"api/repos/:home:suzy:Orders.xtable/xtable.view\"; {\"Region\"; [NAME]})";
    assertNull( why( studio ) );
    assertEquals( "http://server/pentaho/api/repos/:home:suzy:Orders.xtable/xtable.view?Region=row0.", href( studio ) );

    String web = "=DRILLDOWN(\"generic-url\"; \"https://example.com/orders\"; {\"id\"; [NAME]})";
    assertNull( why( web ) );
    assertEquals( "https://example.com/orders?id=row0.", href( web ) );
  }

  @Test
  void aTargetTheEngineReadsElsewhereIsRefused() throws Exception {
    // a computed target row ahead of a fixed one: the engine opens the first with a value
    String twice = "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; [NAME] | \"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\"})";
    assertTrue( href( twice ).contains( "api/repos/row0./viewer" ), "the engine opens the computed one" );
    assertTrue( why( twice ).contains( "can't be computed" ), why( twice ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\" | \"::pentaho-path\"; \"/home/suzy/Orders.xtable\"})" )
      .contains( "given twice" ) );
    // a computed name can turn into a target entry
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[NAME]; \"/home/admin/Secret.prpt\" | \"::pentaho-path\"; \"/home/suzy/Orders.xtable\"})" ).contains( "name must be fixed" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); [PARAMS])" ).contains( "not computed" ) );
    // the target in the place the profile doesn't read
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; \"/public/Steel Wheels/Reports/Inventory.prpt\"; {\"line\"; [NAME]})" ).contains( "::pentaho-path" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"solution\"; \"steel-wheels\" | \"name\"; \"Inventory.prpt\"})" ).contains( "::pentaho-path" ) );
    assertTrue( why( "=DRILLDOWN(\"local-prpt\"; NA(); {\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\"})" ).contains( "solution, path and name" ) );
    // a server address other than a repository file's viewer
    assertNotNull( why( "=DRILLDOWN(\"generic-url\"; ENV(\"pentahoBaseURL\") & \"api/system/refresh\"; {\"a\"; 1})" ) );
    assertNotNull( why( "=DRILLDOWN(\"generic-url\"; ENV(\"pentahoBaseURL\") & \"api/repos/:home:suzy:Orders.xtable/prpt.view\"; {\"a\"; 1})" ) );
    assertTrue( why( "=DRILLDOWN(\"generic-url\"; ENV(\"pentahoBaseURL\") & \"api/repos/:home:admin:Secret.prpt/viewer\"; {\"a\"; 1})" ).contains( "can open" ) );
    // a ":"-style or encoded target is the same file
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \":public:Steel%20Wheels:Reports:Inventory.prpt\"})" ) );
    assertNotNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/suzy/../admin/Secret.prpt\"})" ) );
  }

  @Test
  void whatCantBeCheckedOrOpenedIsRefused() {
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/admin/Secret.prpt\"})" ).contains( "isn't a report you can open" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; [PATH]})" ).contains( "can't be computed" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/run.xaction\"})" ).contains( "isn't one" ) );
    assertTrue( why( "=DRILLDOWN(\"local-analyzer\"; NA(); {\"name\"; \"x.xanalyzer\"})" ).contains( "local-analyzer isn't one of them" ) );
    assertTrue( why( "=DRILLDOWN(\"generic-url\"; \"javascript:alert(1)\"; {\"a\"; 1})" ).contains( "fixed address" ) );
    assertTrue( why( "=DRILLDOWN(\"generic-url\"; [URL]; {\"a\"; 1})" ).contains( "fixed address" ) );
    // other link formulas keep their rule
    assertNull( why( "=\"https://example.com/?id=\" & [ID]" ) );
    assertNotNull( why( "=[URL]" ) );
  }

  @Test
  void aDrillDownSavesOnlyWhenItsTargetCanBeOpened() throws Exception {
    byte[] blank = BlankReport.create( "Links" );
    com.fasterxml.jackson.databind.node.ObjectNode doc = DocumentSaveTest.doc( blank );
    com.fasterxml.jackson.databind.node.ObjectNode label = PaletteInsertTest.insert(
      (com.fasterxml.jackson.databind.node.ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    label.with( "styleExpressions" ).putObject( "href-target" ).put( "class", "org.pentaho.reporting.engine.classic.core.function.FormulaExpression" )
      .putObject( "properties" ).put( "formula", "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/suzy/Orders.xtable\" | \"Region\"; \"East\"})" );
    label.with( "styles" ).put( "href-title", "Open the orders" ).put( "href-html-window", "_blank" );
    LinkTargets.readable = p -> false;
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ) );
    assertTrue( r.getMessage().contains( "isn't a report you can open" ), r.getMessage() );
    LinkTargets.readable = CAN_OPEN::contains;
    com.fasterxml.jackson.databind.JsonNode saved = PaletteInsertTest.details( DocumentSaveTest.doc( DocumentSave.save( blank, doc ) ) ).get( "children" ).get( 0 );
    assertTrue( saved.at( "/styleExpressions/href-target/properties/formula" ).asText().contains( "/home/suzy/Orders.xtable" ) );
    assertEquals( "_blank", saved.at( "/styles/href-html-window" ).asText() );
  }
}
