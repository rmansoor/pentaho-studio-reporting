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
  static void boot() {
    ClassicEngineBoot.getInstance().start();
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
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[\"::pentaho-path\"; \"/public/Steel Wheels/Reports/Inventory.prpt\"] | [\"line\"; [PRODUCTLINE]]})" ) );
    assertNull( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[\"::pentaho-path\"; \"/home/suzy/Orders.xtable\"] | [\"Region\"; [REGION] & \"\"]})" ) );
    // Report Designer 3.x, as the Steel Wheels samples have them: solution / path / name
    assertNull( why( "=DRILLDOWN(\"local-prpt\"; NA(); {\"::TabName\"; [PRODUCTNAME] | \"::TabActive\"; TRUE() | \"solution\"; \"steel-wheels\" | "
      + "\"path\"; \"reports\" | \"name\"; \"Inventory.prpt\" | \"line\"; [PRODUCTLINE]})" ) );
    // a web address
    assertNull( why( "=DRILLDOWN(\"generic-url\"; \"https://example.com/orders\"; {[\"id\"; [ORDERNUMBER]]})" ) );
  }

  @Test
  void whatCantBeCheckedOrOpenedIsRefused() {
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[\"::pentaho-path\"; \"/home/admin/Secret.prpt\"]})" ).contains( "isn't a report you can open" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[\"::pentaho-path\"; [PATH]]})" ).contains( "fixed target" ) );
    assertTrue( why( "=DRILLDOWN(\"local-sugar\"; NA(); {[\"::pentaho-path\"; \"/public/run.xaction\"]})" ).contains( "isn't one" ) );
    assertTrue( why( "=DRILLDOWN(\"local-analyzer\"; NA(); {\"name\"; \"x.xanalyzer\"})" ).contains( "local-analyzer isn't one of them" ) );
    assertTrue( why( "=DRILLDOWN(\"generic-url\"; \"javascript:alert(1)\"; {})" ).contains( "fixed address" ) );
    assertTrue( why( "=DRILLDOWN(\"generic-url\"; [URL]; {})" ).contains( "fixed address" ) );
    // other link formulas keep their rule
    assertNull( why( "=\"https://example.com/?id=\" & [ID]" ) );
    assertNotNull( why( "=[URL]" ) );
  }
}
