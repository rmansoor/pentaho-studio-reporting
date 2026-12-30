/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.CrosstabCellBody;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.GroupDataBody;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An id on every element made from Quick settings (CWBA-384), so that a later version of the same report can be matched
 * with this one after the author worked on it. An id says what the element stands for, not where it is: a column's
 * heading, cell and totals carry the column's own id, so they keep it when the column gets another field, heading or
 * place; details and crosstab cells
 * belong to the report, and bands carry their group's id, so a new outer group doesn't change the ids inside.
 */
public final class QuickIds {
  public static final String NAMESPACE = "http://studio.pentaho.org/namespaces/quick-report/1.0";
  public static final String ID = "id";
  /** The report itself. */
  public static final String REPORT = "report";

  private final JsonNode file;
  private final List<String> cells;
  private final Map<String, Integer> used = new HashMap<>();

  private QuickIds( JsonNode file ) {
    this.file = file;
    this.cells = cells( file );
  }

  public static void mark( MasterReport report, JsonNode file ) {
    report.setAttribute( NAMESPACE, ID, REPORT );
    new QuickIds( file ).mark( report, "", file );
  }

  public static String of( Element e ) {
    Object id = e.getAttribute( NAMESPACE, ID );
    return id instanceof String && !( (String) id ).isEmpty() ? (String) id : null;
  }

  /** What stands in the cells of a heading, detail or total row, from left to right, as the compiler lays them out. */
  private static List<String> cells( JsonNode file ) {
    List<String> out = new ArrayList<>();
    if ( file.path( "options" ).path( "showRowNumbers" ).asBoolean( false ) ) {
      out.add( "row-number" );
    }
    List<JsonNode> groups = new ArrayList<>();
    file.path( "groups" ).forEach( groups::add );
    List<JsonNode> columns = new ArrayList<>( ReportCompiler.groupColumns( groups ) );
    CalcColumns.Plan plan = CalcColumns.plan( file );
    file.path( "columns" ).forEach( c -> {
      if ( plan.keeps( c ) ) {
        columns.add( c );
      }
    } );
    columns.forEach( c -> out.add( column( c ) ) );
    return out;
  }

  private static String column( JsonNode c ) {
    return "c:" + Json.text( c, "id", Json.text( c, "column", "" ) );
  }

  /** @param spec the settings the section was made from; null inside a sub-report, which is another report's */
  private void mark( Section s, String path, JsonNode spec ) {
    boolean row = spec != null && rowName( s.getName() ) && s.getElementCount() == cells.size();
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      mark( s.getElement( i ), row ? cells.get( i ) : null, s instanceof GroupDataBody ? scope( path ) + "details" : s instanceof CrosstabCellBody ? scope( path ) + "cells" : path, spec );
    }
    if ( s instanceof RootLevelBand ) {
      for ( int i = 0; i < ( (RootLevelBand) s ).getSubReportCount(); i++ ) {
        mark( ( (RootLevelBand) s ).getSubReport( i ), null, path, spec );
      }
    }
  }

  private void mark( Element e, String cell, String path, JsonNode spec ) {
    String in = e instanceof Group ? scope( path ) : path;
    String id = ( in.isEmpty() || in.endsWith( "!" ) ? in : in + "/" ) + ( cell != null ? cell : key( e, spec ) );
    int n = used.merge( id, 1, Integer::sum );
    id = n > 1 ? id + "#" + n : id;
    e.setAttribute( NAMESPACE, ID, id );
    if ( e instanceof Section ) {
      mark( (Section) e, e instanceof SubReport ? id + "!" : id, e instanceof SubReport ? null : spec );
    }
  }

  /** Groups and details don't count the groups around them, only the sub-report they are in. */
  private static String scope( String path ) {
    return path.substring( 0, path.lastIndexOf( '!' ) + 1 );
  }

  private static boolean rowName( String name ) {
    return name != null && ( name.equals( "studio-detail" ) || name.equals( "studio-column-header" ) || name.equals( "studio-grand-total" ) || name.startsWith( "studio-summary-" ) );
  }

  private String key( Element e, JsonNode spec ) {
    String name = e.getName() == null ? "" : e.getName();
    if ( e instanceof Group ) {
      JsonNode groups = spec == null ? Json.MAPPER.createArrayNode() : file.path( "groups" );
      for ( int i = 0; i < groups.size(); i++ ) {
        if ( ReportCompiler.groupName( i ).equals( name ) ) {
          return "g:" + Json.text( groups.get( i ), "id", Json.text( groups.get( i ), "column", "" ) );
        }
      }
      return "g:" + ( !name.isEmpty() ? name : e instanceof RelationalGroup ? String.join( ",", ( (RelationalGroup) e ).getFieldsArray() ) : e.getElementTypeName() );
    }
    // the place of a group among the groups isn't part of the id: it changes with a new outer group
    if ( name.startsWith( "studio-group-header-" ) ) {
      return "group-heading";
    }
    if ( name.startsWith( "studio-summary-" ) ) {
      return "totals";
    }
    Object field = e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD );
    Object text = e.getElementType() instanceof LabelType ? e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE ) : null;
    if ( spec != null ) {
      for ( JsonNode c : file.path( "columns" ) ) {
        String column = Json.text( c, "column", "" );
        if ( field != null && column.equals( field ) || text != null && Json.text( c, "caption", column ).equals( text ) ) {
          return column( c );
        }
      }
    }
    return field != null ? "f:" + field : !name.isEmpty() ? "n:" + name : text != null ? "l:" + text : e.getElementTypeName();
  }
}
