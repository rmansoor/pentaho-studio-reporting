/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.ExpressionCollection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A Quick change in a report whose layout was edited by hand (CWBA-384, the approved screen 2): what differs between the
 * report Quick made before and the one it makes now goes into the author's report, and every element keeps its place.
 * Fields can be replaced or removed, and filters, parameters, sorting and formats changed. What needs a new place is
 * refused before anything is changed.
 */
final class QuickLimited {
  private static final Set<String> PLACE = Set.of( "style x", "style y", "style min-width", "style min-height", "style layout" );

  private final QuickPrint before;
  private final QuickPrint after;
  private final MasterReport next;
  private final MasterReport mine;
  private final QuickPrint author;
  private final QuickEdits.Result result = new QuickEdits.Result();

  private QuickLimited( QuickPrint before, MasterReport mine, MasterReport next ) {
    this.before = before;
    this.after = QuickPrint.of( next );
    this.next = next;
    this.mine = mine;
    this.author = QuickPrint.of( mine );
  }

  /** Changes {@code mine}. @param before what Quick made of the settings that {@code mine} has */
  static QuickEdits.Result apply( QuickPrint before, MasterReport mine, MasterReport next ) {
    QuickLimited l = new QuickLimited( before, mine, next );
    l.check();
    l.change();
    return l.result;
  }

  private static DocumentApplier.Refused refused( String why ) {
    return new DocumentApplier.Refused( why + ". The layout of this report was edited by hand: make the change in Designer, or rebuild the layout" );
  }

  private void check() {
    for ( String id : after.elements.keySet() ) {
      if ( !before.elements.containsKey( id ) ) {
        throw refused( "This change needs a place for something new" );
      }
    }
    if ( !order( before ).equals( order( after ) ) ) {
      throw refused( "This change puts columns or other parts in another order" );
    }
    before.elements.forEach( ( id, was ) -> {
      QuickPrint.Node now = after.elements.get( id );
      QuickPrint.Node my = author.elements.get( id );
      if ( now == null ) {
        if ( my != null && !( my.element.getParentSection() instanceof Band ) ) {
          throw refused( "This change removes a group" );
        }
        return;
      }
      if ( !now.type.equals( was.type ) && my != null && my.element instanceof Section ) {
        throw refused( "This change needs another structure" );
      }
      was.properties.forEach( ( k, v ) -> {
        if ( k.startsWith( "formula " ) && k.endsWith( " class" ) && !v.equals( now.properties.get( k ) ) ) {
          throw refused( "This change makes another type of chart" );
        }
      } );
    } );
    if ( !before.parameters.equals( after.parameters ) && !before.parameters.equals( author.parameters ) ) {
      throw refused( "This change needs other parameters, and the parameters were changed by hand" );
    }
  }

  /** The elements that are in both, by section. */
  private Map<String, List<String>> order( QuickPrint p ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    p.elements.forEach( ( id, x ) -> {
      if ( before.elements.containsKey( id ) && after.elements.containsKey( id ) ) {
        out.computeIfAbsent( String.valueOf( x.parent ), k -> new ArrayList<>() ).add( id );
      }
    } );
    return out;
  }

  private void change() {
    before.elements.forEach( ( id, was ) -> {
      QuickPrint.Node my = author.elements.get( id );
      QuickPrint.Node now = after.elements.get( id );
      if ( my == null ) {
        return; // deleted by hand
      }
      if ( now == null ) {
        QuickEdits.names( was.properties, my.properties ).forEach( k -> result.lost.add( new QuickEdits.Change( id, k ) ) );
        ( (Band) my.element.getParentSection() ).removeElement( my.element );
        return;
      }
      if ( !now.type.equals( was.type ) && my.type.equals( was.type ) ) {
        my.element.setElementType( now.element.getElementType() );
      }
      for ( String k : QuickEdits.names( was.properties, now.properties ) ) {
        if ( PLACE.contains( k ) || k.startsWith( "meta " ) ) {
          continue;
        }
        if ( !Objects.equals( was.properties.get( k ), my.properties.get( k ) ) ) {
          if ( !Objects.equals( now.properties.get( k ), my.properties.get( k ) ) ) {
            result.both.add( new QuickEdits.Change( id, k ) );
          }
        } else if ( "fields".equals( k ) ) {
          ( (RelationalGroup) my.element ).setFieldsArray( ( (RelationalGroup) now.element ).getFieldsArray() );
        } else {
          QuickEdits.put( now.element, my.element, k );
        }
      }
    } );
    functions();
    if ( !before.parameters.equals( after.parameters ) ) {
      mine.setParameterDefinition( next.getParameterDefinition() );
    }
    mine.setDataFactory( next.getDataFactory() );
    mine.setQuery( next.getQuery() );
    mine.setQueryLimit( next.getQueryLimit() );
    mine.setQueryTimeout( next.getQueryTimeout() );
  }

  /**
   * The functions in the order Quick makes them, as later ones use earlier ones, with the author's version of one they
   * changed; then the author's own. One that Quick doesn't make any more stays while something of the author's uses it.
   */
  private void functions() {
    Map<String, Expression> made = byName( next.getExpressions() );
    Map<String, Expression> had = byName( mine.getExpressions() );
    ExpressionCollection out = new ExpressionCollection();
    made.forEach( ( name, x ) -> {
      String was = before.functions.get( name );
      String my = author.functions.get( name );
      String now = after.functions.get( name );
      if ( my == null && was != null && was.equals( now ) ) {
        return; // deleted by hand
      }
      boolean hand = my != null && !my.equals( was ) && !my.equals( now );
      out.add( hand ? had.get( name ) : x.getInstance() );
      if ( hand && !Objects.equals( was, now ) ) {
        result.both.add( new QuickEdits.Change( null, name ) );
      }
    } );
    QuickPrint current = QuickPrint.of( mine );
    had.forEach( ( name, x ) -> {
      boolean hand = !before.functions.containsKey( name ) || !before.functions.get( name ).equals( author.functions.get( name ) );
      if ( !made.containsKey( name ) && ( hand || current.usedByHand( name, before ) ) ) {
        out.add( x );
      }
    } );
    mine.setExpressions( out );
  }

  private static Map<String, Expression> byName( ExpressionCollection c ) {
    Map<String, Expression> out = new LinkedHashMap<>();
    int unnamed = 0;
    for ( Expression x : c.getExpressions() ) {
      out.put( x.getName() != null ? x.getName() : x.getClass().getName() + "#" + ++unnamed, x );
    }
    return out;
  }
}
