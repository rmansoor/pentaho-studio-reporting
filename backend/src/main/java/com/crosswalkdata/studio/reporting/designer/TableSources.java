/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.util.TypedTableModel;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;

import javax.swing.table.TableModel;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The static table editor's part of the document (RD-3.5, CWBA-249): a table data source's tables, as {"table":
 * {"tables": {name: {"columns": [{name, type}], "rows": [[text or null]]}}}}. A changed table is rebuilt on the
 * server: bounded (at most {@value #MAX_COLUMNS} columns, {@value #MAX_ROWS} rows, {@value #MAX_CELL} characters a
 * value, {@value #MAX_CELLS} values), column types from a list, and every value converted to its column's type by
 * the engine's converters (a value that doesn't convert is refused, with where it is).
 */
final class TableSources {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final int MAX_COLUMNS = 100;
  static final int MAX_ROWS = 10_000;
  static final int MAX_CELL = 4_000;
  static final int MAX_CELLS = 200_000;
  /** The most characters a table holds in all (review of #60): 2 million. */
  static final long MAX_CHARS = 2_000_000;
  /** The column types the editor offers, by the name the document uses. */
  static final Map<String, Class<?>> TYPES = new LinkedHashMap<>();

  static {
    for ( Class<?> c : new Class<?>[] { String.class, Object.class, Integer.class, Long.class, Short.class, Double.class, Float.class, BigDecimal.class, Number.class,
      Boolean.class, java.util.Date.class, java.sql.Date.class, java.sql.Timestamp.class } ) {
      TYPES.put( c.getName(), c );
    }
  }

  private TableSources() {
  }

  static boolean handles( Object df ) {
    return df != null && df.getClass() == TableDataFactory.class;
  }

  static ObjectNode read( TableDataFactory df ) {
    ObjectNode n = F.objectNode();
    ObjectNode tables = n.putObject( "tables" );
    for ( String q : df.getQueryNames() ) {
      TableModel t = df.getTable( q );
      ObjectNode tn = tables.putObject( q );
      ArrayNode cols = tn.putArray( "columns" );
      for ( int c = 0; c < t.getColumnCount(); c++ ) {
        Class<?> type = t.getColumnClass( c );
        cols.addObject().put( "name", t.getColumnName( c ) ).put( "type", type == null ? Object.class.getName() : type.getName() );
      }
      ArrayNode rows = tn.putArray( "rows" );
      for ( int r = 0; r < t.getRowCount(); r++ ) {
        ArrayNode row = rows.addArray();
        for ( int c = 0; c < t.getColumnCount(); c++ ) {
          row.add( text( t.getValueAt( r, c ) ) );
        }
      }
    }
    return n;
  }

  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern( "uuuu-MM-dd" ).withResolverStyle( ResolverStyle.STRICT );

  /** A value as the document shows it: dates as yyyy-MM-dd'T'HH:mm:ss.SSS in the server's time zone, numbers plain. */
  static String text( Object v ) {
    if ( v == null ) {
      return null;
    }
    if ( v instanceof java.util.Date ) {
      return iso().format( (java.util.Date) v );
    }
    if ( v instanceof BigDecimal ) {
      return ( (BigDecimal) v ).toPlainString();
    }
    return String.valueOf( v );
  }

  private static SimpleDateFormat iso() {
    SimpleDateFormat f = new SimpleDateFormat( "yyyy-MM-dd'T'HH:mm:ss.SSS" );
    f.setLenient( false );
    return f;
  }

  /** The start of a day in the server's time zone (00:00, or the first time there is where a clock change skips it). */
  private static java.util.Date day( String t ) {
    try {
      return java.util.Date.from( DAY.parse( t, LocalDate::from ).atStartOfDay( ZoneId.systemDefault() ).toInstant() );
    } catch ( DateTimeParseException e ) {
      return null;
    }
  }

  /** A date only when the format reads the whole text. */
  private static java.util.Date whole( SimpleDateFormat f, String t ) {
    java.text.ParsePosition pos = new java.text.ParsePosition( 0 );
    java.util.Date d = f.parse( t, pos );
    return d != null && pos.getIndex() == t.length() ? d : null;
  }

  /** Rebuilds the tables that changed (the panel added, renamed or deleted them already). */
  static int apply( String id, TableDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return 0;
    }
    int changes = 0;
    for ( String q : df.getQueryNames() ) {
      JsonNode a = after.path( "tables" ).get( q );
      if ( a == null || Objects.equals( before.path( "tables" ).get( q ), a ) ) {
        continue;
      }
      df.addTable( q, build( id + ": table " + q, a ) );
      changes++;
    }
    return changes;
  }

  static TableDataFactory create( String id, JsonNode a ) {
    TableDataFactory df = new TableDataFactory();
    for ( JsonNode q : a.path( "queries" ) ) {
      ReportData.name( q.asText(), id + ": new table data source" );
      JsonNode t = a.path( "table" ).path( "tables" ).get( q.asText() );
      df.addTable( q.asText(), t == null ? new TypedTableModel() : build( id + ": table " + q.asText(), t ) );
    }
    return df;
  }

  /** A table from its document form, within the bounds, every value converted to its column's type. */
  static TypedTableModel build( String where, JsonNode t ) {
    JsonNode cols = t.path( "columns" );
    JsonNode rows = t.path( "rows" );
    if ( !cols.isArray() || !rows.isArray() ) {
      throw new DocumentApplier.Refused( where + ": a table has columns and rows" );
    }
    if ( cols.size() > MAX_COLUMNS || rows.size() > MAX_ROWS || (long) cols.size() * rows.size() > MAX_CELLS ) {
      throw new DocumentApplier.Refused( where + ": a table has at most " + MAX_COLUMNS + " columns, " + MAX_ROWS + " rows and " + MAX_CELLS + " values" );
    }
    String[] names = new String[ cols.size() ];
    Class<?>[] types = new Class<?>[ cols.size() ];
    Set<String> seen = new LinkedHashSet<>();
    for ( int c = 0; c < names.length; c++ ) {
      String n = cols.get( c ).path( "name" ).asText( "" );
      if ( n.isBlank() || n.length() > 200 || n.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) || !seen.add( n ) ) {
        throw new DocumentApplier.Refused( where + ": column " + ( c + 1 ) + " needs its own name (1 to 200 characters)" );
      }
      Class<?> type = TYPES.get( cols.get( c ).path( "type" ).asText( "" ) );
      if ( type == null ) {
        throw new DocumentApplier.Refused( where + ": column " + n + " has a type the editor doesn't offer" );
      }
      names[ c ] = n;
      types[ c ] = type;
    }
    TypedTableModel m = new TypedTableModel( names, types );
    long chars = 0;
    for ( int r = 0; r < rows.size(); r++ ) {
      JsonNode row = rows.get( r );
      if ( !row.isArray() || row.size() > names.length ) {
        throw new DocumentApplier.Refused( where + ": row " + ( r + 1 ) + " has more values than the table has columns" );
      }
      Object[] values = new Object[ names.length ];
      for ( int c = 0; c < names.length; c++ ) {
        JsonNode v = row.get( c );
        if ( v == null || v.isNull() ) {
          continue;
        }
        if ( !v.isValueNode() ) {
          throw new DocumentApplier.Refused( where + ": row " + ( r + 1 ) + ", " + names[ c ] + ": a value is text" );
        }
        String s = v.asText();
        if ( s.length() > MAX_CELL ) {
          throw new DocumentApplier.Refused( where + ": row " + ( r + 1 ) + ", " + names[ c ] + ": a value is at most " + MAX_CELL + " characters" );
        }
        chars += s.length();
        if ( chars > MAX_CHARS ) {
          throw new DocumentApplier.Refused( where + ": a table holds at most " + MAX_CHARS + " characters in all" );
        }
        values[ c ] = convert( where + ": row " + ( r + 1 ) + ", " + names[ c ], s, types[ c ] );
      }
      m.addRow( values );
    }
    return m;
  }

  /** A text value converted to a column type by the engine's converters (dates also as yyyy-MM-dd). */
  static Object convert( String where, String s, Class<?> type ) {
    if ( type == String.class || type == Object.class ) {
      return s;
    }
    String t = s.trim();
    if ( t.isEmpty() ) {
      return null;
    }
    try {
      if ( java.util.Date.class.isAssignableFrom( type ) ) {
        // the engine's own form first (with its time zone, as the document shows parameter defaults), then ISO, then
        // a day; each must read the whole text (a parse that stops early would drop a time zone). Without a time zone
        // it is the server's: the report viewer reads a day so, and reports print dates so (CWBA-440)
        java.util.Date d = null;
        try {
          Object v = ConverterRegistry.toPropertyValue( t, java.util.Date.class );
          d = v instanceof java.util.Date ? (java.util.Date) v : null;
        } catch ( Exception ignored ) {
          // not the engine's form
        }
        if ( d == null ) {
          d = whole( iso(), t );
        }
        if ( d == null ) {
          d = day( t );
        }
        if ( d == null ) {
          throw new IllegalArgumentException();
        }
        return type == java.sql.Date.class ? new java.sql.Date( d.getTime() ) : type == java.sql.Timestamp.class ? new java.sql.Timestamp( d.getTime() ) : d;
      }
      if ( type == Boolean.class ) {
        if ( !t.equalsIgnoreCase( "true" ) && !t.equalsIgnoreCase( "false" ) ) {
          throw new IllegalArgumentException();
        }
        return Boolean.valueOf( t );
      }
      if ( type == Number.class ) {
        return new BigDecimal( t );
      }
      Object v = ConverterRegistry.toPropertyValue( t, type );
      if ( v == null ) {
        throw new IllegalArgumentException();
      }
      return v;
    } catch ( Exception e ) {
      throw new DocumentApplier.Refused( where + ": " + s + " isn't a " + type.getSimpleName() + ( java.util.Date.class.isAssignableFrom( type ) ? " (yyyy-MM-dd)" : "" ) );
    }
  }
}
