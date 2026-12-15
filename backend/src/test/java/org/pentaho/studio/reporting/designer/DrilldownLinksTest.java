package org.pentaho.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.3 (CWBA-261): drill-down links into this server, to reports the author can open, or to allowed addresses. */
class DrilldownLinksTest {
  static final Set<String> CAN_OPEN = Set.of( "/public/Steel Wheels/Reports/Inventory.prpt", "/steel-wheels/reports/Inventory.prpt",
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
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\" | \"line\"; [PRODUCTLINE] | \"note\"; \"it\"\"s\"})" ) );
    // a web address
    assertNull( why( "=DRILLDOWN(\"generic-url\"; \"https://example.com/orders\"; {\"id\"; [ORDERNUMBER]})" ) );
  }

  @Test
  void whatCantBeCheckedOrOpenedIsRefused() {
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; \"/home/admin/Secret.prpt\"})" ).contains( "isn't a report you can open" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {\"::pentaho-path\"; [PATH]})" ).contains( "fixed target" ) );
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
