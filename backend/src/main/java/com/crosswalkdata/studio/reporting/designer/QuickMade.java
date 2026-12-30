/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.ExpressionCollection;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What Quick made in a document that the browser holds (CWBA-384): the printed date, the user's name, cut-offs worked
 * out from the data and the like are others when the report is made again for the next call. With this, such an old value
 * is told from one the author set, and gets the new value. It travels in the document as one opaque text, a short
 * checksum of each value.
 * <p>
 * It only says which of the sender's own values to bring up to date. What counts as edited by hand is decided afterwards,
 * from what the server made itself.
 */
final class QuickMade {
  private static final int LENGTH = 8;
  private static final int MAX_LENGTH = QuickPrint.MAX_ELEMENTS * 100 * LENGTH;

  private QuickMade() {
  }

  static String of( QuickPrint p ) {
    StringBuilder out = new StringBuilder();
    p.elements.forEach( ( id, n ) -> n.properties.forEach( ( k, v ) -> out.append( sum( id, k, v ) ) ) );
    p.functions.forEach( ( f, v ) -> out.append( sum( "function", f, v ) ) );
    p.parameters.forEach( ( f, v ) -> out.append( sum( "parameter", f, v ) ) );
    return out.append( sum( "data", "", p.data ) ).toString();
  }

  private static String sum( String id, String key, String value ) {
    try {
      byte[] d = MessageDigest.getInstance( "SHA-256" ).digest( ( id + '\n' + key + '\n' + value ).getBytes( StandardCharsets.UTF_8 ) );
      return Base64.getUrlEncoder().encodeToString( Arrays.copyOf( d, 6 ) );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /**
   * Gives every value that Quick made for the document, and that the author left as it was, the value it has in
   * {@code fresh}.
   *
   * @param generated what {@code report} will be compared with
   * @return false when {@code fresh} has a hand edit in such a place, so that another one is needed; nothing is changed then
   */
  static boolean refresh( MasterReport report, String made, MasterReport fresh, QuickPrint generated ) {
    if ( made == null || made.length() > MAX_LENGTH ) {
      return true;
    }
    Set<String> sums = new HashSet<>();
    for ( int i = 0; i + LENGTH <= made.length(); i += LENGTH ) {
      sums.add( made.substring( i, i + LENGTH ) );
    }
    QuickPrint mine = QuickPrint.of( report );
    QuickPrint now = QuickPrint.of( fresh );
    Set<QuickEdits.Change> old = new HashSet<>();
    for ( String id : mine.elements.keySet() ) {
      QuickPrint.Node n = now.elements.get( id );
      if ( n == null || !generated.elements.containsKey( id ) ) {
        continue;
      }
      mine.elements.get( id ).properties.forEach( ( k, v ) -> {
        if ( !v.equals( generated.elements.get( id ).properties.get( k ) ) && !k.endsWith( " class" ) && sums.contains( sum( id, k, v ) ) ) {
          old.add( new QuickEdits.Change( id, k ) );
        }
      } );
    }
    Set<String> functions = old( "function", mine.functions, generated.functions, sums );
    Set<String> parameters = old( "parameter", mine.parameters, generated.parameters, sums );
    boolean data = !mine.data.equals( generated.data ) && sums.contains( sum( "data", "", mine.data ) );
    if ( old.stream().anyMatch( c -> !Objects.equals( now.elements.get( c.id ).properties.get( c.key ), generated.elements.get( c.id ).properties.get( c.key ) ) )
      || functions.stream().anyMatch( f -> !generated.functions.get( f ).equals( now.functions.get( f ) ) )
      || parameters.stream().anyMatch( p -> !generated.parameters.get( p ).equals( now.parameters.get( p ) ) )
      || data && !now.data.equals( generated.data ) ) {
      return false;
    }
    ObjectNode meta = ReportSettings.read( report );
    ObjectNode edited = meta.deepCopy();
    ObjectNode from = ReportSettings.read( fresh );
    for ( QuickEdits.Change c : old ) {
      QuickPrint.Node to = mine.elements.get( c.id );
      if ( c.key.startsWith( "meta " ) ) {
        edited.set( c.key.substring( 5 ), from.get( c.key.substring( 5 ) ) );
      } else if ( "fields".equals( c.key ) ) {
        ( (RelationalGroup) to.element ).setFieldsArray( ( (RelationalGroup) now.elements.get( c.id ).element ).getFieldsArray() );
      } else {
        QuickEdits.put( now.elements.get( c.id ).element, to.element, c.key );
      }
    }
    ReportSettings.apply( report, meta, edited );
    if ( !functions.isEmpty() ) {
      ExpressionCollection out = new ExpressionCollection();
      for ( Expression x : report.getExpressions().getExpressions() ) {
        Expression y = functions.contains( x.getName() ) ? fresh.getExpressions().get( x.getName() ) : null;
        out.add( y == null ? x : y.getInstance() );
      }
      report.setExpressions( out );
    }
    if ( !parameters.isEmpty() && report.getParameterDefinition() instanceof DefaultParameterDefinition ) {
      DefaultParameterDefinition out = new DefaultParameterDefinition();
      out.setValidator( ( (DefaultParameterDefinition) report.getParameterDefinition() ).getValidator() );
      for ( ParameterDefinitionEntry p : report.getParameterDefinition().getParameterDefinitions() ) {
        out.addParameterDefinition( parameters.contains( p.getName() ) ? entry( fresh, p ) : p );
      }
      report.setParameterDefinition( out );
    }
    if ( data ) {
      report.setDataFactory( fresh.getDataFactory() );
      report.setQuery( fresh.getQuery() );
      report.setQueryLimit( fresh.getQueryLimit() );
      report.setQueryTimeout( fresh.getQueryTimeout() );
    }
    return true;
  }

  private static Set<String> old( String kind, java.util.Map<String, String> mine, java.util.Map<String, String> generated, Set<String> sums ) {
    Set<String> out = new HashSet<>();
    mine.forEach( ( name, v ) -> {
      if ( generated.containsKey( name ) && !v.equals( generated.get( name ) ) && sums.contains( sum( kind, name, v ) ) ) {
        out.add( name );
      }
    } );
    return out;
  }

  private static ParameterDefinitionEntry entry( MasterReport fresh, ParameterDefinitionEntry old ) {
    for ( ParameterDefinitionEntry p : fresh.getParameterDefinition().getParameterDefinitions() ) {
      if ( p.getName().equals( old.getName() ) ) {
        return p;
      }
    }
    return old;
  }
}
