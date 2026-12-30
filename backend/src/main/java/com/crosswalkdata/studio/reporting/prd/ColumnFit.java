/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * CWBA-1273: a Quick report's column widths on a page. The editor's widths are kept as proportions, but no column
 * is narrower than its heading's longest word or a typical value in its own format (a number with
 * {@value #SAMPLE_DIGITS} digits before the point, a late-September date and time), so formatted numbers don't break
 * inside a cell. When those minimums don't fit the page the font gets smaller, down to {@value #MIN_FONT} pt; when
 * they still don't fit, the columns run onto further pages across (whole columns on each page) and the report is
 * marked too wide: the export goes ahead and the editor says so.
 */
public final class ColumnFit {
  public static final int MIN_FONT = 7;
  static final int SAMPLE_DIGITS = 8;
  static final double SAMPLE_NUMBER = 99_999_999.99;
  static final String DEFAULT_NUMBER = "#,##0.###";
  static final String DEFAULT_DATE = "MMM d, yyyy h:mm:ss a"; // the engine's default for dates (medium date and time)

  private ColumnFit() {
  }

  /**
   * Widths as the engine's negative percentages of the report's width ({@code pagesAcross} pages), the font sizes,
   * and whether the columns fit one page.
   */
  public record Result( float[] widths, int fontSize, int headFontSize, boolean tooWide, int pagesAcross ) {
  }

  /**
   * @param columns  the report's columns, in order
   * @param weights  each shown column's share before fitting (the editor's pixel widths), the row-number column first
   *                 when there is one
   * @param rowNumbers whether {@code weights[0]} is the row-number column
   * @param pageWidth the printable width in points
   * @param formatOf a column's number or date pattern as the report prints it, or null for the engine's default
   */
  public static Result fit( List<JsonNode> columns, float[] weights, boolean rowNumbers, float pageWidth, int fontSize,
                            int headFontSize, float padH, Function<JsonNode, String> formatOf ) {
    int font = fontSize;
    int head = headFontSize;
    while ( true ) {
      float[] min = minimums( columns, weights.length, rowNumbers, font, head, padH, formatOf );
      float[] w = allocate( weights, min, pageWidth );
      if ( w != null ) {
        return new Result( percents( w, pageWidth ), font, head, false, 1 );
      }
      if ( font <= MIN_FONT && head <= MIN_FONT ) {
        // still too wide: the columns run onto further pages across, whole columns on each page, so no value is split
        float[] across = acrossPages( weights, min, pageWidth );
        int pages = Math.round( sum( across ) / pageWidth );
        return new Result( percents( across, pageWidth * pages ), font, head, true, pages );
      }
      font = Math.max( MIN_FONT, font - 1 );
      head = Math.max( MIN_FONT, head - 1 );
    }
  }

  static float[] minimums( List<JsonNode> columns, int n, boolean rowNumbers, int font, int head, float padH,
                           Function<JsonNode, String> formatOf ) {
    float[] min = new float[ n ];
    int i = rowNumbers ? 1 : 0;
    float pad = 2 * padH + 2;
    for ( JsonNode c : columns ) {
      float need = textWidth( longestWord( heading( c ) ), head, true );
      String sample = sample( c, formatOf.apply( c ) );
      if ( sample != null ) {
        need = Math.max( need, textWidth( sample, font, true ) ); // totals print in bold
      }
      min[ i++ ] = need + pad;
    }
    return min;
  }

  static String heading( JsonNode c ) {
    JsonNode caption = c.path( "caption" );
    return caption.isTextual() && !caption.asText().isEmpty() ? caption.asText() : c.path( "column" ).asText( "" );
  }

  static String longestWord( String s ) {
    String best = "";
    for ( String w : s.split( "\\s+" ) ) {
      if ( w.length() > best.length() ) {
        best = w;
      }
    }
    return best;
  }

  /** A typical value as the column prints it, or null when the column's values may wrap (text). */
  static String sample( JsonNode c, String pattern ) {
    String type = c.path( "dataType" ).asText( "" );
    try {
      if ( "NUMERIC".equals( type ) ) {
        String p = pattern == null ? DEFAULT_NUMBER : pattern;
        double v = p.contains( "%" ) ? 9.9999 : SAMPLE_NUMBER; // percentages: up to 999.99%
        return new DecimalFormat( p, DecimalFormatSymbols.getInstance( Locale.US ) ).format( -v );
      }
      if ( "DATE".equals( type ) ) {
        SimpleDateFormat f = new SimpleDateFormat( pattern == null ? DEFAULT_DATE : pattern, Locale.US );
        return f.format( new GregorianCalendar( 2026, 8, 30, 23, 59, 59 ).getTime() );
      }
    } catch ( IllegalArgumentException e ) {
      return null; // a pattern the JDK doesn't take: the engine falls back too
    }
    return null;
  }

  /** Width of a line of text in points, from Helvetica's metrics (the PDF font for SansSerif). */
  static float textWidth( String s, int size, boolean bold ) {
    float units = 0;
    for ( int k = 0; k < s.length(); k++ ) {
      units += advance( s.charAt( k ), bold );
    }
    return units * size / 1000f;
  }

  static float advance( char ch, boolean bold ) {
    if ( ch >= '0' && ch <= '9' || ch == '$' || ch == '#' || ch == '_' ) {
      return 556;
    }
    switch ( ch ) {
      case ',': case '.': case ':': case ';': case ' ': case '/': case '!': case '\'':
        return bold ? 278 : 278;
      case '-': case '(': case ')':
        return 333;
      case '%':
        return 889;
      case 'i': case 'j': case 'l':
        return bold ? 278 : 222;
      case 'm':
        return 889;
      case 'w': case 'W': case 'M':
        return bold ? 944 : 833;
      default:
        break;
    }
    if ( Character.isUpperCase( ch ) ) {
      return bold ? 722 : 667;
    }
    if ( Character.isLowerCase( ch ) ) {
      return bold ? 611 : 556;
    }
    return 1000; // other scripts and symbols: a full em
  }

  /**
   * Shares of the page in proportion to the weights, with every column at least its minimum: columns below their
   * minimum are fixed there and the rest of the page is shared again. Null when the minimums don't fit.
   */
  static float[] allocate( float[] weights, float[] min, float page ) {
    int n = weights.length;
    if ( sum( min ) > page ) {
      return null;
    }
    boolean[] fixed = new boolean[ n ];
    float[] w = new float[ n ];
    while ( true ) {
      float rest = page;
      float free = 0;
      for ( int k = 0; k < n; k++ ) {
        if ( fixed[ k ] ) {
          rest -= min[ k ];
        } else {
          free += weights[ k ];
        }
      }
      boolean changed = false;
      for ( int k = 0; k < n; k++ ) {
        if ( fixed[ k ] ) {
          w[ k ] = min[ k ];
        } else {
          w[ k ] = free > 0 ? weights[ k ] / free * rest : 0;
          if ( w[ k ] < min[ k ] ) {
            fixed[ k ] = true;
            changed = true;
          }
        }
      }
      if ( !changed ) {
        return w;
      }
    }
  }

  /**
   * Columns laid out on as many pages across as they need: each page takes whole columns, while their minimums fit,
   * and shares its width among them. The result adds up to a whole number of page widths.
   */
  static float[] acrossPages( float[] weights, float[] min, float page ) {
    int n = weights.length;
    float[] out = new float[ n ];
    int start = 0;
    while ( start < n ) {
      int end = start + 1;
      float used = Math.min( min[ start ], page );
      while ( end < n && used + min[ end ] <= page ) {
        used += min[ end ];
        end++;
      }
      float[] w = java.util.Arrays.copyOfRange( weights, start, end );
      float[] m = java.util.Arrays.copyOfRange( min, start, end );
      if ( end - start == 1 ) {
        m[ 0 ] = Math.min( m[ 0 ], page ); // a single column wider than a page: as wide as the page
      }
      float[] fitted = allocate( w, m, page );
      System.arraycopy( fitted, 0, out, start, end - start );
      start = end;
    }
    return out;
  }

  /** As the engine stores them: negative percent of the page, three decimals (CWBA-384). */
  static float[] percents( float[] w, float total ) {
    float[] out = new float[ w.length ];
    for ( int k = 0; k < w.length; k++ ) {
      out[ k ] = -Math.round( w[ k ] * 100_000d / total ) / 1000f;
    }
    return out;
  }

  static float sum( float[] a ) {
    float s = 0;
    for ( float x : a ) {
      s += x;
    }
    return s;
  }
}
