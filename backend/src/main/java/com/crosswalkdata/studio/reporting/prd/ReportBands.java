/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.ElementAlignment;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentType;
import org.pentaho.reporting.engine.classic.core.filter.types.DateFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.PageFunction;
import org.pentaho.reporting.engine.classic.core.function.PageOfPagesFunction;
import org.pentaho.reporting.engine.classic.core.function.PageTotalFunction;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.studio.util.Json;

import java.awt.Color;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Report title band and page header/footer slots (CWBA-94), from {@code options.bands}:
 * <pre>{"title": true, "logo": "/public/logo.png",
 *  "header": {"left": {"token": "title"}, "center": {"token": "none"}, "right": {"token": "date"}, "pages": "all"},
 *  "footer": {"left": {"token": "filters"}, "center": {"token": "text", "text": "Confidential"}, "right": {"token": "page"}, "pages": "all"}}</pre>
 * Tokens: none, text, title, page (page X of Y), date, datetime, user, filters (the filter values used for this run).
 * Pages: all, first, last, notFirst, notLast.
 *
 * <p>Page slots print in paginated outputs (PDF, the print layout) and also go into the Excel sheet's print
 * header/footer, where Excel numbers every printed page ({@code &P}/{@code &N}). Single-stream outputs (CSV, HTML)
 * don't print them, since "page 1 of 1" would mislead there.</p>
 */
final class ReportBands {
  static final List<String> TOKENS = List.of( "none", "text", "title", "page", "date", "datetime", "user", "filters" );
  static final List<String> PAGES = List.of( "all", "first", "last", "notFirst", "notLast" );
  static final String PAGE_OF_PAGES = "studio_page_of_pages";
  static final String PAGE = "studio_page";
  static final String PAGE_TOTAL = "studio_page_total";
  /** Paginated outputs: PDF and other pageable writers, and the paged HTML of the print layout. */
  static final String PAGINATED = "OR(ISEXPORTTYPE(\"pageable\");ISEXPORTTYPE(\"table/html+pagination\"))";
  static final String DATE_FORMAT = "MMM d, yyyy";
  static final String DATETIME_FORMAT = "MMM d, yyyy h:mm a";
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern( DATE_FORMAT, Locale.US );
  private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern( DATETIME_FORMAT, Locale.US );

  private ReportBands() {
  }

  /** What the run knows that the spec doesn't: when, who, the filter summary, an alert line, the logo bytes. */
  static final class Context {
    final ZonedDateTime at;
    final String user;
    final String filters;
    final String alert;
    final byte[] logo;
    /** The report query's rows, for top/bottom formatting rules (fetched only if a rule needs them). */
    final ConditionalFormats.Rows rows;
    /** This run's prompt values (saved values where none given), for {prompt:…} in Excel's header (CWBA-176). */
    Map<String, List<String>> values = Map.of();
    /** Prompts that are report parameters (read live by the engine, so a .prpt keeps them). */
    java.util.Set<String> params = java.util.Set.of();
    /** A field's value in the first row, for {field:…} in Excel's header; fetched only when used. */
    java.util.function.Function<String, Object> firstRow = f -> null;

    Context( ZonedDateTime at, String user, String filters, String alert, byte[] logo ) {
      this( at, user, filters, alert, logo, () -> {
        throw new Json.BadRequest( "Top/bottom formatting needs the report's data" );
      } );
    }

    Context( ZonedDateTime at, String user, String filters, String alert, byte[] logo, ConditionalFormats.Rows rows ) {
      this.at = at;
      this.user = user == null ? "" : user;
      this.filters = filters == null ? "" : filters;
      this.alert = alert;
      this.logo = logo;
      this.rows = memo( rows );
    }

    private static ConditionalFormats.Rows memo( ConditionalFormats.Rows rows ) {
      List<List<Object>>[] cache = new List[ 1 ];
      return () -> {
        if ( cache[ 0 ] == null ) {
          cache[ 0 ] = rows.get();
        }
        return cache[ 0 ];
      };
    }
  }

