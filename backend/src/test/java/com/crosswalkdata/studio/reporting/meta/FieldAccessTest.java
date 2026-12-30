/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.repository.IMetadataDomainRepository;
import org.pentaho.studio.util.Json;

import java.lang.reflect.Proxy;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-530: a report with a field the reader may not see, or that was removed from the model, is refused with one
 * message that says what to do and doesn't name the field; not "Something went wrong: Unknown column …".
 */
class FieldAccessTest {
  /** sales.xmi with the model SALES, whose category ORDERS has only the column STATUS for this user. */
  private static MetadataResource sales() {
    Domain d = new Domain();
    d.setId( "sales.xmi" );
    LogicalModel m = new LogicalModel();
    m.setId( "SALES" );
    m.setPhysicalModel( new SqlPhysicalModel() );
    Category c = new Category();
    c.setId( "ORDERS" );
    LogicalColumn status = new LogicalColumn();
    status.setId( "STATUS" );
    c.addLogicalColumn( status );
    m.addCategory( c );
    d.addLogicalModel( m );
    return new MetadataResource() {
      @Override
      protected IMetadataDomainRepository repo() {
        return (IMetadataDomainRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IMetadataDomainRepository.class },
          ( p, x, a ) -> "getDomain".equals( x.getName() ) ? ( "sales.xmi".equals( a[ 0 ] ) ? d : null ) : "hasAccess".equals( x.getName() ) ? true : null );
      }
    };
  }

  private static final String AS_COLUMN = "{\"domain\":\"sales.xmi\",\"model\":\"SALES\",\"columns\":[{\"column\":\"STATUS\"},{\"column\":\"LC_ALLOWED_AMOUNT\"}]}";
  private static final String IN_A_FILTER = "{\"domain\":\"sales.xmi\",\"model\":\"SALES\",\"columns\":[{\"column\":\"STATUS\"}],"
    + "\"filters\":[{\"column\":\"LC_ALLOWED_AMOUNT\",\"op\":\"GT\",\"values\":[\"5\"]}]}";

  @Test
  void aFieldTheReaderCantSeeIsRefusedWithoutItsName() {
    for ( String q : new String[] { AS_COLUMN, IN_A_FILTER } ) {
      NoFieldAccess e = assertThrows( NoFieldAccess.class, () -> sales().buildQuery( Json.parse( q ), new java.util.LinkedHashMap<>(), true ), q );
      assertFalse( e.getMessage().contains( "LC_ALLOWED_AMOUNT" ), e.getMessage() );
      assertFalse( e.getMessage().toLowerCase( Locale.ROOT ).contains( "unknown column" ) );
    }
  }

  /** The endpoints answer a SecurityException as a 403 with its message, which the pages show as a notice, not a fault. */
  @Test
  void aRunIsRefusedNotFailed() {
    SecurityException e = assertThrows( SecurityException.class, () -> sales().runQuery( Json.parse( AS_COLUMN ) ) );
    assertTrue( e.getMessage().contains( "Ask an administrator" ), e.getMessage() );
    assertFalse( e.getMessage().contains( "LC_ALLOWED_AMOUNT" ), e.getMessage() );
  }

  @Test
  void removedAndHiddenGetTheSameWordsInBothLanguages() {
    assertEquals( "This report uses a field you can't see, or that was removed from its data model. Ask an administrator.", NoFieldAccess.text( Locale.ENGLISH ) );
    assertTrue( NoFieldAccess.text( Locale.GERMAN ).startsWith( "Dieser Bericht verwendet ein Feld" ) );
    assertEquals( NoFieldAccess.text( Locale.US ), NoFieldAccess.text( null ) );
  }
}
