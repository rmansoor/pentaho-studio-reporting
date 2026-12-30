/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.CrosstabGroup;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.designtime.DesignTimeDataSchemaModel;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabBuilder;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabDetail;
import org.pentaho.reporting.engine.classic.core.elementfactory.CrosstabDimension;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Crosstab layout (CWBA-100): {@code options.layout: "crosstab"} with
 * <pre>
 * "crosstab": {"rows": ["PRODUCTLINE"], "columns": ["TERRITORY"], "measures": ["SALES"], "totals": true}
 * </pre>
 * (fields of the report's query). Compiled to the engine crosstab with Report Designer's own CrosstabBuilder, so the
 * .prpt opens as an ordinary crosstab: row groups, column groups, a cell per measure summed per row and column, and
 * with {@code totals} a total column per column level and subtotal rows for inner row levels. The engine does not
 * print a total row for the outermost row level in this release (agreed limitation). The query is sorted by the row
 * fields, then the column fields, as the crosstab needs.
 *
 * <p>Calculated columns cannot take part: the engine fails on formula expressions in crosstab reports.</p>
 */
public final class ReportCrosstab {
  static final int MAX_DIMENSIONS = 4;
  static final int MAX_MEASURES = 6;

  private ReportCrosstab() {
  }

  public static boolean isCrosstab( JsonNode file ) {
    return "crosstab".equals( Json.text( file.path( "options" ), "layout", "table" ) );
  }

  public static List<String> list( JsonNode x, String key ) {
    List<String> out = new ArrayList<>();
    x.path( key ).forEach( v -> out.add( v.asText() ) );
    return out;
  }

  /** Checks the definition against the query's fields. */
  public static void check( JsonNode file ) {
    JsonNode x = file.path( "crosstab" );
    Set<String> fields = new LinkedHashSet<>( CalcColumns.fields( file.path( "exec" ).path( "query" ) ) );
    List<String> rows = list( x, "rows" );
    List<String> cols = list( x, "columns" );
    List<String> measures = list( x, "measures" );
    if ( rows.isEmpty() || cols.isEmpty() || measures.isEmpty() ) {
      throw new Json.BadRequest( "A crosstab needs at least one row field, one column field and one measure" );
    }
    if ( rows.size() > MAX_DIMENSIONS || cols.size() > MAX_DIMENSIONS || measures.size() > MAX_MEASURES ) {
      throw new Json.BadRequest( "A crosstab has at most " + MAX_DIMENSIONS + " row and column fields and " + MAX_MEASURES + " measures" );
    }
    Set<String> seen = new LinkedHashSet<>();
    for ( String f : concat( rows, cols, measures ) ) {
      if ( !fields.contains( f ) ) {
        throw new Json.BadRequest( "Crosstab field " + f + " is not in the report's query"
          + ( f.startsWith( "calc_" ) ? " (calculated columns cannot be used in a crosstab)" : "" ) );
      }
      if ( !seen.add( f ) ) {
        throw new Json.BadRequest( "Crosstab field " + f + " is used twice" );
      }
    }
  }

  @SafeVarargs
  private static List<String> concat( List<String>... lists ) {
    List<String> out = new ArrayList<>();
    for ( List<String> l : lists ) {
      out.addAll( l );
    }
    return out;
  }

  /** The query sorted by the row fields, then the column fields (their own direction if the report sorts them). */
  public static JsonNode withCrosstabSort( JsonNode query, JsonNode file ) {
    JsonNode x = file.path( "crosstab" );
    Map<String, String> agg = new HashMap<>();
    query.path( "columns" ).forEach( c -> agg.putIfAbsent( Json.text( c, "column", "" ), Json.text( c, "aggregation", "NONE" ) ) );
    ObjectNode q = query.deepCopy();
    ArrayNode sorts = q.putArray( "sorts" );
    for ( String f : concat( list( x, "rows" ), list( x, "columns" ) ) ) {
      sorts.addObject().put( "column", f ).put( "aggregation", agg.getOrDefault( f, "NONE" ) ).put( "dir", "ASC" );
    }
    return q;
  }

  /** Builds the crosstab into the report (its root group). */
  static void layout( MasterReport report, JsonNode file, ReportCompiler.Template t ) {
    check( file );
    JsonNode x = file.path( "crosstab" );
    boolean totals = x.path( "totals" ).asBoolean( true );
    List<String> rows = list( x, "rows" );
    List<String> cols = list( x, "columns" );
    List<String> measures = list( x, "measures" );

    // The builder reads field types from a data schema; a stand-in table with the query's fields keeps it from
    // running the real query at compile time.
    List<String> fields = CalcColumns.fields( file.path( "exec" ).path( "query" ) );
    DefaultTableModel model = new DefaultTableModel( fields.toArray(), 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return numeric( file, fields.get( c ) ) ? Number.class : String.class;
      }
    };
    MasterReport stub = new MasterReport();
    stub.setDataFactory( new TableDataFactory( "default", model ) );
    stub.setQuery( "default" );
    CrosstabBuilder b = new CrosstabBuilder( new DesignTimeDataSchemaModel( stub ) );
    b.setGroupNamePrefix( "studio_xtab_" );
    for ( String f : rows ) {
      b.addRowDimension( new CrosstabDimension( f, caption( file, f ), totals, "Total" ) );
    }
    for ( String f : cols ) {
      b.addColumnDimension( new CrosstabDimension( f, caption( file, f ), totals, "Total" ) );
    }
    for ( String m : measures ) {
      b.addDetails( new CrosstabDetail( m, caption( file, m ), ItemSumFunction.class ) );
    }
    CrosstabGroup crosstab = b.create();
    // The server's engine configuration (WEB-INF/classes/classic-engine.properties) assumes text overflows into the
    // next cell in CSV and Excel; in a crosstab of right-aligned numbers that drops every other column. Cells keep
    // to their own column here.
    for ( String fmt : new String[] { "csv", "xls" } ) {
      report.getReportConfiguration().setConfigProperty(
        "org.pentaho.reporting.engine.classic.core.modules.output.table." + fmt + ".AssumeOverflowX", "false" );
    }
    style( crosstab, file, t, measures, false );
    report.setRootGroup( crosstab );
  }

  /** Formats, header colours and the template's font size across the crosstab's elements. */
  static void style( Section s, JsonNode file, ReportCompiler.Template t, List<String> measures, boolean summary ) {
    boolean inSummary = summary || s instanceof org.pentaho.reporting.engine.classic.core.CrosstabSummaryHeader;
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      String field = (String) e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD );
      // the builder labels headers from the data schema's metadata; Studio's captions instead (and "Total")
      Object labelFor = e.getAttribute( AttributeNames.Wizard.NAMESPACE, "label-for" );
      if ( e.getElementType() instanceof LabelType && labelFor != null ) {
        e.setAttribute( AttributeNames.Wizard.NAMESPACE, "label-for", null );
        e.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, Boolean.FALSE );
        e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, inSummary ? "Total" : caption( file, String.valueOf( labelFor ) ) );
      }
      e.getStyle().setStyleProperty( TextStyleKeys.FONTSIZE, t.fontSize );
      if ( field != null ) {
        if ( measures.contains( field ) ) {
          String f = ReportCompiler.dataFormat( column( file, field ).path( "format" ), "NUMERIC" );
          e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, f == null ? "#,##0.##" : f );
          e.getStyle().setStyleProperty( ElementStyleKeys.ALIGNMENT, org.pentaho.reporting.engine.classic.core.ElementAlignment.RIGHT );
        } else if ( numeric( file, field ) ) {
          e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, "#" );
        }
      }
      if ( e.getElementType() instanceof LabelType || ( field != null && !measures.contains( field ) ) ) {
        e.getStyle().setStyleProperty( TextStyleKeys.BOLD, Boolean.TRUE );
        if ( t.headBg != null ) {
          e.getStyle().setStyleProperty( ElementStyleKeys.BACKGROUND_COLOR, t.headBg );
          e.getStyle().setStyleProperty( ElementStyleKeys.PAINT, t.headFg );
        }
      }
      if ( e instanceof Section ) {
        style( (Section) e, file, t, measures, inSummary );
      }
    }
    if ( s instanceof Group ) {
      style( ( (Group) s ).getBody(), file, t, measures, false );
    }
  }

  static JsonNode column( JsonNode file, String field ) {
    for ( String k : new String[] { "columns", "groups" } ) {
      for ( JsonNode c : file.path( k ) ) {
        if ( field.equals( Json.text( c, "column", "" ) ) ) {
          return c;
        }
      }
    }
    return Json.MAPPER.createObjectNode();
  }

  static String caption( JsonNode file, String field ) {
    return Json.text( column( file, field ), "caption", field );
  }

  static boolean numeric( JsonNode file, String field ) {
    return "NUMERIC".equals( Json.text( column( file, field ), "dataType", "" ) );
  }
}