  /**
   * CWBA-1011: a scheduled run's summary paragraph (or its "skipped" note) as the first thing on page 1, above the
   * title. Plain labels, so nothing in it is read as a formula or markup; kept out of CSV, which carries data rows only.
   * Only for report headers that stack their content (Studio's own and most converted ones): in a free-form header it
   * would overlap what is there, so it isn't added and the caller puts it in the email only.
   *
   * @return whether it was added
   */
  public static boolean addSummary( MasterReport report, String label, String text ) {
    Band header = report.getReportHeader();
    Object layout = header.getStyle().getStyleProperty( BandStyleKeys.LAYOUT );
    if ( header.getElementCount() > 0 && !BandStyleKeys.LAYOUT_BLOCK.equals( layout ) ) {
      return false;
    }
    header.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    Band b = new Band();
    b.setName( "studio-summary" );
    b.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    b.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    b.getStyle().setStyleProperty( ElementStyleKeys.PADDING_BOTTOM, 8f );
    if ( label != null ) {
      b.addElement( textElement( "studio-summary-label", label, 8, true, new Color( 0x5B, 0x61, 0x6B ), ElementAlignment.LEFT ) );
    }
    b.addElement( textElement( "studio-summary-text", text, 10, false, new Color( 0x1F, 0x23, 0x28 ), ElementAlignment.LEFT ) );
    FormulaExpression notCsv = new FormulaExpression();
    notCsv.setFormula( "=NOT(ISEXPORTTYPE(\"table/csv\"))" );
    b.setStyleExpression( ElementStyleKeys.VISIBLE, notCsv );
    header.addElement( 0, b );
    return true;
  }

  /**
   * Puts report-level content (charts, CWBA-98) at the top of page 1 above the column header row: before the
   * report header's copy of that row, creating the copy (and hiding the page header's row on page 1) if needed.
   */
  static void addAboveColumns( MasterReport report, List<org.pentaho.reporting.engine.classic.core.Element> elements ) {
    if ( elements.isEmpty() ) {
      return;
    }
    Band header = report.getReportHeader();
    header.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    int at = -1;
    for ( int i = 0; i < header.getElementCount(); i++ ) {
      if ( "studio-column-header".equals( header.getElement( i ).getName() ) ) {
        at = i;
        break;
      }
    }
    if ( at < 0 ) {
      Band columns = columnHeaderRow( report );
      at = header.getElementCount();
      if ( columns != null ) {
        header.addElement( (Band) columns.derive() );
        ensureFunction( report, PAGE, new PageFunction() );
        FormulaExpression fromPage2 = new FormulaExpression();
        fromPage2.setFormula( "=[" + PAGE + "]>1" );
        columns.setStyleExpression( ElementStyleKeys.VISIBLE, fromPage2 );
      }
    }
    for ( int i = 0; i < elements.size(); i++ ) {
      header.addElement( at + i, elements.get( i ) );
    }
  }

  static void apply( MasterReport report, JsonNode file, Context ctx, ReportCompiler.Template t ) {
    // Bands default to canvas layout (every child at 0,0); these hold several rows that must stack.
    report.getReportHeader().getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    report.getPageHeader().getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    report.getPageFooter().getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    JsonNode bands = file.path( "options" ).path( "bands" );
    String title = Json.text( file, "title", "Report" );
    String subtitle = Json.text( file.path( "options" ), "subtitle", "" );
    TitleTokens.check( title, file, "Title" );
    TitleTokens.check( subtitle, file, "Subtitle" );
    for ( String b : new String[] { "header", "footer" } ) {
      for ( String side : new String[] { "left", "center", "right" } ) {
        TitleTokens.check( Json.text( bands.path( b ).path( side ), "text", "" ), file, "Page " + b + " text" );
      }
    }
    boolean showTitle = showsTitle( bands );
    if ( showTitle || ctx.alert != null ) {
      // The engine prints the page header (which holds the column header row) before the report header. To read
      // title, then columns on page 1, the report header carries the title band plus a copy of the column header
      // row, and the page header's own column row starts on page 2. (Images in the page header don't reach the
      // HTML outputs, so the logo stays in the report header.)
      // CWBA-827: a report without band settings shows its title and, at the right, when it ran, as the editor does
      report.getReportHeader().addElement( titleBand( report, showTitle ? title : null, showTitle ? subtitle : "", ctx, t,
        showTitle && !bands.isObject() ) );
      Band columns = columnHeaderRow( report );
      if ( columns != null ) {
        report.getReportHeader().addElement( (Band) columns.derive() );
        ensureFunction( report, PAGE, new PageFunction() );
        FormulaExpression fromPage2 = new FormulaExpression();
        fromPage2.setFormula( "=[" + PAGE + "]>1" );
        columns.setStyleExpression( ElementStyleKeys.VISIBLE, fromPage2 );
      }
    }
    if ( !bands.isObject() ) {
      return;
    }
    JsonNode header = bands.path( "header" );
    JsonNode footer = bands.path( "footer" );
    if ( header.isObject() && hasContent( header ) ) {
      // before the column header row the compiler already placed in the page header
      report.getPageHeader().addElement( 0, slots( report, header, title, ctx, t, "studio-page-header" ) );
      excel( report, header, title, ctx, true );
    }
    if ( footer.isObject() && hasContent( footer ) ) {
      report.getPageFooter().addElement( slots( report, footer, title, ctx, t, "studio-page-footer" ) );
      excel( report, footer, title, ctx, false );
    }
  }

