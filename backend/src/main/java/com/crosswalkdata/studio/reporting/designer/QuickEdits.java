/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * What an author changed by hand in a report made from Quick settings (CWBA-384): how the stored {@link QuickPrint}
 * differs from the report. Fonts, colours, formats, widths and the like ({@link #changes}) are put back when Quick makes
 * the report again ({@link #putBack}); anything that changes the layout or what the report shows ({@link #layout}) makes
 * it a report edited by hand.
 */
final class QuickEdits {
  /** A reason the report counts as edited by hand. */
  static final class Reason {
    final String code;
    /** The element's id, a function's or parameter's name, or null. */
    final String what;

    Reason( String code, String what ) {
      this.code = code;
      this.what = what;
    }

    @Override
    public String toString() {
      return code + " " + what;
    }
  }

  /** One property of one element with a value of the author's; or a function, with its name as the key and no element. */
  static final class Change {
    final String id;
    final String key;

    Change( String id, String key ) {
      this.id = id;
      this.key = key;
    }

    @Override
    public String toString() {
      return ( id == null ? "function" : id ) + " " + key.replaceAll( "http\\S*/", "" );
    }
  }

  /** What became of the author's changes. */
  static final class Result {
    final List<Change> kept = new ArrayList<>();
    /** Quick changed these too; the author's value stays. */
    final List<Change> both = new ArrayList<>();
    final List<Change> lost = new ArrayList<>();
  }

  /** Properties that place an element or say what it shows. */
  private static final Set<String> LAYOUT = Set.of( "style x", "style y", "style min-height", "style layout", "fields",
    "attr " + AttributeNames.Core.NAMESPACE + " field", "attr " + AttributeNames.Core.NAMESPACE + " name" );

  final List<Reason> layout = new ArrayList<>();
  final List<Change> changes = new ArrayList<>();
  final Set<String> newFunctions = new TreeSet<>();
  private final QuickPrint base;
  private final QuickPrint mine;

  private QuickEdits( QuickPrint base, QuickPrint mine ) {
    this.base = base;
    this.mine = mine;
  }

  static QuickEdits between( QuickPrint base, QuickPrint mine ) {
    QuickEdits d = new QuickEdits( base, mine );
    d.compare();
    return d;
  }

  QuickPrint base() {
    return base;
  }

  boolean dataChanged() {
    return !base.data.equals( mine.data );
  }

  private void compare() {
    if ( dataChanged() ) {
      layout.add( new Reason( "data", null ) );
    }
    names( base.parameters, mine.parameters ).forEach( p -> layout.add( new Reason( "parameter", p ) ) );
    mine.added.forEach( a -> layout.add( new Reason( "added", a[ 1 ] ) ) );
    for ( Map.Entry<String, QuickPrint.Node> e : base.elements.entrySet() ) {
      String id = e.getKey();
      QuickPrint.Node was = e.getValue();
      QuickPrint.Node now = mine.elements.get( id );
      if ( now == null ) {
        layout.add( new Reason( "deleted", id ) );
        continue;
      }
      if ( !Objects.equals( was.parent, now.parent ) ) {
        layout.add( new Reason( "moved", id ) );
      }
      if ( !was.type.equals( now.type ) ) {
        layout.add( new Reason( "type", id ) );
      }
      for ( String k : names( was.properties, now.properties ) ) {
        if ( LAYOUT.contains( k ) ) {
          layout.add( new Reason( k.startsWith( "style" ) ? "moved" : "content", id ) );
        } else if ( k.startsWith( "data " ) || k.startsWith( "formula " ) && k.endsWith( " class" ) && was.properties.containsKey( k ) ) {
          layout.add( new Reason( "content", id ) ); // a chart's fields, or its type
        } else {
          changes.add( new Change( id, k ) );
        }
      }
    }
    mine.elements.forEach( ( id, x ) -> {
      if ( !base.elements.containsKey( id ) ) {
        layout.add( new Reason( "added", x.parent ) ); // an element of another Quick report
      }
    } );
    Map<String, List<String>> before = order( base, mine );
    Map<String, List<String>> after = order( mine, base );
    before.forEach( ( parent, ids ) -> {
      if ( !ids.equals( after.get( parent ) ) ) {
        layout.add( new Reason( "order", parent ) );
      }
    } );
    for ( String f : names( base.functions, mine.functions ) ) {
      if ( !base.functions.containsKey( f ) && !f.contains( "! " ) && mine.elements.keySet().stream().noneMatch( id -> f.startsWith( id + " " ) ) ) {
        newFunctions.add( f );
      } else {
        layout.add( new Reason( "function", f ) );
      }
    }
  }

  static Set<String> names( Map<String, String> a, Map<String, String> b ) {
    Set<String> all = new TreeSet<>( a.keySet() );
    all.addAll( b.keySet() );
    all.removeIf( k -> Objects.equals( a.get( k ), b.get( k ) ) );
    return all;
  }

  /** Each section's elements in order, those that are in the same section in both. */
  private static Map<String, List<String>> order( QuickPrint p, QuickPrint other ) {
    Map<String, List<String>> out = new java.util.HashMap<>();
    p.elements.forEach( ( id, x ) -> {
      QuickPrint.Node o = other.elements.get( id );
      if ( o != null && Objects.equals( o.parent, x.parent ) && x.parent != null ) {
        out.computeIfAbsent( x.parent, k -> new ArrayList<>() ).add( id );
      }
    } );
    return out;
  }

  // -------------------------------------------------------------------------------------------------- putting back

  /**
   * Puts the author's changes into the report Quick has made again. Both reports must come from a file: written and
   * read once, so that their values compare. What has no place any more, or refers to a function the new report doesn't
   * have, is in the result's {@code lost}.
   */
  Result putBack( MasterReport author, MasterReport next ) {
    Result r = new Result();
    QuickPrint to = QuickPrint.of( next );
    Set<String> gone = new HashSet<>( base.functions.keySet() );
    gone.removeAll( to.functions.keySet() );
    Set<String> left = new TreeSet<>( newFunctions );
    // a function of the author's that uses one that is gone goes with it, and so on
    for ( boolean again = true; again; ) {
      again = false;
      for ( String f : new ArrayList<>( left ) ) {
        if ( to.functions.containsKey( f ) || refers( mine.functionValues.get( f ), gone ) ) {
          left.remove( f );
          gone.add( f );
          r.lost.add( new Change( null, f ) );
          again = true;
        }
      }
    }
    for ( Expression e : author.getExpressions().getExpressions() ) {
      if ( e.getName() != null && left.contains( e.getName() ) ) {
        next.addExpression( e.getInstance() );
        r.kept.add( new Change( null, e.getName() ) );
      }
    }
    ObjectNode meta = ReportSettings.read( next );
    ObjectNode edited = meta.deepCopy();
    for ( Change c : changes ) {
      QuickPrint.Node from = mine.elements.get( c.id );
      QuickPrint.Node target = to.elements.get( c.id );
      String now = target == null ? null : target.properties.get( c.key );
      if ( target == null || refers( from.values.get( c.key ), gone ) ) {
        r.lost.add( c );
        continue;
      }
      if ( Objects.equals( now, from.properties.get( c.key ) ) ) {
        continue; // Quick now does what the author did
      }
      boolean done;
      if ( c.key.startsWith( "meta " ) ) {
        String k = c.key.substring( 5 );
        edited.set( k, ReportSettings.read( author ).get( k ) );
        done = true;
      } else {
        done = put( from.element, target.element, c.key );
      }
      ( !done ? r.lost : Objects.equals( now, base.elements.get( c.id ).properties.get( c.key ) ) ? r.kept : r.both ).add( c );
    }
    ReportSettings.apply( next, meta, edited );
    return r;
  }

  static boolean refers( String value, Set<String> functions ) {
    return value != null && functions.stream().anyMatch( f -> value.contains( "[" + f + "]" ) || value.contains( "\"" + f + "\"" )
      || value.contains( "$(" + f + ")" ) || value.contains( "$(" + f + "," ) );
  }

  static boolean put( Element from, Element to, String key ) {
    String[] p = key.split( " ", 4 );
    switch ( p[ 0 ] ) {
      case "style": {
        StyleKey s = StyleKey.getStyleKey( p[ 1 ] );
        to.getStyle().setStyleProperty( s, from.getStyle().isLocalKey( s ) ? from.getStyle().getStyleProperty( s ) : null );
        return true;
      }
      case "rule": {
        StyleKey s = StyleKey.getStyleKey( p[ 1 ] );
        Expression x = from.getStyleExpression( s );
        to.setStyleExpression( s, x == null ? null : x.getInstance() );
        return true;
      }
      case "attr":
        to.setAttribute( p[ 1 ], p[ 2 ], from.getAttribute( p[ 1 ], p[ 2 ] ) );
        return true;
      case "data": {
        Object x = from.getAttribute( p[ 1 ], p[ 2 ] );
        to.setAttribute( p[ 1 ], p[ 2 ], x instanceof Expression ? ( (Expression) x ).getInstance() : x );
        return true;
      }
      case "formula":
        return formula( from.getAttributeExpression( p[ 1 ], p[ 2 ] ), to, p[ 1 ], p[ 2 ], p[ 3 ] );
      default:
        return false;
    }
  }

  private static boolean formula( Expression from, Element to, String ns, String name, String property ) {
    Expression x = to.getAttributeExpression( ns, name );
    if ( from == null ) {
      to.setAttributeExpression( ns, name, null );
      return true;
    }
    if ( x == null || "class".equals( property ) ) {
      // the author's own: the comparison counts a generated one of another class as a change of the layout
      to.setAttributeExpression( ns, name, from.getInstance() );
      return true;
    }
    try {
      Object v = new BeanUtility( from ).getProperty( property );
      BeanUtility b = new BeanUtility( x );
      b.setProperty( property, v );
      to.setAttributeExpression( ns, name, x );
      return true;
    } catch ( Exception e ) {
      return false; // Quick made it another type of chart, without this property
    }
  }
}
