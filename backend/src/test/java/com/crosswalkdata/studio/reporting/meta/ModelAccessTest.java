/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.repository.IMetadataDomainRepository;
import org.pentaho.studio.common.NoDataAccess;
import org.pentaho.studio.util.Json;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A model the user may not use and one that isn't there get the same answer (CWBA-472). */
class ModelAccessTest {
  private static Domain domain( String... models ) {
    Domain d = new Domain();
    d.setId( "sales.xmi" );
    for ( String id : models ) {
      LogicalModel m = new LogicalModel();
      m.setId( id );
      m.setPhysicalModel( new SqlPhysicalModel() );
      d.addLogicalModel( m );
    }
    return d;
  }

  /** A repository with {@code stored} as sales.xmi, which lets the user read models or not. */
  private static MetadataResource on( Domain stored, boolean mayRead ) {
    return new MetadataResource() {
      @Override
      protected IMetadataDomainRepository repo() {
        return (IMetadataDomainRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IMetadataDomainRepository.class },
          ( p, m, a ) -> "getDomain".equals( m.getName() ) ? ( "sales.xmi".equals( a[ 0 ] ) ? stored : null ) : "hasAccess".equals( m.getName() ) ? mayRead : null );
      }
    };
  }

  private static String refusal( MetadataResource r, String domain ) {
    return assertThrows( NoDataAccess.class, () -> r.readableDomain( domain, "SALES" ) ).getMessage();
  }

  @Test
  void theAnswerDoesntTellWhetherTheModelExists() {
    String missingDomain = refusal( on( domain(), true ), "other.xmi" );
    assertEquals( missingDomain, refusal( on( domain( "ORDERS" ), true ), "sales.xmi" ), "left out, or not there" );
    assertEquals( missingDomain, refusal( on( domain( "SALES" ), false ), "sales.xmi" ), "there, but not for this user" );
    assertFalse( missingDomain.contains( "xmi" ) );
  }

  @Test
  void aQueryIsRefusedTheSameWay() {
    assertThrows( NoDataAccess.class, () -> on( domain( "SALES" ), false ).runQuery( Json.parse( "{\"domain\":\"sales.xmi\",\"model\":\"SALES\",\"columns\":[]}" ) ) );
  }

  @Test
  void aModelTheUserMayReadIsFound() {
    Domain d = domain( "SALES" );
    assertSame( d, on( d, true ).readableDomain( "sales.xmi", "SALES" ) );
  }
}