  /**
   * Whether the report shows its title band: unless band settings turn it off. A report without band settings (every
   * new one) shows it, as the editor has always shown the title (CWBA-827).
   */
  static boolean showsTitle( JsonNode bands ) {
    return !bands.isObject() || bands.path( "title" ).asBoolean( true );
  }

  /** The column header row the compiler put in the page header. */
  static Band columnHeaderRow( MasterReport report ) {
    for ( int i = 0; i < report.getPageHeader().getElementCount(); i++ ) {
      org.pentaho.reporting.engine.classic.core.Element e = report.getPageHeader().getElement( i );
      if ( e instanceof Band && "studio-column-header".equals( e.getName() ) ) {
        return (Band) e;
      }
    }
    return null;
  }

  static boolean hasContent( JsonNode band ) {
    for ( String side : new String[] { "left", "center", "right" } ) {
      String tok = token( band.path( side ) );
      if ( !"none".equals( tok ) && !( "text".equals( tok ) && Json.text( band.path( side ), "text", "" ).isBlank() ) ) {
        return true;
      }
    }
    return false;
  }

  static String token( JsonNode slot ) {
    String tok = Json.text( slot, "token", "none" );
    if ( !TOKENS.contains( tok ) ) {
      throw new Json.BadRequest( "Unknown header/footer item '" + tok + "'" );
    }
    return tok;
  }

  /** Text of a slot for this run; null for the page number, which the engine fills in per page. */
  static String text( JsonNode slot, String title, Context ctx ) {
    switch ( token( slot ) ) {
      case "text":
        return Json.text( slot, "text", "" );
      case "title":
        return title;
      case "date":
        return DATE.format( ctx.at );
      case "datetime":
        return DATETIME.format( ctx.at );
      case "user":
        return ctx.user;
      case "filters":
        return ctx.filters;
      case "page":
        return null;
      default:
        return "";
    }
  }

  static Band titleBand( MasterReport report, String title, String subtitle, Context ctx, ReportCompiler.Template t ) {
    return titleBand( report, title, subtitle, ctx, t, false );
  }

