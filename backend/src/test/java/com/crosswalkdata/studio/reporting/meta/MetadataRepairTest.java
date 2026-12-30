/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.model.SqlPhysicalTable;
import org.pentaho.metadata.model.concept.types.TargetTableType;
import org.pentaho.studio.util.Json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MetadataRepairTest {
  @Test
  void stripsTrailingSemicolonsOnly() {
    assertEquals( "select * from customers", MetadataResource.stripTrailingSemicolons( "select * from customers;" ) );
    assertEquals( "select * from customers", MetadataResource.stripTrailingSemicolons( "select * from customers;\n" ) );
    assertEquals( "select * from customers", MetadataResource.stripTrailingSemicolons( "select * from customers ; ;  \r\n" ) );
    String clean = "select ';' as x from t\n";
    assertSame( clean, MetadataResource.stripTrailingSemicolons( clean ) );
    assertEquals( null, MetadataResource.stripTrailingSemicolons( null ) );
  }

  @Test
  void repairsInlineSqlTablesInDomain() {
    Domain d = new Domain();
    d.setId( "customers.xmi" );
    SqlPhysicalModel pm = new SqlPhysicalModel();
    SqlPhysicalTable inline = new SqlPhysicalTable( pm );
    inline.setId( "INLINE" );
    inline.setTargetTableType( TargetTableType.INLINE_SQL );
    inline.setTargetTable( "select * from customers;\n" );
    SqlPhysicalTable named = new SqlPhysicalTable( pm );
    named.setId( "NAMED" );
    named.setTargetTableType( TargetTableType.TABLE );
    named.setTargetTable( "odd;name" );
    pm.addPhysicalTable( inline );
    pm.addPhysicalTable( named );
    d.addPhysicalModel( pm );
    MetadataResource.repairInlineSql( d );
    assertEquals( "select * from customers", inline.getTargetTable() );
    assertEquals( "odd;name", named.getTargetTable() );
  }

  @Test
  void referencesAllowSpacesButNotDelimiters() {
    assertEquals( "[UI sales.LC_UI_sales_MONTH]", MqlFormula.ref( "UI sales", "LC_UI_sales_MONTH" ) );
    assertThrows( Json.BadRequest.class, () -> MqlFormula.ref( "A]", "B" ) );
    assertThrows( Json.BadRequest.class, () -> MqlFormula.ref( "A.B", "C" ) );
    assertThrows( Json.BadRequest.class, () -> MqlFormula.ref( "A\"", "C" ) );
    assertThrows( Json.BadRequest.class, () -> MqlFormula.ref( "A", "C\n" ) );
  }
}
