package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.TotalItemMaxFunction;
import org.pentaho.reporting.engine.classic.core.function.TotalItemMinFunction;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Conditional formatting rules on a report column (CWBA-95), compiled to engine style formulas (OpenFormula) on
 * the column's detail cells, so they work in every output format and in Report Designer. Rules ({@code column.rules}):
 * <pre>
 * {"kind": "value", "op": "LT", "values": [0], "style": {"color": "#c62828"}}             // GT GTE LT LTE EQ NEQ BETWEEN
 * {"kind": "rank", "rank": {"dir": "top", "n": 10, "percent": true}, "style": {"bold": true}}
 * {"kind": "scale", "scale": {"low": "#fde0dc", "high": "#c8e6c9"}}                        // background, min to max
 * {"kind": "icons", "icons": "arrows"}                                                      // or "traffic"
 * </pre>
 * For each style property (text colour, background, bold, italic) the first matching rule wins. Ranks, scales and
 * icons are evaluated per group: the innermost group that shows summaries, or the whole report when none does.
 *
 * <p>Value rules, scales and icons are plain formulas over the row and per-group min/max functions, so they stay live
 * in Report Designer. Top/bottom rules need each group's Nth value: the compiler runs the report's query once and
 * bakes the per-group thresholds into the formula. Studio compiles the report again for every run and schedule, so
 * its own output always uses that run's data; a saved .prpt keeps the cut-offs of the day it was saved (Report
 * Designer and Pentaho schedules don't recompute them), which the save dialog says ({@link PrptExporter#note}).</p>
 */
final class ConditionalFormats {
  static final List<String> KINDS = List.of( "value", "rank", "scale", "icons" );
  static final List<String> OPS = List.of( "GT", "GTE", "LT", "LTE", "EQ", "NEQ", "BETWEEN" );
  static final int MAX_RULES = 10;
  static final int MAX_GROUPS = 500;
  private static final Pattern HEX = Pattern.compile( "#[0-9a-fA-F]{6}" );
  private static final String[] ICON_ARROWS = { "▲ ", "► ", "▼ " };
  /**
   * The arrows in PDF: the built-in PDF font is written in Cp1252 (ReportCompiler.pdfText, CWBA-177), which has no
   * arrow glyphs, so a PDF would show the number without its icon. The colour still carries the meaning.
   */
  private static final String[] ICON_ARROWS_PDF = { "^ ", "> ", "v " };
  private static final String[] ICON_COLORS = { "#2e7d32", "#b26a00", "#c62828" };

  private ConditionalFormats() {
  }

  /** Whether any column of the report has a top/bottom rule. */
  static boolean hasRank( JsonNode file ) {
    for ( JsonNode c : file.path( "columns" ) ) {
      for ( JsonNode r : c.path( "rules" ) ) {
        if ( "rank".equals( Json.text( r, "kind", "value" ) ) ) {
          return true;
        }
      }
    }
    return false;
  }

  /** Data the rank rules need: the report query's rows (group columns first, then the report columns). */
  interface Rows {
    List<List<Object>> get();
  }

