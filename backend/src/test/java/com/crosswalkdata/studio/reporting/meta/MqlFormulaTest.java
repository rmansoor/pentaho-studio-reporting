/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.util.Json;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MqlFormulaTest {
  private static final String R = MqlFormula.ref( "BC_ORDERS", "BC_ORDERS_STATUS" );

  @Test
  void equalsSingleAndIn() {
    assertEquals( "[BC_ORDERS.BC_ORDERS_STATUS] = \"Shipped\"",
      MqlFormula.build( R, "EQUAL", List.of( "Shipped" ), MqlFormula.Kind.STRING ) );
    assertEquals( "IN([BC_ORDERS.BC_ORDERS_STATUS];\"A\";\"B\")",
      MqlFormula.build( R, "IN", List.of( "A", "B" ), MqlFormula.Kind.STRING ) );
    assertEquals( "NOT(IN([BC_ORDERS.BC_ORDERS_STATUS];\"A\";\"B\"))",
      MqlFormula.build( R, "NOT_IN", List.of( "A", "B" ), MqlFormula.Kind.STRING ) );
  }

  @Test
  void quotesAreEscapedNotInjected() {
    assertEquals( "[BC_ORDERS.BC_ORDERS_STATUS] = \"x\"\") OR TRUE() OR (\"\"\"",
      MqlFormula.build( R, "EQUAL", List.of( "x\") OR TRUE() OR (\"" ), MqlFormula.Kind.STRING ) );
  }

  @Test
  void numericAndDateValidation() {
    assertEquals( "AND([BC_ORDERS.BC_ORDERS_STATUS] >= 10;[BC_ORDERS.BC_ORDERS_STATUS] <= 20.5)",
      MqlFormula.build( R, "BETWEEN", List.of( "10", "20.5" ), MqlFormula.Kind.NUMERIC ) );
    assertThrows( Json.BadRequest.class,
      () -> MqlFormula.build( R, "GT", List.of( "1; TRUE()" ), MqlFormula.Kind.NUMERIC ) );
    assertEquals( "[BC_ORDERS.BC_ORDERS_STATUS] < DATEVALUE(\"2004-01-31\")",
      MqlFormula.build( R, "LT", List.of( "2004-01-31T00:00:00" ), MqlFormula.Kind.DATE ) );
  }

  @Test
  void nullOps() {
    assertEquals( "ISNA([BC_ORDERS.BC_ORDERS_STATUS])", MqlFormula.build( R, "IS_NULL", List.of(), MqlFormula.Kind.STRING ) );
    assertEquals( "NOT(ISNA([BC_ORDERS.BC_ORDERS_STATUS]))",
      MqlFormula.build( R, "NOT_NULL", null, MqlFormula.Kind.STRING ) );
  }

  @Test
  void illegalReferencesRejected() {
    assertThrows( Json.BadRequest.class, () -> MqlFormula.ref( "A]", "B" ) );
  }
}
