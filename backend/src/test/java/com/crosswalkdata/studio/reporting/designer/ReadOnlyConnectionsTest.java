/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Review of #57: the designer's SQL runs on read-only connections, rolled back when closed. The connection rules are
 * studio-common's ReadOnlyJdbc (CWBA-334), tested there; this checks the engine adapter and that the designer uses it.
 */
class ReadOnlyConnectionsTest {
  static final List<String> CALLS = new ArrayList<>();

  public static class Recording implements ConnectionProvider {
    @Override
    public Connection createConnection( String user, String password ) {
      return (Connection) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { Connection.class }, ( p, m, a ) -> {
        CALLS.add( m.getName() + ( a == null ? "" : java.util.Arrays.toString( a ) ) );
        switch ( m.getName() ) {
          case "isClosed": return false;
          case "getAutoCommit": return false;
          default: return null;
        }
      } );
    }

    @Override
    public Object getConnectionHash() {
      return "h";
    }
  }

  @Test
  void connectionsAreReadOnlyNeverCommittedAndRolledBack() throws Exception {
    CALLS.clear();
    ConnectionProvider p = ReadOnlyConnections.wrap( new Recording() );
    assertSame( p, ReadOnlyConnections.wrap( p ), "wrapped once" );
    assertEquals( "h", p.getConnectionHash() );
    Connection c = p.createConnection( "u", "p" );
    assertEquals( List.of( "setReadOnly[true]", "setAutoCommit[false]" ), CALLS );
    c.setReadOnly( false );
    c.setAutoCommit( true );
    c.commit();
    c.createStatement();
    c.close();
    assertEquals( List.of( "setReadOnly[true]", "setAutoCommit[false]", "createStatement", "isClosed", "rollback", "close" ), CALLS );
  }

  @Test
  void theDesignerRunsSqlOnReadOnlyConnections() throws Exception {
    CALLS.clear();
    org.pentaho.reporting.engine.classic.core.ClassicEngineBoot.getInstance().start();
    org.pentaho.reporting.engine.classic.core.MasterReport r = new org.pentaho.reporting.engine.classic.core.MasterReport();
    org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory df =
      new org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory( new Recording() );
    df.setQuery( "q", "SELECT 1" );
    r.setDataFactory( df );
    r.setQuery( "q" );
    DesignerFields.preview( r, "q", 10 ); // the recording connection has no statements; the run fails after connecting
    assertTrue( CALLS.size() >= 2 && CALLS.get( 0 ).equals( "setReadOnly[true]" ) && CALLS.get( 1 ).equals( "setAutoCommit[false]" ), CALLS.toString() );
    assertTrue( CALLS.contains( "rollback" ) && CALLS.indexOf( "rollback" ) < CALLS.lastIndexOf( "close" ), CALLS.toString() );
  }
}