  static void apply( MasterReport report, Element cell, JsonNode file, JsonNode column, ReportBands.Context ctx ) {
    JsonNode rules = column.path( "rules" );
    if ( !rules.isArray() || rules.size() == 0 ) {
      return;
    }
    if ( rules.size() > MAX_RULES ) {
      throw new Json.BadRequest( "A column can have at most " + MAX_RULES + " formatting rules" );
    }
    String field = ref( Json.required( column, "column" ) );
    Scope scope = scope( file );
    Map<StyleKey, List<String[]>> branches = new LinkedHashMap<>(); // key -> [condition, value]
    String scaleBackground = null;
    String iconFormat = null;
    String iconColor = null;
    for ( JsonNode r : rules ) {
      String kind = Json.text( r, "kind", "value" );
      if ( !KINDS.contains( kind ) ) {
        throw new Json.BadRequest( "Unknown formatting rule '" + kind + "'" );
      }
      switch ( kind ) {
        case "value":
          addStyle( branches, valueCondition( field, r ), r.path( "style" ) );
          break;
        case "rank":
          addStyle( branches, rankCondition( field, r, file, column, scope, ctx ), r.path( "style" ) );
          break;
        case "scale":
          if ( scaleBackground == null ) {
            scaleBackground = scale( report, field, column, scope, r.path( "scale" ), file, ctx );
          }
          break;
        default:
          if ( iconFormat == null ) {
            String ratio = ratio( report, field, column, scope, file, ctx );
            String base = basePattern( column );
            iconFormat = "=IF(NOT(ISNUMBER(" + field + "));\"" + base + "\";IF(ISEXPORTTYPE(\"pageable/pdf\");"
              + icons( ratio, base, ICON_ARROWS_PDF ) + ";" + icons( ratio, base, ICON_ARROWS ) + "))";
            iconColor = "IF(" + ratio + ">=2/3;\"" + ICON_COLORS[ 0 ] + "\";IF(" + ratio + "<=1/3;\"" + ICON_COLORS[ 2 ]
              + "\";\"" + ICON_COLORS[ 1 ] + "\"))";
          }
      }
    }
    if ( iconColor != null ) {
      branches.computeIfAbsent( ElementStyleKeys.PAINT, k -> new ArrayList<>() ).add( new String[] { "ISNUMBER(" + field + ")", iconColor } );
    }
    for ( Map.Entry<StyleKey, List<String[]>> e : branches.entrySet() ) {
      String fallback = e.getKey() == ElementStyleKeys.BACKGROUND_COLOR && scaleBackground != null ? scaleBackground : null;
      cell.setStyleExpression( e.getKey(), formula( chain( e.getValue(), fallback ) ) );
    }
    if ( scaleBackground != null && !branches.containsKey( ElementStyleKeys.BACKGROUND_COLOR ) ) {
      cell.setStyleExpression( ElementStyleKeys.BACKGROUND_COLOR, formula( "=" + scaleBackground ) );
    }
    if ( iconFormat != null ) {
      cell.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, formula( iconFormat ) );
    }
  }

  // ------------------------------------------------------------------------------------------ rule pieces

  static String valueCondition( String field, JsonNode r ) {
    String op = Json.text( r, "op", "GT" );
    if ( !OPS.contains( op ) ) {
      throw new Json.BadRequest( "Unknown comparison '" + op + "'" );
    }
    List<String> v = new ArrayList<>();
    r.path( "values" ).forEach( x -> v.add( number( x ) ) );
    if ( v.isEmpty() || ( "BETWEEN".equals( op ) && v.size() < 2 ) ) {
      throw new Json.BadRequest( "The rule needs " + ( "BETWEEN".equals( op ) ? "two values" : "a value" ) );
    }
    String cmp;
    switch ( op ) {
      case "GT":
        cmp = field + ">" + v.get( 0 );
        break;
      case "GTE":
        cmp = field + ">=" + v.get( 0 );
        break;
      case "LT":
        cmp = field + "<" + v.get( 0 );
        break;
      case "LTE":
        cmp = field + "<=" + v.get( 0 );
        break;
      case "EQ":
        cmp = field + "=" + v.get( 0 );
        break;
      case "NEQ":
        cmp = field + "<>" + v.get( 0 );
        break;
      default:
        cmp = "AND(" + field + ">=" + v.get( 0 ) + ";" + field + "<=" + v.get( 1 ) + ")";
    }
    return "AND(ISNUMBER(" + field + ");" + cmp + ")";
  }

  static String number( JsonNode x ) {
    if ( !x.isNumber() && !( x.isTextual() && x.asText().trim().matches( "-?\\d+(\\.\\d+)?" ) ) ) {
      throw new Json.BadRequest( "Rule values must be numbers" );
    }
    return x.isNumber() ? x.numberValue().toString() : x.asText().trim();
  }

  /** Top/bottom N or N%: the row's value against its group's threshold, computed from the report's rows. */
  static String rankCondition( String field, JsonNode r, JsonNode file, JsonNode column, Scope scope, ReportBands.Context ctx ) {
    JsonNode rank = r.path( "rank" );
    boolean top = !"bottom".equals( Json.text( rank, "dir", "top" ) );
    boolean percent = rank.path( "percent" ).asBoolean( false );
    double n = rank.path( "n" ).asDouble( 10 );
    if ( !( n > 0 ) || ( percent && n > 100 ) ) {
      throw new Json.BadRequest( "Top/bottom needs a positive count (or a percentage up to 100)" );
    }
    int valueIdx = queryIndex( file, Json.required( column, "column" ), Json.text( column, "aggregation", "NONE" ) );
    List<Integer> keyIdx = new ArrayList<>();
    for ( int g = 0; g < scope.level; g++ ) {
      keyIdx.add( queryIndex( file, scope.columns.get( g ), "NONE" ) );
    }
    Map<List<Object>, List<Double>> byGroup = new LinkedHashMap<>();
    for ( List<Object> row : ctx.rows.get() ) {
      Object v = row.get( valueIdx );
      if ( v instanceof Number ) {
        List<Object> key = new ArrayList<>();
        keyIdx.forEach( k -> key.add( row.get( k ) ) );
        byGroup.computeIfAbsent( key, k -> new ArrayList<>() ).add( ( (Number) v ).doubleValue() );
      }
    }
    if ( byGroup.size() > MAX_GROUPS ) {
      throw new Json.BadRequest( "Top/bottom rules support up to " + MAX_GROUPS + " groups" );
    }
    if ( byGroup.isEmpty() ) {
      return "FALSE()";
    }
    List<String[]> thresholds = new ArrayList<>();
    for ( Map.Entry<List<Object>, List<Double>> e : byGroup.entrySet() ) {
      thresholds.add( new String[] { groupCondition( scope, e.getKey() ), literal( threshold( e.getValue(), top, n, percent ) ) } );
    }
    String thr = thresholds.size() == 1 && scope.level == 0 ? thresholds.get( 0 )[ 1 ] : chain( thresholds, "NA()" ).substring( 1 );
    return "AND(ISNUMBER(" + field + ");" + field + ( top ? ">=" : "<=" ) + thr + ")";
  }

  /** The Nth largest (top) or smallest (bottom) value; N% is a share of the group's rows, at least one. */
  static double threshold( List<Double> values, boolean top, double n, boolean percent ) {
    List<Double> sorted = new ArrayList<>( values );
    sorted.sort( top ? Comparator.reverseOrder() : Comparator.naturalOrder() );
    int k = percent ? (int) Math.max( 1, Math.ceil( sorted.size() * n / 100.0 ) ) : (int) Math.min( sorted.size(), Math.max( 1, Math.round( n ) ) );
    return sorted.get( k - 1 );
  }

  static String groupCondition( Scope scope, List<Object> key ) {
    if ( key.isEmpty() ) {
      return "TRUE()";
    }
    List<String> parts = new ArrayList<>();
    for ( int g = 0; g < key.size(); g++ ) {
      String f = ref( scope.columns.get( g ) );
      Object v = key.get( g );
      java.time.LocalDateTime date = dateKey( v, "DATE".equals( scope.dataTypes.get( g ) ) );
      parts.add( v == null ? "ISNA(" + f + ")" : date != null ? dateEquals( f, date )
        : v instanceof Number ? f + "=" + literal( ( (Number) v ).doubleValue() )
        : f + "=\"" + String.valueOf( v ).replace( "\"", "\"\"" ) + "\"" );
    }
    return parts.size() == 1 ? parts.get( 0 ) : "AND(" + String.join( ";", parts ) + ")";
  }

  /**
   * The group key as a date and time, when the group is on a date: the compiler's rows hold dates as text
   * ("2004-01-01T09:30:15", from {@link Json#value}), while the engine's field holds a java.sql.Date or Timestamp
   * whose own text differs, so dates are matched by their parts instead of as text.
   */
  static java.time.LocalDateTime dateKey( Object v, boolean dateGroup ) {
    if ( v instanceof java.util.Date ) {
      return java.time.LocalDateTime.ofInstant( java.time.Instant.ofEpochMilli( ( (java.util.Date) v ).getTime() ), java.time.ZoneId.systemDefault() );
    }
    if ( dateGroup && v instanceof String ) {
      String t = ( (String) v ).trim();
      try {
        return t.length() == 10 ? java.time.LocalDate.parse( t ).atStartOfDay() : java.time.LocalDateTime.parse( t.replace( ' ', 'T' ) );
      } catch ( java.time.format.DateTimeParseException e ) {
        return null;
      }
    }
    return null;
  }

  /**
   * The field is this date and time, to the second ({@code false} for an empty field). The engine's YEAR ... SECOND
   * functions round (17:00:00 gives minute 0, second 59), so the field is compared as the engine's date number with
   * DATE()+TIME(), which uses the same day count: within [key, key + 1 s), as the key has no milliseconds.
   */
  static String dateEquals( String f, java.time.LocalDateTime t ) {
    String key = "(DATE(" + t.getYear() + ";" + t.getMonthValue() + ";" + t.getDayOfMonth() + ")+TIME(" + t.getHour() + ";" + t.getMinute()
      + ";" + t.getSecond() + "))";
    String d = "(" + f + "*1-" + key + ")";
    // 1 s is 0.0000115741 days; the window allows for rounding in the day count (well under a millisecond)
    return "IF(ISNA(" + f + ");FALSE();AND(" + d + ">-0.00000001;" + d + "<0.0000115))";
  }

  /** Background from low to high colour in five steps of the value's position between its group's min and max. */
  static String scale( MasterReport report, String field, JsonNode column, Scope scope, JsonNode s, JsonNode file,
                       ReportBands.Context ctx ) {
    String low = hex( Json.text( s, "low", "#fde0dc" ) );
    String high = hex( Json.text( s, "high", "#c8e6c9" ) );
    String r = ratio( report, field, column, scope, file, ctx );
    StringBuilder f = new StringBuilder();
    int steps = 5;
    for ( int i = 0; i < steps - 1; i++ ) {
      f.append( "IF(" ).append( r ).append( "<" ).append( ( i + 1 ) ).append( "/" ).append( steps ).append( ";\"" )
        .append( mix( low, high, i / (double) ( steps - 1 ) ) ).append( "\";" );
    }
    f.append( '"' ).append( high ).append( '"' );
    f.append( ")".repeat( steps - 1 ) );
    return "IF(ISNUMBER(" + field + ");" + f + ";\"\")";
  }

  /** ([value] - group min) / (group max - group min), from per-group total min/max functions (0.5 when flat). */
  static String ratio( MasterReport report, String field, JsonNode column, Scope scope, JsonNode file, ReportBands.Context ctx ) {
    String col = Json.required( column, "column" );
    if ( CalcColumns.isCalc( column ) ) {
      return bakedRatio( field, column, scope, file, ctx );
    }
    String min = "studio_cf_min_" + safe( col );
    String max = "studio_cf_max_" + safe( col );
    if ( !has( report, min ) ) {
      TotalItemMinFunction fmin = new TotalItemMinFunction();
      fmin.setName( min );
      fmin.setField( col );
      fmin.setGroup( scope.group );
      report.addExpression( fmin );
      TotalItemMaxFunction fmax = new TotalItemMaxFunction();
      fmax.setName( max );
      fmax.setField( col );
      fmax.setGroup( scope.group );
      report.addExpression( fmax );
    }
    return "IF([" + max + "]=[" + min + "];0.5;(" + field + "-[" + min + "])/([" + max + "]-[" + min + "]))";
  }

  /**
   * Ratio for a calculated column: the engine's total min/max functions see shares (% of total/group) before their
   * totals are known, so each group's min and max come from the data pass, as for top/bottom thresholds.
   */
  static String bakedRatio( String field, JsonNode column, Scope scope, JsonNode file, ReportBands.Context ctx ) {
    int valueIdx = queryIndex( file, Json.required( column, "column" ), "NONE" );
    List<Integer> keyIdx = new ArrayList<>();
    for ( int g = 0; g < scope.level; g++ ) {
      keyIdx.add( queryIndex( file, scope.columns.get( g ), "NONE" ) );
    }
    Map<List<Object>, double[]> byGroup = new LinkedHashMap<>();
    for ( List<Object> row : ctx.rows.get() ) {
      Object v = row.get( valueIdx );
      if ( v instanceof Number ) {
        List<Object> key = new ArrayList<>();
        keyIdx.forEach( k -> key.add( row.get( k ) ) );
        double d = ( (Number) v ).doubleValue();
        byGroup.merge( key, new double[] { d, d }, ( a, b ) -> new double[] { Math.min( a[ 0 ], b[ 0 ] ), Math.max( a[ 1 ], b[ 1 ] ) } );
      }
    }
    if ( byGroup.size() > MAX_GROUPS ) {
      throw new Json.BadRequest( "Colour scales and arrows on calculated columns support up to " + MAX_GROUPS + " groups" );
    }
    if ( byGroup.isEmpty() ) {
      return "0.5";
    }
    List<String[]> mins = new ArrayList<>();
    List<String[]> maxs = new ArrayList<>();
    for ( Map.Entry<List<Object>, double[]> e : byGroup.entrySet() ) {
      String cond = groupCondition( scope, e.getKey() );
      mins.add( new String[] { cond, literal( e.getValue()[ 0 ] ) } );
      maxs.add( new String[] { cond, literal( e.getValue()[ 1 ] ) } );
    }
    String min = scope.level == 0 ? mins.get( 0 )[ 1 ] : "(" + chain( mins, "0" ).substring( 1 ) + ")";
    String max = scope.level == 0 ? maxs.get( 0 )[ 1 ] : "(" + chain( maxs, "0" ).substring( 1 ) + ")";
    return "IF(" + max + "=" + min + ";0.5;(" + field + "-" + min + ")/(" + max + "-" + min + "))";
  }

  static String mix( String a, String b, double t ) {
    int ca = Integer.parseInt( a.substring( 1 ), 16 );
    int cb = Integer.parseInt( b.substring( 1 ), 16 );
    int[] out = new int[ 3 ];
    for ( int i = 0; i < 3; i++ ) {
      int sh = 16 - 8 * i;
      int x = ( ca >> sh ) & 0xff;
      int y = ( cb >> sh ) & 0xff;
      out[ i ] = (int) Math.round( x + ( y - x ) * t );
    }
    return String.format( Locale.ROOT, "#%02x%02x%02x", out[ 0 ], out[ 1 ], out[ 2 ] );
  }

  /** The format with the icon for the value's third of its group's range. */
  static String icons( String ratio, String base, String[] icons ) {
    return "IF(" + ratio + ">=2/3;\"" + withIcon( icons[ 0 ], base ) + "\";IF(" + ratio + "<=1/3;\"" + withIcon( icons[ 2 ], base ) + "\";\""
      + withIcon( icons[ 1 ], base ) + "\"))";
  }

  /**
   * The icon in front of the number, also for negatives: java.text puts the minus before a prefix ("-▼ 5"),
   * so an explicit negative subpattern keeps it after the icon ("▼ -5").
   */
  static String withIcon( String icon, String base ) {
    if ( base.contains( ";" ) ) {
      String[] parts = base.split( ";", 2 );
      return icon + parts[ 0 ] + ";" + icon + parts[ 1 ];
    }
    return icon + base + ";" + icon + "-" + base;
  }

  static String basePattern( JsonNode column ) {
    String fmt = ReportCompiler.dataFormat( column.path( "format" ), Json.text( column, "dataType", "" ) );
    return ( fmt == null ? "#,##0.##" : fmt ).replace( "\"", "\"\"" );
  }

  // ------------------------------------------------------------------------------------------- plumbing

  /** Which group the per-group rules use: the innermost one that shows summaries (level = groups above + 1). */
  static final class Scope {
    final String group;
    final int level;
    final List<String> columns;
    final List<String> dataTypes;

    Scope( String group, int level, List<String> columns, List<String> dataTypes ) {
      this.group = group;
      this.level = level;
      this.columns = columns;
      this.dataTypes = dataTypes;
    }
  }

  static Scope scope( JsonNode file ) {
    List<String> cols = new ArrayList<>();
    List<String> types = new ArrayList<>();
    int level = 0;
    String group = null;
    int i = 0;
    for ( JsonNode g : file.path( "groups" ) ) {
      cols.add( Json.required( g, "column" ) );
      types.add( Json.text( g, "dataType", "" ) );
      i++;
      if ( g.path( "showSummary" ).asBoolean( true ) ) {
        level = i;
        group = ReportCompiler.groupName( i - 1 );
      }
    }
    return new Scope( group, level, cols, types );
  }

  /** Position of a column in the saved query's selections (the rows' layout). */
  static int queryIndex( JsonNode file, String column, String aggregation ) {
    // calculated columns come after the query fields in the rows (ReportCompiler.withCalc)
    CalcColumns.Plan plan = CalcColumns.plan( file );
    for ( int k = 0; k < plan.ordered.size(); k++ ) {
      if ( plan.ordered.get( k ).name.equals( column ) ) {
        return plan.fields.size() + k;
      }
    }
    int i = 0;
    int byColumn = -1;
    for ( JsonNode c : file.path( "exec" ).path( "query" ).path( "columns" ) ) {
      if ( column.equals( Json.text( c, "column", "" ) ) ) {
        if ( aggregation.equals( Json.text( c, "aggregation", "NONE" ) ) ) {
          return i;
        }
        byColumn = byColumn < 0 ? i : byColumn;
      }
      i++;
    }
    if ( byColumn < 0 ) {
      throw new Json.BadRequest( "Column " + column + " is not in the report's saved query; save the report again" );
    }
    return byColumn;
  }

  private static void addStyle( Map<StyleKey, List<String[]>> branches, String cond, JsonNode style ) {
    String color = Json.text( style, "color", null );
    String bg = Json.text( style, "background", null );
    if ( color != null ) {
      branches.computeIfAbsent( ElementStyleKeys.PAINT, k -> new ArrayList<>() ).add( new String[] { cond, "\"" + hex( color ) + "\"" } );
    }
    if ( bg != null ) {
      branches.computeIfAbsent( ElementStyleKeys.BACKGROUND_COLOR, k -> new ArrayList<>() ).add( new String[] { cond, "\"" + hex( bg ) + "\"" } );
    }
    if ( style.path( "bold" ).asBoolean( false ) ) {
      branches.computeIfAbsent( TextStyleKeys.BOLD, k -> new ArrayList<>() ).add( new String[] { cond, "TRUE()" } );
    }
    if ( style.path( "italic" ).asBoolean( false ) ) {
      branches.computeIfAbsent( TextStyleKeys.ITALIC, k -> new ArrayList<>() ).add( new String[] { cond, "TRUE()" } );
    }
  }

  /** "=IF(c1;v1;IF(c2;v2;fallback))"; fallback null keeps the cell's own style. */
  static String chain( List<String[]> branches, String fallback ) {
    StringBuilder f = new StringBuilder( "=" );
    for ( String[] b : branches ) {
      f.append( "IF(" ).append( b[ 0 ] ).append( ';' ).append( b[ 1 ] ).append( ';' );
    }
    f.append( fallback == null ? "NA()" : fallback );
    f.append( ")".repeat( branches.size() ) );
    return f.toString();
  }

  private static FormulaExpression formula( String f ) {
    FormulaExpression e = new FormulaExpression();
    e.setFormula( f );
    return e;
  }

  static String ref( String column ) {
    if ( column.contains( "]" ) ) {
      throw new Json.BadRequest( "Unsupported column name for formatting rules: " + column );
    }
    return "[" + column + "]";
  }

  static String hex( String css ) {
    if ( css == null || !HEX.matcher( css ).matches() ) {
      throw new Json.BadRequest( "Colours must be #rrggbb" );
    }
    return css.toLowerCase( Locale.ROOT );
  }

  static String literal( double d ) {
    return d == Math.rint( d ) && Math.abs( d ) < 1e15 ? String.valueOf( (long) d ) : java.math.BigDecimal.valueOf( d ).toPlainString();
  }

  private static String safe( String s ) {
    return s.replaceAll( "[^A-Za-z0-9_]", "_" );
  }

  private static boolean has( MasterReport report, String name ) {
    for ( Expression e : report.getExpressions().getExpressions() ) {
      if ( name.equals( e.getName() ) ) {
        return true;
      }
    }
    return false;
  }
}
