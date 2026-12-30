/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;

import javax.swing.table.TableModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * RD-7.1: the designer's queries run as whoever asked. They run on a thread of their own, which inherits the
 * platform's session when it is created: with a pooled thread, the second user's query ran as the first user.
 */
class QuerySessionTest {
  static final List<String> RAN_AS = Collections.synchronizedList( new ArrayList<>() );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @AfterEach
  void reset() {
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
    PentahoSessionHolder.removeSession();
    RAN_AS.clear();
  }

  static IPentahoSession session( String user ) {
    return (IPentahoSession) java.lang.reflect.Proxy.newProxyInstance( QuerySessionTest.class.getClassLoader(), new Class<?>[] { IPentahoSession.class },
      ( p, m, a ) -> m.getName().equals( "getName" ) ? user : null );
  }

  public static class WhoAmI extends TableDataFactory {
    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TableDataFactory.class.getName() );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      RAN_AS.add( PentahoSessionHolder.getSession().getName() );
      return super.queryData( query, parameters );
    }
  }

  @Test
  void eachQueryRunsAsItsCaller() {
    DesignerFields.queryable = c -> true;
    for ( String user : new String[] { "suzy", "pat", "admin" } ) {
      PentahoSessionHolder.setSession( session( user ) );
      DesignerFields.preview( DesignerFieldsTest.report( new WhoAmI() ), "q", 5 );
    }
    assertEquals( List.of( "suzy", "pat", "admin" ), RAN_AS );
  }
}