  /** @param ranAt also show, at the right, the date and time of the run (worked out when the report runs) */
  static Band titleBand( MasterReport report, String title, String subtitle, Context ctx, ReportCompiler.Template t, boolean ranAt ) {
    Band row = new Band();
    row.setName( "studio-title" );
    ElementStyleSheet rs = row.getStyle();
    rs.setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_ROW );
    rs.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    rs.setStyleProperty( ElementStyleKeys.PADDING_BOTTOM, 10f );
    if ( ctx.logo != null && title != null ) {
      Element logo = new Element();
      logo.setName( "studio-logo" );
      logo.setElementType( new ContentType() );
      try {
        logo.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, report.getResourceManager().createKey( ctx.logo ) );
      } catch ( org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException e ) {
        throw new Json.BadRequest( "The logo could not be read as an image" );
      }
      ElementStyleSheet ls = logo.getStyle();
      ls.setStyleProperty( ElementStyleKeys.MIN_WIDTH, 110f );
      ls.setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 44f );
      ls.setStyleProperty( ElementStyleKeys.MAX_HEIGHT, 44f );
      ls.setStyleProperty( ElementStyleKeys.SCALE, Boolean.TRUE );
      ls.setStyleProperty( ElementStyleKeys.KEEP_ASPECT_RATIO, Boolean.TRUE );
      ls.setStyleProperty( ElementStyleKeys.PADDING_RIGHT, 12f );
      row.addElement( logo );
    }
    Band text = new Band();
    text.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    text.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    if ( ctx.logo != null && title != null ) {
      text.getStyle().setStyleProperty( ElementStyleKeys.PADDING_LEFT, 12f ); // gap after the logo
    }
    if ( title != null ) {
      Element te = textElement( "studio-report-title", TitleTokens.resolve( title, ctx.values, f -> "" ), 16, true, t.ink, ElementAlignment.LEFT );
      TitleTokens.bind( te, title, ctx.params, ctx.values );
      text.addElement( te );
      if ( subtitle != null && !subtitle.isBlank() ) {
        Element se = textElement( "studio-report-subtitle", TitleTokens.resolve( subtitle, ctx.values, f -> "" ), 10, false, t.soft, ElementAlignment.LEFT );
        TitleTokens.bind( se, subtitle, ctx.params, ctx.values );
        text.addElement( se );
      }
    }
    if ( ctx.alert != null ) {
      text.addElement( textElement( "studio-alert", ctx.alert, 10, true, new Color( 0xB4, 0x23, 0x18 ), ElementAlignment.LEFT ) );
    }
    row.addElement( text );
    if ( ranAt ) {
      Element at = runtimeElement( "datetime", 8, t.soft, ElementAlignment.RIGHT );
      at.setName( "studio-report-ran-at" );
      at.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, 150f );
      row.addElement( at );
      // the band a report gets without band settings stays out of CSV, which carries data rows only
      FormulaExpression notCsv = new FormulaExpression();
      notCsv.setFormula( "=NOT(ISEXPORTTYPE(\"table/csv\"))" );
      row.setStyleExpression( ElementStyleKeys.VISIBLE, notCsv );
    }
    return row;
  }

  /**
   * CWBA-827: the date, date and time, or user of the run, worked out by the engine each time the report runs, so a
   * saved .prpt shows the day it is read and who reads it, not the day it was saved or who saved it.
   */
  static Element runtimeElement( String token, int size, Color color, ElementAlignment align ) {
    Element e = new Element();
    FormulaExpression value = new FormulaExpression();
    if ( "user".equals( token ) ) {
      e.setElementType( new LabelType() );
      value.setFormula( "=ENV(\"username\")" );
    } else {
      e.setElementType( new DateFieldType() );
      e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, "date".equals( token ) ? DATE_FORMAT : DATETIME_FORMAT );
      value.setFormula( "=NOW()" );
    }
    e.setAttributeExpression( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, value );
    ElementStyleSheet s = e.getStyle();
    s.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    s.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    s.setStyleProperty( TextStyleKeys.FONTSIZE, size );
    s.setStyleProperty( ElementStyleKeys.PAINT, color );
    s.setStyleProperty( ElementStyleKeys.ALIGNMENT, align );
    return e;
  }

  /** Whether a slot's text is worked out when the report runs (CWBA-827). */
  static boolean runtime( JsonNode slot ) {
    String tok = token( slot );
    return "date".equals( tok ) || "datetime".equals( tok ) || "user".equals( tok );
  }

  static Band slots( MasterReport report, JsonNode band, String title, Context ctx, ReportCompiler.Template t, String name ) {
    Band row = new Band();
    row.setName( name );
    ElementStyleSheet rs = row.getStyle();
    rs.setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_ROW );
    rs.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    rs.setStyleProperty( ElementStyleKeys.PADDING_TOP, 4f );
    rs.setStyleProperty( ElementStyleKeys.PADDING_BOTTOM, 4f );
    String[] sides = { "left", "center", "right" };
    ElementAlignment[] align = { ElementAlignment.LEFT, ElementAlignment.CENTER, ElementAlignment.RIGHT };
    for ( int i = 0; i < 3; i++ ) {
      JsonNode slot = band.path( sides[ i ] );
      Element e;
      if ( "page".equals( token( slot ) ) ) {
        ensurePageOfPages( report );
        e = new Element();
        e.setElementType( new TextFieldType() );
        e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD, PAGE_OF_PAGES );
        styleSlot( e, align[ i ], t );
      } else if ( runtime( slot ) ) {
        e = runtimeElement( token( slot ), 8, t.soft, align[ i ] );
      } else {
        String raw = text( slot, title, ctx );
        e = textElement( null, TitleTokens.resolve( raw, ctx.values, f -> "" ), 8, false, t.soft, align[ i ] );
        TitleTokens.bind( e, raw, ctx.params, ctx.values ); // {prompt:…}/{field:…} in a title or text slot (CWBA-176)
      }
      e.setName( name + "-" + sides[ i ] );
      e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, -33.333f );
      row.addElement( e );
    }
    String pages = Json.text( band, "pages", "all" );
    if ( !PAGES.contains( pages ) ) {
      throw new Json.BadRequest( "Header/footer pages must be one of " + PAGES );
    }
    FormulaExpression visible = new FormulaExpression();
    visible.setFormula( "=AND(" + PAGINATED + ";" + pageCondition( report, pages ) + ")" );
    row.setStyleExpression( ElementStyleKeys.VISIBLE, visible );
    return row;
  }

  static String pageCondition( MasterReport report, String pages ) {
    if ( "all".equals( pages ) ) {
      return "TRUE()";
    }
    ensureFunction( report, PAGE, new PageFunction() );
    if ( "first".equals( pages ) ) {
      return "[" + PAGE + "]=1";
    }
    if ( "notFirst".equals( pages ) ) {
      return "[" + PAGE + "]>1";
    }
    ensureFunction( report, PAGE_TOTAL, new PageTotalFunction() );
    return "last".equals( pages ) ? "[" + PAGE + "]=[" + PAGE_TOTAL + "]" : "[" + PAGE + "]<[" + PAGE_TOTAL + "]";
  }

  static void ensurePageOfPages( MasterReport report ) {
    PageOfPagesFunction f = new PageOfPagesFunction();
    f.setFormat( "Page {0} of {1}" );
    ensureFunction( report, PAGE_OF_PAGES, f );
  }

  static void ensureFunction( MasterReport report, String name, org.pentaho.reporting.engine.classic.core.function.AbstractFunction f ) {
    for ( org.pentaho.reporting.engine.classic.core.function.Expression e : report.getExpressions().getExpressions() ) {
      if ( name.equals( e.getName() ) ) {
        return;
      }
    }
    f.setName( name );
    report.addExpression( f );
  }

  static Element textElement( String name, String value, int size, boolean bold, Color color, ElementAlignment align ) {
    Element e = new Element();
    if ( name != null ) {
      e.setName( name );
    }
    e.setElementType( new LabelType() );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, value == null ? "" : value );
    ElementStyleSheet s = e.getStyle();
    s.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    s.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    s.setStyleProperty( TextStyleKeys.FONTSIZE, size );
    s.setStyleProperty( TextStyleKeys.BOLD, bold );
    s.setStyleProperty( ElementStyleKeys.PAINT, color );
    s.setStyleProperty( ElementStyleKeys.ALIGNMENT, align );
    return e;
  }

  private static void styleSlot( Element e, ElementAlignment align, ReportCompiler.Template t ) {
    ElementStyleSheet s = e.getStyle();
    s.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    s.setStyleProperty( TextStyleKeys.FONTSIZE, 8 );
    s.setStyleProperty( ElementStyleKeys.PAINT, t.soft );
    s.setStyleProperty( ElementStyleKeys.ALIGNMENT, align );
  }

  /** The same slots as the Excel sheet's print header/footer: Excel numbers each printed page (&P of &N). */
  static void excel( MasterReport report, JsonNode band, String title, Context ctx, boolean header ) {
    String[] sides = { "left", "center", "right" };
    String[][] keys = header
      ? new String[][] { { AttributeNames.Excel.PAGE_HEADER_LEFT }, { AttributeNames.Excel.PAGE_HEADER_CENTER }, { AttributeNames.Excel.PAGE_HEADER_RIGHT } }
      : new String[][] { { AttributeNames.Excel.PAGE_FOOTER_LEFT }, { AttributeNames.Excel.PAGE_FOOTER_CENTER }, { AttributeNames.Excel.PAGE_FOOTER_RIGHT } };
    for ( int i = 0; i < 3; i++ ) {
      String v = excelText( band.path( sides[ i ] ), title, ctx );
      if ( v != null && !v.isEmpty() ) {
        report.setAttribute( AttributeNames.Excel.NAMESPACE, keys[ i ][ 0 ], v );
        report.getReportHeader().setAttribute( AttributeNames.Excel.NAMESPACE, keys[ i ][ 0 ], v );
        report.getPageHeader().setAttribute( AttributeNames.Excel.NAMESPACE, keys[ i ][ 0 ], v );
      }
    }
  }

  /** Excel header/footer text: '&' starts a code there, so literal '&' is doubled; the page number uses &P/&N. */
  static String excelText( JsonNode slot, String title, Context ctx ) {
    if ( "page".equals( token( slot ) ) ) {
      return "Page &P of &N";
    }
    if ( "date".equals( token( slot ) ) ) {
      return "&D"; // Excel's date of printing, as the other outputs show the date of the run (CWBA-827)
    }
    if ( "datetime".equals( token( slot ) ) ) {
      return "&D &T";
    }
    String s = text( slot, title, ctx );
    if ( s == null ) {
      return null;
    }
    s = TitleTokens.resolve( s, ctx.values, ctx.firstRow ); // plain text there: this run's values
    s = s.replace( "&", "&&" );
    return s.length() > 80 ? s.substring( 0, 79 ) + "…" : s; // Excel caps a whole header at 255 characters
  }

  /**
   * "Status: Shipped, On Hold; Total > 1000" for the filters as run. Values come from this run's prompt values
   * when given (interactive prompts, schedule values), else from the report's saved query.
   */
  static String filterSummary( JsonNode file, Map<String, List<String>> runValues ) {
    Map<String, String> captions = new LinkedHashMap<>();
    for ( JsonNode f : file.path( "filters" ) ) {
      String caption = Json.text( f, "caption", null );
      if ( caption != null ) {
        captions.put( "id:" + Json.text( f, "id", "" ), caption );
        captions.putIfAbsent( "col:" + Json.text( f, "column", "" ), caption );
      }
    }
    List<String> parts = new ArrayList<>();
    for ( JsonNode f : file.path( "exec" ).path( "query" ).path( "filters" ) ) {
      String param = Json.text( f, "param", null );
      String caption = captions.getOrDefault( "id:" + param, captions.getOrDefault( "col:" + Json.text( f, "column", "" ),
        Json.text( f, "column", "" ) ) );
      List<String> vals = new ArrayList<>();
      if ( param != null && runValues.containsKey( param ) ) {
        vals.addAll( runValues.get( param ) );
      } else {
        f.path( "values" ).forEach( v -> vals.add( v.asText() ) );
      }
      String op = Json.text( f, "op", "EQUAL" );
      if ( vals.isEmpty() && !"IS_NULL".equals( op ) && !"NOT_NULL".equals( op ) ) {
        continue;
      }
      String agg = Json.text( f, "aggregation", "NONE" );
      if ( !"NONE".equals( agg ) ) {
        caption = AGG_WORDS.getOrDefault( agg, agg ) + " of " + caption; // a filter on a total (CWBA-175)
      }
      parts.add( describe( caption, op, vals ) );
    }
    return parts.isEmpty() ? "No filters" : String.join( "; ", parts );
  }

  static final Map<String, String> AGG_WORDS = Map.of( "SUM", "Total", "AVERAGE", "Average", "COUNT", "Count",
    "COUNT_DISTINCT", "Distinct count", "MINIMUM", "Minimum", "MAXIMUM", "Maximum" );

  static String describe( String caption, String op, List<String> vals ) {
    String list = String.join( ", ", vals );
    switch ( op ) {
      case "NOT_EQUAL":
      case "NOT_IN":
        return caption + ": not " + list;
      case "GT":
        return caption + " > " + list;
      case "GTE":
        return caption + " >= " + list; // ASCII: also prints in the PDF's built-in font (CWBA-177)
      case "LT":
        return caption + " < " + list;
      case "LTE":
        return caption + " <= " + list;
      case "BETWEEN":
        return caption + ": " + ( vals.size() > 1 ? vals.get( 0 ) + " – " + vals.get( 1 ) : list );
      case "CONTAINS":
        return caption + " contains " + list;
      case "NOT_CONTAINS":
        return caption + " doesn't contain " + list;
      case "BEGINS_WITH":
        return caption + " starts with " + list;
      case "ENDS_WITH":
        return caption + " ends with " + list;
      case "IS_NULL":
        return caption + " is empty";
      case "NOT_NULL":
        return caption + " is not empty";
      default:
        return caption + ": " + list;
    }
  }
}
