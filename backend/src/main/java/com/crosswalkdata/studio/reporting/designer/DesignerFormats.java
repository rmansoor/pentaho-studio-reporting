/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.filter.MessageFormatSupport;
import org.pentaho.reporting.libraries.formatting.FastDecimalFormat;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * The format editor's preview (RD-2.4, CWBA-242): a number, date or message pattern applied to a sample value the way
 * the engine applies it when the report runs (FastDecimalFormat, SimpleDateFormat, MessageFormatSupport, in the
 * report's locale), so the editor shows the text the report will show. A pattern the engine can't use shows the null
 * text, as the report would.
 */
public final class DesignerFormats {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final int MAX_PATTERN = 500;
  static final int MAX_SAMPLE = 100;
  static final int MAX_VALUES = 50;

  private DesignerFormats() {
  }

  /**
   * {kind: number|date|message, pattern, sample, values {FIELD: sample} (message), nullText} → {ok, text} or {ok: false,
   * error}. Dates are samples as yyyy-MM-dd or yyyy-MM-ddTHH:mm[:ss]; numbers as plain decimals.
   */
  public static ObjectNode preview( JsonNode req, Locale locale, TimeZone zone ) {
    String kind = req.path( "kind" ).asText();
    String pattern = req.path( "pattern" ).asText( "" );
    String nullText = req.path( "nullText" ).asText( "" );
    if ( pattern.length() > MAX_PATTERN ) {
      return error( "A pattern is at most " + MAX_PATTERN + " characters" );
    }
    try {
      switch ( kind ) {
        case "number": {
          BigDecimal n = number( req.path( "sample" ).asText( "" ) );
          if ( n == null ) {
            return text( nullText, true );
          }
          try {
            return text( new FastDecimalFormat( pattern.isEmpty() ? "#,##0.###" : pattern, locale ).format( n ), false );
          } catch ( RuntimeException e ) {
            return text( nullText, true ).put( "patternError", "The engine can't use this number pattern: " + clean( e ) );
          }
        }
        case "date": {
          Date d = date( req.path( "sample" ).asText( "" ) );
          if ( d == null ) {
            return text( nullText, true );
          }
          try {
            SimpleDateFormat f = new SimpleDateFormat( pattern.isEmpty() ? "yyyy-MM-dd" : pattern, locale );
            f.setTimeZone( zone );
            return text( f.format( d ), false );
          } catch ( RuntimeException e ) {
            return text( nullText, true ).put( "patternError", "The engine can't use this date pattern: " + clean( e ) );
          }
        }
        case "message": {
          JsonNode values = req.path( "values" );
          if ( values.size() > MAX_VALUES ) {
            return error( "At most " + MAX_VALUES + " sample values" );
          }
          List<String> names = new ArrayList<>();
          List<Object> vals = new ArrayList<>();
          for ( Iterator<Map.Entry<String, JsonNode>> it = values.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            String s = e.getValue().asText( "" );
            if ( s.length() > MAX_SAMPLE ) {
              return error( "A sample value is at most " + MAX_SAMPLE + " characters" );
            }
            names.add( e.getKey() );
            Object v = number( s );
            if ( v == null ) {
              v = date( s );
            }
            vals.add( v != null ? v : s.isEmpty() ? null : s );
          }
          MessageFormatSupport m = new MessageFormatSupport();
          m.setLocale( locale );
          m.setTimeZone( zone );
          m.setNullString( nullText.isEmpty() ? null : nullText );
          m.setFormatString( pattern );
          return text( m.performFormat( new StaticDataRow( names.toArray( new String[ 0 ] ), vals.toArray() ) ), false );
        }
        default:
          return error( "kind is number, date or message" );
      }
    } catch ( RuntimeException e ) {
      return error( "The pattern can't be applied: " + clean( e ) );
    }
  }

  static BigDecimal number( String s ) {
    if ( s.length() > MAX_SAMPLE || s.isBlank() ) {
      return null;
    }
    try {
      return new BigDecimal( s.trim() );
    } catch ( NumberFormatException e ) {
      return null;
    }
  }

  static Date date( String s ) {
    if ( s.length() > MAX_SAMPLE || s.isBlank() ) {
      return null;
    }
    for ( String p : new String[] { "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd" } ) {
      try {
        SimpleDateFormat f = new SimpleDateFormat( p, Locale.ROOT );
        f.setLenient( false );
        java.text.ParsePosition pos = new java.text.ParsePosition( 0 );
        Date d = f.parse( s.trim(), pos );
        if ( d != null && pos.getIndex() == s.trim().length() ) {
          return d;
        }
      } catch ( RuntimeException ignored ) {
        // the next form
      }
    }
    return null;
  }

  private static ObjectNode text( String t, boolean isNull ) {
    return F.objectNode().put( "ok", true ).put( "text", t ).put( "null", isNull );
  }

  private static ObjectNode error( String m ) {
    return F.objectNode().put( "ok", false ).put( "error", m );
  }

  private static String clean( Throwable e ) {
    String m = e.getMessage();
    return m == null ? e.getClass().getSimpleName() : m.length() > 200 ? m.substring( 0, 200 ) : m;
  }
}
