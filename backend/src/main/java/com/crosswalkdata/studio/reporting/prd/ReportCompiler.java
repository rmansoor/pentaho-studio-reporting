/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.util.QueryXmlHelper;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.ElementAlignment;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.SubGroupBody;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.filter.types.MessageType;
import org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.function.AbstractFunction;
import org.pentaho.reporting.engine.classic.core.function.CountDistinctFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemAvgFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.function.GroupCountFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemHideFunction;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.ItemMaxFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemMinFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.engine.classic.core.function.RowBandingFunction;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.BorderStyle;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.reporting.engine.classic.core.wizard.AutoGeneratorUtility;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.reporting.platform.plugin.connection.PentahoPmdConnectionProvider;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import org.pentaho.studio.util.Json;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compiles a Studio report (.xtable JSON with its {@code exec.query} snapshot) into a Pentaho Reporting
 * {@link MasterReport} (CWBA-84 spike, CWBA-87).
 *
 * <ul>
 *   <li><b>Data:</b> a {@link PmdDataFactory} holding the same Metadata query Studio runs, serialized to MQL,
 *   so security and row limits stay in Metadata and the report stays portable to Report Designer. Filters
 *   that carry a {@code param} become MQL parameters bound to report parameters (prompts).</li>
 *   <li><b>Detail rows:</b> built here, one typed cell per column (conditional formatting needs per-cell
 *   style formulas, which wizard-generated cells can't carry).</li>
 *   <li><b>Column header (page header), group headers, group summaries, grand total:</b> plain engine elements and functions placed
 *   directly on the report. The wizard only generates a summary row for the innermost group and no grand
 *   total, and it leaves bands that already have content alone. Plain elements also keep the .prpt free of
 *   Studio classes, so it opens in a stock Report Designer.</li>
 *   <li><b>Templates:</b> band styles from {@link Template}.</li>
 * </ul>
 */
public class ReportCompiler {
  static final String QUERY_NAME = "default";
  static final String ROW_NUMBER = "studio_row_number";

  private final MetadataResource metadata;

  public ReportCompiler() {
    this( new MetadataResource() );
  }

  public ReportCompiler( MetadataResource metadata ) {
    this.metadata = metadata;
  }

  public MasterReport compile( JsonNode file ) throws Exception {
    return compile( file, Collections.emptyMap() );
  }

  /**
   * @param paramValues prompt values for this run, by parameter name (the filter's id); missing names
   *                    use the values saved in the report.
   */
  public MasterReport compile( JsonNode file, Map<String, List<String>> paramValues ) throws Exception {
    return compile( file, paramValues, null );
  }

  /**
   * @param alert a line shown under the title for this run (a scheduled alert that fired), or null
   */
  public MasterReport compile( JsonNode file, Map<String, List<String>> given, String alert ) throws Exception {
    // CWBA-103: formula defaults for prompts without a value in this run, then the prompts' validation
    Map<String, List<String>> paramValues = PromptRules.resolve( file, given );
    if ( com.crosswalkdata.studio.reporting.sources.SourceQuery.has( file ) ) {
      return compileSource( file, paramValues, alert );
    }
    CalcColumns.Plan plan = CalcColumns.plan( file );
    JsonNode base = withRunValues( checkCompilable( file ), paramValues );
    JsonNode query = ReportCrosstab.isCrosstab( file ) ? ReportCrosstab.withCrosstabSort( base, file )
      : CalcColumns.withRankSort( base, file, plan );
    Map<String, MetadataResource.Prompt> prompts = new LinkedHashMap<>();
    String mql = mql( query, prompts );

    MasterReport report = new MasterReport();
    report.setName( Json.text( file, "title", "Report" ) );
    try {
      // the platform's environment: drill links (CWBA-101) resolve the server URL (ENV("pentahoBaseURL"), the server URL with the webapp path)
      report.setReportEnvironment( new org.pentaho.reporting.platform.plugin.PentahoReportEnvironment( report.getConfiguration() ) );
    } catch ( RuntimeException | LinkageError e ) {
      // outside the platform (tests): the engine's default environment
    }
    report.setDataFactory( dataFactory( Json.required( query, "domain" ), mql ) );
    report.setQuery( QUERY_NAME );
    int limit = query.path( "limit" ).asInt( 0 );
    if ( limit > 0 ) {
      report.setQueryLimit( limit );
    }
    applyPrompts( report, prompts, labels( file ), paramValues );
    // exact totals of averages and distinct counts (CWBA-522): their queries go into this report's data source
    EngineTotals.register( file, base, q -> mql( q, new LinkedHashMap<>() ),
      ( name, q ) -> ( (PmdDataFactory) report.getDataFactory() ).setQuery( name, q, null, null ) );
    ReportBands.Context ctx = new ReportBands.Context( java.time.ZonedDateTime.now(), sessionUser(),
      ReportBands.filterSummary( file, paramValues ), alert, logo( file.path( "options" ).path( "bands" ) ),
      () -> withCalc( plan, rows( query, paramValues ) ) );
    ctx.values = TitleTokens.runValues( file, paramValues );
    ctx.params = prompts.keySet();
    ctx.firstRow = field -> firstRowValue( ctx, query, plan, field );
    layout( report, withModelFormats( file, modelMasks( file ) ), ctx );
    // sub-reports (CWBA-102): each child's query goes into this report's metadata data source
    ReportSubreports.attach( report, file, ( def, queryName ) -> child( file, def, queryName, paramValues ),
      ( name, q ) -> ( (PmdDataFactory) report.getDataFactory() ).setQuery( name, q, null, null ) );
    return report;
  }

  /** Reads a saved Studio file (JSON) from the repository; replaceable in tests. */
  java.util.function.Function<String, JsonNode> files = ReportCompiler::readRepositoryJson;

  public static JsonNode readRepositoryJson( String path ) {
    org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
      org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
    org.pentaho.platform.api.repository2.unified.RepositoryFile f = repo == null ? null : repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      throw new Json.BadRequest( "Sub-report not found (or not readable): " + path );
    }
    try ( java.io.InputStream in = repo.getDataForRead( f.getId(),
      org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData.class ).getInputStream() ) {
      return Json.parse( new String( in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8 ) );
    } catch ( java.io.IOException e ) {
      throw new IllegalStateException( "Could not read " + path, e );
    }
  }

  /** Compiles a sub-report's child: a saved Studio table report on the parent's data model. */
  ReportSubreports.Child child( JsonNode parent, JsonNode def, String queryName, Map<String, List<String>> paramValues ) {
    String target = Json.required( def, "target" );
    if ( !target.toLowerCase( Locale.ROOT ).endsWith( ".xtable" ) ) {
      throw new Json.BadRequest( "A sub-report must be a Studio report (.xtable)" );
    }
    JsonNode file = files.apply( target );
    JsonNode query = checkCompilable( file );
    if ( ReportCrosstab.isCrosstab( file ) || file.path( "subreports" ).size() > 0 ) {
      throw new Json.BadRequest( "Sub-report " + target + " must be a table report without sub-reports of its own" );
    }
    JsonNode parentQuery = parent.path( "exec" ).path( "query" );
    if ( !Json.text( query, "domain", "" ).equals( Json.text( parentQuery, "domain", "" ) ) ) {
      throw new Json.BadRequest( "Sub-report " + target + " must use the same data model as this report" );
    }
    CalcColumns.Plan plan = CalcColumns.plan( file );
    JsonNode q = CalcColumns.withRankSort( query, file, plan );
    Map<String, MetadataResource.Prompt> prompts = new LinkedHashMap<>();
    String childMql = mql( q, prompts );
    MasterReport child = new MasterReport();
    ReportBands.Context ctx = new ReportBands.Context( java.time.ZonedDateTime.now(), sessionUser(), "", null,
      logo( file.path( "options" ).path( "bands" ) ), () -> withCalc( plan, rows( q, paramValues ) ) );
    layout( child, file, ctx );
    return new ReportSubreports.Child( child, queryName, childMql, prompts.keySet() );
  }

  /**
   * A report on an approved SQL connection or Mondrian catalog (CWBA-104): the engine's data factory for the source
   * (allow-list and query checks inside), the source's parameters as report parameters (bound by the engine, never
   * pasted into the query), then the same layout as any report.
   */
  MasterReport compileSource( JsonNode file, Map<String, List<String>> paramValues, String alert ) throws Exception {
    checkCompilable( file );
    JsonNode source = file.path( "source" );
    if ( file.path( "subreports" ).size() > 0 ) {
      throw new Json.BadRequest( "Sub-reports need a metadata model; this report uses a query" );
    }
    com.crosswalkdata.studio.reporting.sources.SourceRegistry registry = new com.crosswalkdata.studio.reporting.sources.SourceRegistry();
    MasterReport report = new MasterReport();
    report.setName( Json.text( file, "title", "Report" ) );
    try {
      report.setReportEnvironment( new org.pentaho.reporting.platform.plugin.PentahoReportEnvironment( report.getConfiguration() ) );
    } catch ( RuntimeException | LinkageError e ) {
      // outside the platform
    }
    report.setDataFactory( com.crosswalkdata.studio.reporting.sources.SourceQuery.factory( source, registry ) );
    report.setQuery( com.crosswalkdata.studio.reporting.sources.SourceQuery.QUERY );
    int limit = file.path( "options" ).path( "rowLimit" ).asInt( 0 );
    report.setQueryLimit( limit > 0 ? Math.min( limit, com.crosswalkdata.studio.reporting.sources.SourceQuery.MAX_ROWS )
      : com.crosswalkdata.studio.reporting.sources.SourceQuery.MAX_ROWS );
    report.setQueryTimeout( com.crosswalkdata.studio.reporting.sources.SourceQuery.TIMEOUT_SECONDS );
    org.pentaho.reporting.engine.classic.core.DataRow typed = com.crosswalkdata.studio.reporting.sources.SourceQuery.parameters( source, paramValues, 0 );
    org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition defs =
      new org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition();
    for ( JsonNode p : source.path( "params" ) ) {
      String name = Json.required( p, "name" );
      Object v = typed.get( name );
      Class<?> type = p.path( "multi" ).asBoolean( false ) ? Object[].class
        : "NUMERIC".equals( Json.text( p, "type", "STRING" ) ) ? java.math.BigDecimal.class
        : "DATE".equals( Json.text( p, "type", "STRING" ) ) ? java.sql.Date.class : String.class;
      org.pentaho.reporting.engine.classic.core.parameters.PlainParameter pp =
        new org.pentaho.reporting.engine.classic.core.parameters.PlainParameter( name, type );
      pp.setDefaultValue( v );
      pp.setParameterAttribute( org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames.Core.NAMESPACE,
        org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames.Core.LABEL, Json.text( p, "label", name ) );
      defs.addParameterDefinition( pp );
      report.getParameterValues().put( name, v );
    }
    report.setParameterDefinition( defs );
    ReportBands.Context ctx = new ReportBands.Context( java.time.ZonedDateTime.now(), sessionUser(), describeParams( source, paramValues ), alert,
      logo( file.path( "options" ).path( "bands" ) ), () -> {
        CalcColumns.Plan plan = CalcColumns.plan( file );
        try {
          @SuppressWarnings( "unchecked" )
          List<List<Object>> rows = (List<List<Object>>) com.crosswalkdata.studio.reporting.sources.SourceQuery.run( source, paramValues, 0, registry ).get( "rows" );
          return withCalc( plan, rows );
        } catch ( Exception e ) {
          throw new IllegalStateException( e );
        }
      } );
    layout( report, file, ctx );
    return report;
  }

  /** "Region: EMEA; From: 2004-01-01" for the report's filter summary. */
  static String describeParams( JsonNode source, Map<String, List<String>> values ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode p : source.path( "params" ) ) {
      List<String> v = values.get( Json.text( p, "name", "" ) );
      if ( v != null && !v.isEmpty() ) {
        out.add( Json.text( p, "label", Json.text( p, "name", "" ) ) + ": " + String.join( ", ", v ) );
      }
    }
    return String.join( "; ", out );
  }

  /**
   * The query with this run's prompt values in its filters (CWBA-103): a prompt saved without a value (e.g. a
   * cascading Region left at All) still filters when a value is given, and formula defaults apply even where the
   * engine's parameter typing would not (dates). The MQL parameters keep these values as their defaults.
   */
  public static JsonNode withRunValues( JsonNode query, Map<String, List<String>> paramValues ) {
    if ( paramValues.isEmpty() ) {
      return query;
    }
    com.fasterxml.jackson.databind.node.ObjectNode q = query.deepCopy();
    for ( JsonNode f : q.path( "filters" ) ) {
      String param = Json.text( f, "param", null );
      if ( param != null && paramValues.containsKey( param ) ) {
        com.fasterxml.jackson.databind.node.ArrayNode vs = ( (com.fasterxml.jackson.databind.node.ObjectNode) f ).putArray( "values" );
        paramValues.get( param ).forEach( vs::add );
      }
    }
    return q;
  }

  /** The report query's rows with this run's prompt values (for top/bottom formatting thresholds). */
  @SuppressWarnings( "unchecked" )
  List<List<Object>> rows( JsonNode query, Map<String, List<String>> paramValues ) {
    com.fasterxml.jackson.databind.node.ObjectNode q = query.deepCopy();
    for ( JsonNode f : q.path( "filters" ) ) {
      String param = Json.text( f, "param", null );
      if ( param != null && paramValues.containsKey( param ) ) {
        com.fasterxml.jackson.databind.node.ArrayNode vs = ( (com.fasterxml.jackson.databind.node.ObjectNode) f ).putArray( "values" );
        paramValues.get( param ).forEach( vs::add );
      }
    }
    Map<String, Object> res = metadata.runQuery( org.pentaho.studio.render.StudioParams.none().applyReport( q ) );
    return (List<List<Object>>) res.get( "rows" );
  }

  static final String PDF_ENCODING = "org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.Encoding";

  /**
   * PDF text encoding for the report's built-in font (CWBA-177). The server's engine configuration
   * (WEB-INF/classes/classic-engine.properties) sets the PDF encoding to UTF-8, which is no PDF font encoding: with
   * the built-in SansSerif (Helvetica) every non-ASCII character was dropped ("A – B · é" printed "A B"). Cp1252,
   * the standard encoding of the built-in fonts, prints all Western European text. Scripts beyond it (Polish ł,
   * Cyrillic, CJK) need an embedded Unicode font, which depends on the server's installed fonts.
   */
  static void pdfText( MasterReport report ) {
    report.getReportConfiguration().setConfigProperty( PDF_ENCODING, "Cp1252" );
  }

  /** A field of the first row (query fields, then calculated columns in evaluation order), for {field:…}. */
  static Object firstRowValue( ReportBands.Context ctx, JsonNode query, CalcColumns.Plan plan, String field ) {
    List<String> names = new ArrayList<>( CalcColumns.fields( query ) );
    plan.ordered.forEach( c -> names.add( c.name ) );
    int i = names.indexOf( field );
    List<List<Object>> rows = ctx.rows.get();
    return i < 0 || rows.isEmpty() || i >= rows.get( 0 ).size() ? null : rows.get( 0 ).get( i );
  }

  /** Query rows with the calculated values appended (in evaluation order), for conditional-formatting data. */
  static List<List<Object>> withCalc( CalcColumns.Plan plan, List<List<Object>> rows ) {
    if ( plan.isEmpty() ) {
      return rows;
    }
    List<Object[]> calc = CalcColumns.evaluate( plan, rows );
    List<List<Object>> out = new ArrayList<>( rows.size() );
    for ( int i = 0; i < rows.size(); i++ ) {
      List<Object> r = new ArrayList<>( rows.get( i ) );
      r.addAll( java.util.Arrays.asList( calc.get( i ) ) );
      out.add( r );
    }
    return out;
  }

  static String sessionUser() {
    org.pentaho.platform.api.engine.IPentahoSession s = org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession();
    return s == null ? "" : s.getName();
  }

  /** Largest logo accepted. */
  static final int MAX_LOGO_BYTES = 2 * 1024 * 1024;

  /**
   * The title band's logo, read from the repository as the current user (so repository permissions apply)
   * and embedded in the report: it renders without a further lookup and travels into the .prpt copy.
   * {@code companyLogo: true} (CWBA-1493) is the server's company logo instead, read from the published brand at
   * each run; none when the server has no brand, and the report still runs.
   */
  static byte[] logo( JsonNode bands ) {
    if ( !bands.path( "title" ).asBoolean( true ) ) {
      return null;
    }
    if ( bands.path( "companyLogo" ).asBoolean( false ) ) {
      return BrandReports.companyLogo();
    }
    String path = Json.text( bands, "logo", null );
    if ( path == null || path.isBlank() ) {
      return null;
    }
    if ( !path.toLowerCase( Locale.ROOT ).matches( ".*\\.(png|jpe?g|gif)$" ) ) {
      throw new Json.BadRequest( "The logo must be a PNG, JPEG or GIF image" );
    }
    org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
      org.pentaho.platform.engine.core.system.PentahoSystem.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
    org.pentaho.platform.api.repository2.unified.RepositoryFile f = repo == null ? null : repo.getFile( path );
    if ( f == null || f.isFolder() ) {
      throw new Json.BadRequest( "Logo not found: " + path );
    }
    if ( f.getFileSize() > MAX_LOGO_BYTES ) {
      throw new Json.BadRequest( "The logo is larger than 2 MB" );
    }
    try ( java.io.InputStream in = repo.getDataForRead( f.getId(),
      org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData.class ).getInputStream() ) {
      return in.readAllBytes();
    } catch ( java.io.IOException e ) {
      throw new IllegalStateException( "Could not read the logo " + path, e );
    }
  }

  /** Everything except the data source: structure, summaries and styling. Separate so tests can run it offline. */
  static void layout( MasterReport report, JsonNode file ) {
    layout( report, file, new ReportBands.Context( java.time.ZonedDateTime.now(), "", ReportBands.filterSummary( file,
      Collections.emptyMap() ), null, null ) );
  }

  static void layout( MasterReport report, JsonNode file, ReportBands.Context ctx ) {
    JsonNode options = file.path( "options" );
    // Images (the logo, charts) are inlined as data: URIs by InlineHtml's data writer; the engine's own
    // Base64Images option fails on chart images (HtmlTextExtractorHelper), so it stays off.
    pageSetup( report, options.path( "page" ) );
    pdfText( report );
    Template t = Template.of( Json.text( options, "template", "clean" ) );
    if ( ReportCrosstab.isCrosstab( file ) ) {
      // CWBA-100: the crosstab is the report's body; title, page header/footer bands as for a table
      ReportBands.apply( report, file, ctx, t );
      report.getStyle().setStyleProperty( TextStyleKeys.FONT, "SansSerif" );
      ReportCrosstab.layout( report, file, t );
      return;
    }
    boolean rowNumbers = options.path( "showRowNumbers" ).asBoolean( false );
    // Calculated columns (CWBA-96): their expressions come before any summary that may use them; invalid ones
    // are left out so the rest of the report still runs.
    CalcColumns.Plan plan = CalcColumns.plan( file );
    List<JsonNode> columns = new ArrayList<>();
    file.path( "columns" ).forEach( c -> {
      if ( plan.keeps( c ) ) {
        columns.add( c );
      }
    } );
    CalcColumns.addExpressions( report, plan );
    // charts (CWBA-98) may use any query field and any valid calculated column
    java.util.Set<String> chartFields = new java.util.HashSet<>( plan.fields );
    plan.ordered.forEach( c -> chartFields.add( c.name ) );
    ReportCharts.check( file, chartFields );
    Sparklines.check( file, chartFields );
    List<JsonNode> groups = new ArrayList<>();
    file.path( "groups" ).forEach( groups::add );
    // Groups shown as a column (CWBA-97) lead the detail rows, header and summaries like ordinary columns.
    columns.addAll( 0, groupColumns( groups ) );
    // CWBA-1273: no column narrower than its heading's longest word or a typical value in its format; a smaller
    // font when that doesn't fit the page, and a mark for the editor when even that doesn't
    com.crosswalkdata.studio.reporting.prd.ColumnFit.Result fit = com.crosswalkdata.studio.reporting.prd.ColumnFit.fit(
      columns, weights( columns, rowNumbers, rowNumberWidth( options.path( "rowLimit" ).asInt( 0 ) ) ), rowNumbers,
      (float) report.getPageDefinition().getWidth(), t.fontSize, t.headFontSize, t.padH, ReportCompiler::printFormat );
    float[] widths = fit.widths();
    t.fontSize = fit.fontSize();
    t.headFontSize = fit.headFontSize();
    if ( fit.tooWide() ) {
      report.setAttribute( STUDIO_NAMESPACE, TOO_WIDE, Boolean.TRUE );
      // the user's paper and orientation, repeated across as often as the columns need
      report.setPageDefinition( new org.pentaho.reporting.engine.classic.core.SimplePageDefinition(
        report.getPageDefinition().getPageFormat( 0 ), fit.pagesAcross(), 1 ) );
    }

    if ( rowNumbers ) {
      ItemCountFunction n = new ItemCountFunction();
      n.setName( ROW_NUMBER );
      report.addExpression( n );
    }

    // Groups first: the wizard reuses existing groups in place instead of creating new ones.
    RelationalGroup outer = null;
    RelationalGroup parent = null;
    for ( int i = 0; i < groups.size(); i++ ) {
      JsonNode g = groups.get( i );
      RelationalGroup rg = new RelationalGroup();
      rg.setName( groupName( i ) );
      rg.setFieldsArray( new String[] { Json.required( g, "column" ) } );
      Element head = groupHeader( g, i, t );
      if ( DrillLinks.has( g ) ) {
        DrillLinks.apply( head, g.path( "link" ), CalcColumns.allFields( file ), t.groupFg );
      }
      rg.getHeader().addElement( head );
      groupOptions( report, rg, g, i );
      ReportCharts.addTo( rg.getHeader(), ReportCharts.at( file, i, "header" ), file, t );
      if ( g.path( "showSummary" ).asBoolean( true ) && hasSummaries( columns ) ) {
        List<String> keyFields = new ArrayList<>();
        for ( int k = 0; k <= i; k++ ) {
          keyFields.add( Json.required( groups.get( k ), "column" ) );
        }
        rg.getFooter().addElement( summaryRow( report, columns, widths, rowNumbers, groupName( i ),
          footerLabel( g ), t, false, keyFields ) );
      }
      ReportCharts.addTo( rg.getFooter(), ReportCharts.at( file, i, "footer" ), file, t );
      if ( parent == null ) {
        outer = rg;
      } else {
        parent.setBody( new SubGroupBody( rg ) );
      }
      parent = rg;
    }
    if ( outer != null ) {
      report.setRootGroup( outer );
    }

    if ( options.path( "showGrandTotal" ).asBoolean( true ) && hasSummaries( columns ) ) {
      report.getReportFooter().addElement( summaryRow( report, columns, widths, rowNumbers, null, "Grand total", t,
        true, java.util.Collections.emptyList() ) );
    }
    // The wizard's details footer repeats the innermost group's summary, and its details header repeats
    // above every innermost group; our own rows replace both. The column header goes in the page header:
    // once at the top of every page, as in the editor.
    report.getDetailsFooter().setVisible( false );
    report.getDetailsHeader().setVisible( false );
    report.getPageHeader().addElement( headerRow( columns, widths, rowNumbers, t ) );
    ReportBands.apply( report, file, ctx, t );
    List<Element> reportCharts = new ArrayList<>();
    ReportCharts.at( file, -1, "header" ).forEach( c -> reportCharts.add( ReportCharts.element( c, file, t ) ) );
    ReportBands.addAboveColumns( report, reportCharts );
    ReportCharts.addTo( report.getReportFooter(), ReportCharts.at( file, -1, "footer" ), file, t );
    report.getStyle().setStyleProperty( TextStyleKeys.FONT, "SansSerif" );

    report.getItemBand().addElement( detailRow( report, file, columns, widths, rowNumbers, t, ctx ) );
    if ( options.path( "hideDetails" ).asBoolean( false ) ) {
      // only the total rows (CWBA-99: one row per product with its sparkline)
      report.getItemBand().setVisible( false );
    }
    t.apply( report );
  }

  /**
   * The detail row: one cell per column (and the row number), typed by the column's data type, with the editor's
   * number/date format and cell style, and the column's conditional-formatting rules (CWBA-95) as style formulas.
   * Built here rather than by wizard-core so each cell can carry its own style expressions; with no wizard
   * specification the .prpt opens in Report Designer as an ordinary banded report.
   */
  static Band detailRow( MasterReport report, JsonNode file, List<JsonNode> columns, float[] widths, boolean rowNumbers,
                         Template t, ReportBands.Context ctx ) {
    Band row = new Band();
    row.setName( "studio-detail" );
    ElementStyleSheet rs = row.getStyle();
    rs.setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_ROW );
    rs.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    rs.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    int i = 0;
    if ( rowNumbers ) {
      Element n = new Element();
      n.setName( "studio-detail-row-number" );
      n.setElementType( new NumberFieldType() );
      n.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD, ROW_NUMBER );
      n.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, "#" );
      row.addElement( cell( n, widths[ i++ ], t, ElementAlignment.RIGHT ) );
    }
    for ( JsonNode c : columns ) {
      String column = Json.required( c, "column" );
      String type = Json.text( c, "dataType", "" );
      Element e = new Element();
      e.setName( "studio-detail-" + column );
      e.setElementType( "NUMERIC".equals( type ) ? new NumberFieldType() : "DATE".equals( type )
        ? new org.pentaho.reporting.engine.classic.core.filter.types.DateFieldType() : new TextFieldType() );
      e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD, column );
      e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.NULL_VALUE, "" );
      String fmt = dataFormat( c.path( "format" ), type );
      if ( fmt == null && CalcColumns.isCalc( c ) ) {
        fmt = calcFormat( c );
      }
      if ( fmt == null ) {
        fmt = Json.text( c, "modelFormat", null ); // CWBA-1040
      }
      if ( fmt != null ) {
        e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, fmt );
      } else {
        // No format chosen: use the metadata model's own format, as the live editor does.
        e.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, Boolean.TRUE );
      }
      cell( e, widths[ i++ ], t, alignment( c ) );
      cellStyle( e.getStyle(), c.path( "style" ) );
      ConditionalFormats.apply( report, e, file, c, ctx );
      if ( DrillLinks.has( c ) ) {
        DrillLinks.apply( e, c.path( "link" ), CalcColumns.allFields( file ), color( t.chartColors[ 0 ] ) );
      }
      if ( c.path( "hideRepeated" ).asBoolean( false ) ) {
        hideRepeated( report, e.getName(), column, c.path( "groupColumn" ).asBoolean( false ) );
      }
      row.addElement( e );
    }
    return row;
  }

  /**
   * Default format of a calculated column without one: percentages for shares, whole numbers for ranks, else two
   * decimals (the same as {@link CalcColumns#displayFormat}, so every renderer shows the same text).
   */
  static String calcFormat( JsonNode c ) {
    if ( !"NUMERIC".equals( Json.text( c, "dataType", "NUMERIC" ) ) ) {
      return null;
    }
    switch ( Json.text( c.path( "calc" ), "kind", "formula" ) ) {
      case "pctTotal":
      case "pctGroup":
        return "0.0%";
      case "rank":
        return "#,##0";
      default:
        return "#,##0.00";
    }
  }

  // ---------------------------------------------------------------- page setup (CWBA-93)

  /** Largest margin accepted, in points (100 mm): anything bigger leaves no room for the report. */
  static final double MAX_MARGIN_PT = 283.5;

  /**
   * Paper size, orientation and margins from {@code options.page}
   * ({"size": "A4|LETTER|LEGAL", "orientation": "portrait|landscape", "unit": "mm|in",
   * "margins": {"top", "right", "bottom", "left"}}). Absent: the engine's default page.
   */
  static void pageSetup( MasterReport report, JsonNode page ) {
    if ( page.isMissingNode() || page.isNull() || !page.isObject() ) {
      return;
    }
    report.setPageDefinition( new org.pentaho.reporting.engine.classic.core.SimplePageDefinition( pageFormat( page ) ) );
  }

  static java.awt.print.PageFormat pageFormat( JsonNode page ) {
    org.pentaho.reporting.engine.classic.core.util.PageFormatFactory f =
      org.pentaho.reporting.engine.classic.core.util.PageFormatFactory.getInstance();
    org.pentaho.reporting.engine.classic.core.util.PageSize size;
    switch ( Json.text( page, "size", "A4" ) ) {
      case "LETTER":
        size = org.pentaho.reporting.engine.classic.core.util.PageSize.LETTER;
        break;
      case "LEGAL":
        size = org.pentaho.reporting.engine.classic.core.util.PageSize.LEGAL;
        break;
      case "A4":
        size = org.pentaho.reporting.engine.classic.core.util.PageSize.A4;
        break;
      default:
        throw new Json.BadRequest( "Paper size must be A4, LETTER or LEGAL" );
    }
    boolean landscape = "landscape".equals( Json.text( page, "orientation", "portrait" ) );
    String unit = Json.text( page, "unit", "mm" );
    if ( !"mm".equals( unit ) && !"in".equals( unit ) ) {
      throw new Json.BadRequest( "Margin unit must be mm or in" );
    }
    JsonNode m = page.path( "margins" );
    double top = points( m, "top", unit ), right = points( m, "right", unit );
    double bottom = points( m, "bottom", unit ), left = points( m, "left", unit );
    java.awt.print.Paper paper = f.createPaper( size );
    // Margins are stored against the portrait paper. In landscape the page is rotated: the viewed left edge is
    // the paper's bottom, the viewed top is the paper's left, the right is the paper's top, the bottom its right.
    if ( landscape ) {
      f.setBorders( paper, right, top, left, bottom );
    } else {
      f.setBorders( paper, top, left, bottom, right );
    }
    return f.createPageFormat( paper, landscape ? java.awt.print.PageFormat.LANDSCAPE : java.awt.print.PageFormat.PORTRAIT );
  }

  static double points( JsonNode margins, String side, String unit ) {
    double v = margins.path( side ).asDouble( "in".equals( unit ) ? 0.5 : 15 );
    double pt = "in".equals( unit ) ? v * 72.0 : v * 72.0 / 25.4;
    if ( !( pt >= 0 ) || pt > MAX_MARGIN_PT ) {
      throw new Json.BadRequest( "Margins must be between 0 and 100 mm (4 in)" );
    }
    // The .prpt format stores page margins as whole points; rounding here keeps the server's output and the
    // Report Designer copy identical (15 mm = 42.52 pt -> 43 pt).
    return Math.round( pt );
  }

  static JsonNode checkCompilable( JsonNode file ) {
    if ( !"report".equals( Json.text( file, "kind", "" ) ) ) {
      throw new Json.BadRequest( "Only Studio reports can be compiled to a PRD report" );
    }
    JsonNode query = file.path( "exec" ).path( "query" );
    if ( query.isMissingNode() || query.isNull() ) {
      throw new Json.BadRequest( "This report has no saved query yet. Open it in Analytics Studio and save it once." );
    }
    if ( !file.path( "columns" ).elements().hasNext() ) {
      throw new Json.BadRequest( "This report has no columns" );
    }
    return query;
  }

  /** The Metadata query as MQL XML: the same Query object the live editor runs, with prompts as parameters. */
  String mql( JsonNode query, Map<String, MetadataResource.Prompt> prompts ) {
    Query q = metadata.buildQuery( query, prompts );
    return new QueryXmlHelper().toXML( q );
  }

  static PmdDataFactory dataFactory( String domainId, String mql ) {
    PmdDataFactory df = new StudioPmdDataFactory();
    df.setConnectionProvider( new PentahoPmdConnectionProvider() );
    df.setDomainId( domainId );
    df.setXmiFile( domainId );
    df.setQuery( QUERY_NAME, mql, null, null );
    return df;
  }

  // ---------------------------------------------------------------- prompts

  /** Prompt labels from {@code exec.params}. */
  static Map<String, String> labels( JsonNode file ) {
    Map<String, String> out = new LinkedHashMap<>();
    file.path( "exec" ).path( "params" ).forEach( p -> out.put( Json.text( p, "name", "" ), Json.text( p, "label", null ) ) );
    return out;
  }

  /** One report parameter per MQL parameter; same name, so the PMD data factory picks the value up. */
  static void applyPrompts( MasterReport report, Map<String, MetadataResource.Prompt> prompts,
                            Map<String, String> labels, Map<String, List<String>> values ) {
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    for ( MetadataResource.Prompt p : prompts.values() ) {
      boolean num = p.kind == MqlFormula.Kind.NUMERIC;
      Class<?> type = p.multi ? ( num ? Double[].class : String[].class ) : ( num ? Double.class : String.class );
      PlainParameter pp = new PlainParameter( p.name, type );
      pp.setDefaultValue( typed( p.defaults, num, p.multi ) );
      pp.setMandatory( false );
      String label = labels.get( p.name );
      pp.setParameterAttribute( ParameterAttributeNames.Core.NAMESPACE, ParameterAttributeNames.Core.LABEL,
        label == null ? p.name : label );
      def.addParameterDefinition( pp );
      List<String> v = values.get( p.name );
      if ( v != null && !v.isEmpty() ) {
        report.getParameterValues().put( p.name, typed( v, num, p.multi ) );
      }
    }
    report.setParameterDefinition( def );
  }

  public static Object typed( List<String> vals, boolean num, boolean multi ) {
    if ( !multi ) {
      String v = vals.isEmpty() ? null : vals.get( 0 );
      return v == null ? null : num ? (Object) Double.valueOf( v.trim() ) : v;
    }
    if ( num ) {
      Double[] out = new Double[ vals.size() ];
      for ( int i = 0; i < out.length; i++ ) {
        out[ i ] = Double.valueOf( vals.get( i ).trim() );
      }
      return out;
    }
    return vals.toArray( new String[ 0 ] );
  }

  // ---------------------------------------------------------------- structure

  static String groupName( int i ) {
    return "studio_group_" + i;
  }

  static boolean hasSummaries( List<JsonNode> columns ) {
    return columns.stream().anyMatch( c -> summaryFunction( shownSummary( c ) ) != null || Sparklines.has( c ) || exactTotal( c ) );
  }

  /**
   * Column widths as negative numbers (= percent of page width, the engine's convention): the editor's
   * pixel widths become proportions, unset columns weigh 120 px, the row-number column 40 px.
   */
  static float[] widths( List<JsonNode> columns, boolean rowNumbers ) {
    return widths( columns, rowNumbers, 40 );
  }

  static float[] widths( List<JsonNode> columns, boolean rowNumbers, float rowNumberPx ) {
    float[] w = weights( columns, rowNumbers, rowNumberPx );
    int n = w.length;
    float sum = 0;
    for ( float x : w ) {
      sum += x;
    }
    for ( int k = 0; k < n; k++ ) {
      // three decimals, as a .prpt keeps them: Excel and CSV make a column of every different edge (CWBA-384)
      w[ k ] = -Math.round( w[ k ] * 100_000d / sum ) / 1000f;
    }
    return w;
  }

  /** The editor's pixel widths: unset columns weigh 120 px, the row-number column {@code rowNumberPx}. */
  static float[] weights( List<JsonNode> columns, boolean rowNumbers, float rowNumberPx ) {
    int n = columns.size() + ( rowNumbers ? 1 : 0 );
    float[] w = new float[ n ];
    int i = 0;
    if ( rowNumbers ) {
      w[ i++ ] = rowNumberPx;
    }
    for ( JsonNode c : columns ) {
      int px = c.path( "width" ).asInt( 0 );
      w[ i++ ] = px > 0 ? px : 120;
    }
    return w;
  }

  /** The report's mark that its columns don't fit the page even at the smallest font (CWBA-1273). */
  public static final String STUDIO_NAMESPACE = "http://crosswalkdata.com/namespaces/studio-reporting";
  public static final String TOO_WIDE = "columns-too-wide";

  /** Whether the compiled report's columns are wider than its page. */
  public static boolean tooWide( MasterReport report ) {
    return Boolean.TRUE.equals( report.getAttribute( STUDIO_NAMESPACE, TOO_WIDE ) );
  }

  /** A column's number or date pattern as its cells print it; null = the engine's default. */
  static String printFormat( JsonNode c ) {
    String fmt = dataFormat( c.path( "format" ), Json.text( c, "dataType", "" ) );
    if ( fmt == null && CalcColumns.isCalc( c ) ) {
      fmt = calcFormat( c );
    }
    return fmt != null ? fmt : Json.text( c, "modelFormat", null );
  }

  /**
   * Weight of the row-number column: wide enough for the largest row number the report can print
   * (its row limit; 5 digits when unlimited), so "1000" doesn't wrap.
   */
  static float rowNumberWidth( int rowLimit ) {
    int digits = String.valueOf( rowLimit > 0 ? rowLimit : 99999 ).length();
    return Math.max( 40, 16 + 9 * digits );
  }



  /** The editor's per-column cell style, on the detail cells only. */
  static void cellStyle( ElementStyleSheet st, JsonNode s ) {
    if ( s.isMissingNode() || s.isNull() ) {
      return;
    }
    if ( s.path( "bold" ).asBoolean( false ) ) {
      st.setStyleProperty( TextStyleKeys.BOLD, Boolean.TRUE );
    }
    if ( s.path( "italic" ).asBoolean( false ) ) {
      st.setStyleProperty( TextStyleKeys.ITALIC, Boolean.TRUE );
    }
    Color fg = color( Json.text( s, "color", null ) );
    if ( fg != null ) {
      st.setStyleProperty( ElementStyleKeys.PAINT, fg );
    }
    Color bg = color( Json.text( s, "background", null ) );
    if ( bg != null ) {
      st.setStyleProperty( ElementStyleKeys.BACKGROUND_COLOR, bg );
    }
    int size = s.path( "fontSize" ).asInt( 0 );
    if ( size > 0 ) {
      st.setStyleProperty( TextStyleKeys.FONTSIZE, Math.max( 5, Math.round( size * 0.75f ) ) ); // CSS px -> pt
    }
  }

  static ElementAlignment alignment( JsonNode c ) {
    switch ( Json.text( c.path( "style" ), "align", "" ) ) {
      case "left":
        return ElementAlignment.LEFT;
      case "center":
        return ElementAlignment.CENTER;
      case "right":
        return ElementAlignment.RIGHT;
      default:
        return "NUMERIC".equals( Json.text( c, "dataType", "" ) ) ? ElementAlignment.RIGHT : ElementAlignment.LEFT;
    }
  }

  static Color color( String css ) {
    if ( css == null || !css.matches( "#[0-9a-fA-F]{6}" ) ) {
      return null;
    }
    return new Color( Integer.parseInt( css.substring( 1 ), 16 ) );
  }

  /** The column header row: captions at the detail columns' widths and alignment, styled by the template. */
  static Band headerRow( List<JsonNode> columns, float[] widths, boolean rowNumbers, Template t ) {
    Band row = new Band();
    row.setName( "studio-column-header" );
    ElementStyleSheet hs = row.getStyle();
    hs.setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_ROW );
    hs.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    hs.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    hs.setStyleProperty( TextStyleKeys.BOLD, Boolean.TRUE );
    hs.setStyleProperty( TextStyleKeys.FONTSIZE, t.headFontSize );
    hs.setStyleProperty( ElementStyleKeys.PAINT, t.headFg );
    if ( t.headBg != null ) {
      hs.setStyleProperty( ElementStyleKeys.BACKGROUND_COLOR, t.headBg );
    }
    if ( t.headBorder > 0 ) {
      border( hs, "bottom", t.headBorder, t.headBorderColor, BorderStyle.SOLID );
    }
    int i = 0;
    if ( rowNumbers ) {
      row.addElement( cell( label( "#" ), widths[ i++ ], t, ElementAlignment.RIGHT ) );
    }
    for ( JsonNode c : columns ) {
      String caption = Json.text( c, "caption", Json.required( c, "column" ) );
      Element head = label( t.upperCaseHeaders ? caption.toUpperCase( Locale.ROOT ) : caption );
      if ( ModelHeadings.follows( c ) ) {
        modelLabel( head, Json.required( c, "column" ) );
      }
      row.addElement( cell( head, widths[ i++ ], t, alignment( c ) ) );
    }
    return row;
  }

  /** "Territory: APAC", indented by depth, as in the editor. */
  // ---------------------------------------------------------------- group layout (CWBA-97)

  /**
   * Group options: {@code pageBreakBefore} (each group after the first starts a page; the Excel export starts a
   * sheet), {@code keepTogether} (avoid splitting a group across pages), {@code repeatHeader} (repeat the group
   * header at the top of continued pages), {@code layout: "column"} (the value is a leading detail column instead of
   * a header band).
   */
  static void groupOptions( MasterReport report, RelationalGroup rg, JsonNode g, int i ) {
    if ( g.path( "pageBreakBefore" ).asBoolean( false ) ) {
      // not before the first group, or the title would sit alone on page 1
      String count = "studio_" + groupName( i ) + "_count";
      GroupCountFunction n = new GroupCountFunction();
      n.setName( count );
      n.setGroup( groupName( i ) );
      report.addExpression( n );
      FormulaExpression f = new FormulaExpression();
      f.setFormula( "=[" + count + "]>1" );
      rg.getHeader().setStyleExpression( BandStyleKeys.PAGEBREAK_BEFORE, f );
    }
    if ( g.path( "keepTogether" ).asBoolean( false ) ) {
      rg.getStyle().setStyleProperty( ElementStyleKeys.AVOID_PAGEBREAK_INSIDE, Boolean.TRUE );
    }
    if ( g.path( "repeatHeader" ).asBoolean( false ) ) {
      rg.getHeader().setRepeat( true );
    }
    if ( "column".equals( Json.text( g, "layout", "header" ) ) ) {
      // the band stays (it carries the page break) but shows nothing; it may have no elements at all
      for ( int e = 0; e < rg.getHeader().getElementCount(); e++ ) {
        rg.getHeader().getElement( e ).setVisible( false );
      }
      rg.getHeader().getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 0f );
    }
  }

  /** Groups laid out as columns, as column definitions (the group value repeats only when it changes by default). */
  static List<JsonNode> groupColumns( List<JsonNode> groups ) {
    List<JsonNode> out = new ArrayList<>();
    for ( JsonNode g : groups ) {
      if ( "column".equals( Json.text( g, "layout", "header" ) ) ) {
        com.fasterxml.jackson.databind.node.ObjectNode c = Json.MAPPER.createObjectNode();
        c.put( "id", "group-" + Json.text( g, "id", "" ) );
        c.put( "column", Json.required( g, "column" ) );
        c.put( "caption", Json.text( g, "caption", Json.required( g, "column" ) ) );
        c.put( "dataType", Json.text( g, "dataType", "STRING" ) );
        c.put( "summary", "NONE" );
        c.put( "hideRepeated", g.path( "hideRepeated" ).asBoolean( true ) );
        c.put( "groupColumn", true );
        if ( g.path( "link" ).isObject() ) {
          c.set( "link", g.path( "link" ) );
        }
        out.add( c );
      }
    }
    return out;
  }

  /** The group footer's label: {@code footerLabel} with {value} for the group value; default "{value} total". */
  static String footerLabel( JsonNode g ) {
    String text = Json.text( g, "footerLabel", "" ).trim();
    if ( text.isEmpty() ) {
      text = "{value} total";
    }
    String field = groupValue( g );
    String[] parts = text.split( "\\{value\\}", -1 );
    StringBuilder m = new StringBuilder();
    for ( int i = 0; i < parts.length; i++ ) {
      m.append( i > 0 ? field : "" ).append( escapeMessage( parts[ i ] ) );
    }
    return m.toString();
  }

  /**
   * Shows a detail cell only when its value differs from the row above (and at the top of each page). Detail
   * columns show again at each new group; a group's own column only when the value changes.
   */
  static void hideRepeated( MasterReport report, String element, String field, boolean groupColumn ) {
    ItemHideFunction f = new ItemHideFunction();
    f.setName( "studio_hide_" + element );
    f.setElement( element );
    f.setField( field );
    f.setIgnoreGroupBreaks( groupColumn );
    f.setIgnorePageBreaks( false );
    report.addExpression( f );
  }

  /** A group's value in a message: numbers without a trailing ".0" or grouping (order 10100, not 10100.0). */
  static String groupValue( JsonNode g ) {
    String col = Json.required( g, "column" );
    return "NUMERIC".equals( Json.text( g, "dataType", "" ) ) ? "$(" + col + ", number, #.##)" : "$(" + col + ")";
  }

  static Element groupHeader( JsonNode g, int depth, Template t ) {
    String caption = Json.text( g, "caption", Json.required( g, "column" ) );
    Element e;
    if ( ModelHeadings.follows( g ) ) {
      // CWBA-518: the model's name in the reader's language, then ": value", as one line of text
      Band line = new Band();
      line.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_INLINE );
      Element name = label( caption );
      modelLabel( name, Json.required( g, "column" ) );
      line.addElement( name );
      line.addElement( message( ": " + groupValue( g ) ) );
      e = line;
    } else {
      e = message( escapeMessage( caption ) + ": " + groupValue( g ) );
    }
    e.setName( "studio-group-header-" + depth );
    ElementStyleSheet s = e.getStyle();
    s.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    s.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    s.setStyleProperty( ElementStyleKeys.BACKGROUND_COLOR, t.groupBg );
    s.setStyleProperty( ElementStyleKeys.PAINT, t.groupFg );
    s.setStyleProperty( TextStyleKeys.BOLD, Boolean.TRUE );
    s.setStyleProperty( TextStyleKeys.FONTSIZE, t.fontSize );
    padding( s, t.padV + 1, t.padH + depth * 12f );
    return e;
  }

  private static Element message( String pattern ) {
    Element e = new Element();
    e.setElementType( new MessageType() );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, pattern );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.MESSAGE_NULL_VALUE, "(empty)" );
    return e;
  }

  /**
   * CWBA-518: a label the engine fills, on each run, with the field's name from the model in the reader's language
   * (MetaDataStyleEvaluator); its own text is what shows where the data has no such name.
   */
  static void modelLabel( Element label, String field ) {
    label.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.LABEL_FOR, field );
    label.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES, Boolean.TRUE );
  }

  /** A message pattern treats "$(" as a field reference; captions are plain text. */
  static String escapeMessage( String s ) {
    return s.replace( "$(", "$ (" );
  }

  /**
   * One summary row (group footer or grand total): a cell per column at the detail row's width, holding
   * its summary function's value, or the row label in the first column when that column has no summary.
   */
  static Band summaryRow( MasterReport report, List<JsonNode> columns, float[] widths, boolean rowNumbers,
                          String group, String label, Template t, boolean grand ) {
    return summaryRow( report, columns, widths, rowNumbers, group, label, t, grand, java.util.Collections.emptyList() );
  }

  /** @param keyFields the group fields down to this row's group, for sparkline columns (CWBA-99) */
  static Band summaryRow( MasterReport report, List<JsonNode> columns, float[] widths, boolean rowNumbers,
                          String group, String label, Template t, boolean grand, List<String> keyFields ) {
    Band row = new Band();
    row.setName( grand ? "studio-grand-total" : "studio-summary-" + group );
    ElementStyleSheet rs = row.getStyle();
    rs.setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_ROW );
    rs.setStyleProperty( ElementStyleKeys.MIN_WIDTH, -100f );
    rs.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    rs.setStyleProperty( TextStyleKeys.BOLD, Boolean.TRUE );
    rs.setStyleProperty( TextStyleKeys.FONTSIZE, t.fontSize );
    rs.setStyleProperty( ElementStyleKeys.PAINT, t.ink );
    if ( grand && t.totalBg != null ) {
      rs.setStyleProperty( ElementStyleKeys.BACKGROUND_COLOR, t.totalBg );
    }
    border( rs, "top", grand ? 1.5f : 0.75f, grand ? t.ink : t.soft, BorderStyle.SOLID );

    int i = 0;
    boolean labelled = false;
    if ( rowNumbers ) {
      row.addElement( cell( label( "" ), widths[ i++ ], t, ElementAlignment.LEFT ) );
    }
    String prefix = grand ? "studio_total_" : "studio_" + group + "_";
    int colIdx = 0;
    for ( JsonNode c : columns ) {
      String column = Json.required( c, "column" );
      Class<?> fnClass = summaryFunction( shownSummary( c ) );
      Element cell;
      if ( Sparklines.has( c ) ) {
        cell = cell( Sparklines.cell( report, c, colIdx, grand ? "total" : group, keyFields, color( t.chartColors[ 0 ] ) ),
          widths[ i ], t, ElementAlignment.LEFT );
      } else if ( exactTotal( c ) ) {
        // the database's figure (CWBA-522), or empty where it can't be had
        Element e = EngineTotals.has( report, group, c ) ? EngineTotals.cell( report, group, c, prefix + colIdx + "_" + column )
          : label( "" );
        String fmt = summaryFormat( c, "COUNT_DISTINCT".equals( Json.text( c, "aggregation", "" ) ) ? CountDistinctFunction.class : null );
        e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, fmt );
        cell = cell( e, widths[ i ], t, ElementAlignment.RIGHT );
      } else if ( fnClass != null ) {
        String name = prefix + colIdx + "_" + column;
        report.addExpression( summary( fnClass, name, column, group ) );
        cell = new Element();
        cell.setElementType( new NumberFieldType() );
        cell.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD, name );
        String fmt = summaryFormat( c, fnClass );
        if ( fmt != null ) {
          cell.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, fmt );
        }
        cell.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.NULL_VALUE, "" );
        cell = cell( cell, widths[ i ], t, ElementAlignment.RIGHT );
      } else if ( !labelled && colIdx == 0 ) {
        Element m = new Element();
        m.setElementType( new MessageType() );
        m.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, label );
        m.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.MESSAGE_NULL_VALUE, "(empty)" );
        cell = cell( m, widths[ i ], t, ElementAlignment.LEFT );
        labelled = true;
      } else {
        cell = cell( label( "" ), widths[ i ], t, ElementAlignment.LEFT );
      }
      row.addElement( cell );
      i++;
      colIdx++;
    }
    return row;
  }

  static Element label( String text ) {
    Element e = new Element();
    e.setElementType( new LabelType() );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE, text );
    return e;
  }

  static Element cell( Element e, float width, Template t, ElementAlignment align ) {
    ElementStyleSheet s = e.getStyle();
    s.setStyleProperty( ElementStyleKeys.MIN_WIDTH, width );
    s.setStyleProperty( ElementStyleKeys.MIN_HEIGHT, -100f );
    s.setStyleProperty( ElementStyleKeys.DYNAMIC_HEIGHT, Boolean.TRUE );
    s.setStyleProperty( ElementStyleKeys.ALIGNMENT, align );
    padding( s, t.padV, t.padH );
    return e;
  }

  static AbstractFunction summary( Class<?> fnClass, String name, String field, String group ) {
    AbstractFunction fn;
    if ( fnClass == ItemSumFunction.class ) {
      ItemSumFunction f = new ItemSumFunction();
      f.setField( field );
      f.setGroup( group );
      fn = f;
    } else if ( fnClass == ItemAvgFunction.class ) {
      ItemAvgFunction f = new ItemAvgFunction();
      f.setField( field );
      f.setGroup( group );
      fn = f;
    } else if ( fnClass == ItemCountFunction.class ) {
      ItemCountFunction f = new ItemCountFunction();
      f.setGroup( group );
      fn = f;
    } else if ( fnClass == CountDistinctFunction.class ) {
      CountDistinctFunction f = new CountDistinctFunction();
      f.setField( field );
      f.setGroup( group );
      fn = f;
    } else if ( fnClass == ItemMinFunction.class ) {
      ItemMinFunction f = new ItemMinFunction();
      f.setField( field );
      f.setGroup( group );
      fn = f;
    } else {
      ItemMaxFunction f = new ItemMaxFunction();
      f.setField( field );
      f.setGroup( group );
      fn = f;
    }
    fn.setName( name );
    return fn;
  }

  /** A number summary's format when neither the column nor its model field has one. */
  static final String NUMBER_DEFAULT = "#,##0.##";

  /** The model's masks by field id; empty when the model can't be read (the run goes on with the default). */
  Map<String, String> modelMasks( JsonNode file ) {
    Map<String, String> out = new java.util.HashMap<>();
    String domain = Json.text( file, "domain", "" );
    String model = Json.text( file, "model", "" );
    if ( domain.isEmpty() || model.isEmpty() || metadata == null ) {
      return out;
    }
    try {
      Map<String, Object> m = metadata.describeModel( domain, model );
      Object cats = m == null ? null : m.get( "categories" );
      if ( cats instanceof List ) {
        for ( Object c : (List<?>) cats ) {
          Object cols = c instanceof Map ? ( (Map<?, ?>) c ).get( "columns" ) : null;
          if ( cols instanceof List ) {
            for ( Object col : (List<?>) cols ) {
              if ( col instanceof Map && ( (Map<?, ?>) col ).get( "mask" ) != null ) {
                out.put( String.valueOf( ( (Map<?, ?>) col ).get( "id" ) ), String.valueOf( ( (Map<?, ?>) col ).get( "mask" ) ) );
              }
            }
          }
        }
      }
    } catch ( Exception | LinkageError e ) {
      // no model here (tests, or a model that went away): the default applies
    }
    return out;
  }

  /** A mask that is a number pattern (not a date's), else null. */
  static String numberMask( String mask ) {
    if ( mask == null || mask.isBlank() || !mask.matches( ".*[#0].*" ) || mask.replaceAll( "'[^']*'", "" ).matches( ".*[yMdHhmsa].*" ) ) {
      return null;
    }
    return mask.trim();
  }

  /**
   * CWBA-1040: the report as laid out: each number column without a format of its own (and not calculated) whose model
   * field has a number mask gets it as {@code modelFormat}, for its cells and its totals alike (totals used to fall back
   * to {@link #NUMBER_DEFAULT} while the cells showed the mask). Without a mask the engine's own default stays: it keeps
   * whole numbers such as ids and years ungrouped (25722, 2024). The report itself is not changed.
   */
  static JsonNode withModelFormats( JsonNode file, Map<String, String> masks ) {
    JsonNode cols = file.path( "columns" );
    if ( !cols.isArray() ) {
      return file;
    }
    com.fasterxml.jackson.databind.node.ObjectNode copy = file.deepCopy();
    for ( JsonNode c : copy.path( "columns" ) ) {
      if ( "NUMERIC".equals( Json.text( c, "dataType", "" ) ) && dataFormat( c.path( "format" ), "NUMERIC" ) == null && !CalcColumns.isCalc( c ) ) {
        String mask = numberMask( masks.get( Json.text( c, "column", "" ) ) );
        if ( mask != null ) {
          ( (com.fasterxml.jackson.databind.node.ObjectNode) c ).put( "modelFormat", mask );
        }
      }
    }
    return copy;
  }

  /** Counts are whole numbers; other summaries reuse the column's number format. */
  static String summaryFormat( JsonNode c, Class<?> fnClass ) {
    if ( fnClass == ItemCountFunction.class || fnClass == CountDistinctFunction.class ) {
      return "#,##0";
    }
    String fmt = dataFormat( c.path( "format" ), Json.text( c, "dataType", "" ) );
    if ( fmt == null && CalcColumns.isCalc( c ) ) {
      fmt = calcFormat( c );
    }
    if ( fmt == null ) {
      fmt = Json.text( c, "modelFormat", null );
    }
    return fmt != null ? fmt : NUMBER_DEFAULT;
  }

  static void padding( ElementStyleSheet s, float v, float h ) {
    s.setStyleProperty( ElementStyleKeys.PADDING_TOP, v );
    s.setStyleProperty( ElementStyleKeys.PADDING_BOTTOM, v );
    s.setStyleProperty( ElementStyleKeys.PADDING_LEFT, h );
    s.setStyleProperty( ElementStyleKeys.PADDING_RIGHT, h );
  }

  static void border( ElementStyleSheet s, String side, float width, Color color, BorderStyle style ) {
    switch ( side ) {
      case "top":
        s.setStyleProperty( ElementStyleKeys.BORDER_TOP_WIDTH, width );
        s.setStyleProperty( ElementStyleKeys.BORDER_TOP_COLOR, color );
        s.setStyleProperty( ElementStyleKeys.BORDER_TOP_STYLE, style );
        break;
      default:
        s.setStyleProperty( ElementStyleKeys.BORDER_BOTTOM_WIDTH, width );
        s.setStyleProperty( ElementStyleKeys.BORDER_BOTTOM_COLOR, color );
        s.setStyleProperty( ElementStyleKeys.BORDER_BOTTOM_STYLE, style );
    }
  }

  /**
   * The total a column shows (CWBA-511): its summary, or none when adding up or averaging its values gives a wrong
   * figure. That is so for averages, distinct counts, minimums and maximums: the health score's average over three
   * segments isn't the sum of their averages, nor their average. Reports saved before this kept such a summary.
   * Same rule as {@code shownSummary} in pentaho-studio-common's reportModel.ts.
   */
  /** CWBA-1011: puts a scheduled run's summary paragraph at the top of page 1; false when the header can't take it. */
  public static boolean addSummary( MasterReport report, String label, String text ) {
    return ReportBands.addSummary( report, label, text );
  }

  public static String shownSummary( JsonNode c ) {
    if ( exactTotal( c ) ) {
      // the database's figure (CWBA-522): the engine's own functions would count or average the rows' values
      return "NONE";
    }
    String summary = Json.text( c, "summary", "NONE" );
    String aggregation = Json.text( c, "aggregation", "NONE" );
    boolean adds = "SUM".equals( summary ) || "AVERAGE".equals( summary );
    return !adds || List.of( "NONE", "SUM", "COUNT", "" ).contains( aggregation ) ? summary : "NONE";
  }

  /**
   * Whether a column's totals are the database's own figure over each group's rows (CWBA-522): an average or a
   * distinct count whose summary is the same aggregation. Same rule as {@code exactTotal} in reportModel.ts. The
   * engine's own summary functions show none ({@link #shownSummary}); {@link EngineTotals} asks the database.
   */
  public static boolean exactTotal( JsonNode c ) {
    String aggregation = Json.text( c, "aggregation", "NONE" );
    return !c.hasNonNull( "calc" ) && ( "AVERAGE".equals( aggregation ) || "COUNT_DISTINCT".equals( aggregation ) )
      && aggregation.equals( Json.text( c, "summary", "NONE" ) );
  }

  static Class<?> summaryFunction( String summary ) {
    switch ( summary ) {
      case "SUM":
        return ItemSumFunction.class;
      case "AVERAGE":
        return ItemAvgFunction.class;
      case "COUNT":
        return ItemCountFunction.class;
      case "COUNT_DISTINCT":
        return CountDistinctFunction.class;
      case "MINIMUM":
        return ItemMinFunction.class;
      case "MAXIMUM":
        return ItemMaxFunction.class;
      default:
        return null;
    }
  }

  /**
   * java.text pattern for the editor's format: NumberFormat (category, decimals, currency) on numbers,
   * {@code date} (iso, short, long) on dates; null = engine default.
   */
  static String dataFormat( JsonNode fmt, String dataType ) {
    if ( fmt.isMissingNode() || fmt.isNull() ) {
      return null;
    }
    if ( "DATE".equals( dataType ) ) {
      switch ( Json.text( fmt, "date", "" ) ) {
        case "iso":
          return "yyyy-MM-dd";
        case "long":
          return "MMMM d, yyyy";
        case "short":
          return "M/d/yyyy";
        default:
          return null;
      }
    }
    if ( !"NUMERIC".equals( dataType ) ) {
      return null;
    }
    String cat = Json.text( fmt, "category", "default" );
    if ( "default".equals( cat ) ) {
      return null;
    }
    int dec = Math.max( 0, Math.min( 10, fmt.path( "decimals" ).asInt( 0 ) ) );
    // CWBA-1051: grouping false (a whole-number mask without a separator: an id, code or year) prints without one
    boolean grouped = !( fmt.path( "grouping" ).isBoolean() && !fmt.path( "grouping" ).asBoolean() );
    String num = ( grouped ? "#,##0" : "0" ) + ( dec > 0 ? "." + "0".repeat( dec ) : "" );
    switch ( cat ) {
      case "percent":
        return num + "%";
      case "currency":
        return "'" + Json.text( fmt, "currencySymbol", "$" ).replace( "'", "''" ) + "'" + num;
      default:
        return num;
    }
  }

  // ---------------------------------------------------------------- templates

  /**
   * The editor's four report templates (index.css .rpt-*) as engine band styles. Colours follow the
   * Helix light palette; font sizes are whole points (the engine stores them as Integer).
   */
  static final class Template {
    final String id;
    Color headBg;
    Color headFg;
    float headBorder;
    Color headBorderColor;
    int fontSize;
    int headFontSize;
    float padV;
    float padH;
    float rowBorder;
    BorderStyle rowBorderStyle = BorderStyle.SOLID;
    Color bandBg;
    boolean upperCaseHeaders;
    Color groupBg = new Color( 0xE8, 0xEC, 0xFF );
    Color groupFg = new Color( 0x2F, 0x3A, 0xB2 );
    Color totalBg;
    final Color ink = new Color( 0x1A, 0x1D, 0x3A );
    final Color soft = new Color( 0x5B, 0x60, 0x79 );
    final Color line = new Color( 0xDD, 0xE2, 0xEA );
    /** Chart series colours (CWBA-98), matching the editor's preview. */
    String[] chartColors = { "#3d4ed8", "#e8833a", "#2a9d8f", "#c62828", "#8e44ad", "#f4b400" };

    private Template( String id ) {
      this.id = id;
    }

    static Template of( String id ) {
      Template t = new Template( id == null ? "clean" : id );
      t.fontSize = 9;
      t.headFontSize = 9;
      t.padV = 3f;
      t.padH = 6f;
      switch ( t.id ) {
        case "banded":
          t.headBg = new Color( 0x3D, 0x4E, 0xD8 );
          t.headFg = Color.WHITE;
          t.bandBg = new Color( 0xF1, 0xF3, 0xFB );
          break;
        case "compact":
          t.fontSize = 7;
          t.headFontSize = 7;
          t.padV = 1f;
          t.padH = 4f;
          t.headFg = t.ink;
          t.headBorder = 1f;
          t.headBorderColor = t.ink;
          t.rowBorder = 0.5f;
          t.rowBorderStyle = BorderStyle.DOTTED;
          break;
        case "corporate":
          t.headBg = new Color( 0x1F, 0x2A, 0x44 );
          t.headFg = Color.WHITE;
          t.headFontSize = 8;
          t.upperCaseHeaders = true;
          t.rowBorder = 0.5f;
          t.groupBg = new Color( 0xE6, 0xE9, 0xF0 );
          t.groupFg = new Color( 0x1F, 0x2A, 0x44 );
          t.totalBg = new Color( 0xE1, 0xE4, 0xEF );
          t.chartColors = new String[] { "#1f2a44", "#5b7db1", "#9aa9c4", "#c9a227", "#6b8f71", "#b04a4a" };
          break;
        default: // clean
          t.headFg = t.ink;
          t.headBorder = 1.5f;
          t.headBorderColor = t.ink;
          t.rowBorder = 0.5f;
      }
      return t;
    }

    /** Styles the band the wizard fills: the detail rows. */
    void apply( MasterReport report ) {
      Band items = report.getItemBand();
      ElementStyleSheet is = items.getStyle();
      is.setStyleProperty( TextStyleKeys.FONTSIZE, fontSize );
      is.setStyleProperty( ElementStyleKeys.PAINT, ink );
      if ( rowBorder > 0 ) {
        border( is, "bottom", rowBorder, line, rowBorderStyle );
      }
      gridPadding( items );

      if ( bandBg != null ) {
        RowBandingFunction banding = new RowBandingFunction();
        banding.setName( "studio_row_banding" );
        banding.setVisibleBackground( bandBg );
        banding.setInvisibleBackground( Color.WHITE );
        banding.setNumberOfElements( 1 );
        banding.setInitialState( false );
        report.addExpression( banding );
      }
    }

    /** Cell padding the wizard copies onto each generated element (setupDefaultPadding). */
    private void gridPadding( Band band ) {
      band.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.PADDING_TOP, padV );
      band.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.PADDING_BOTTOM, padV );
      band.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.PADDING_LEFT, padH );
      band.setAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.PADDING_RIGHT, padH );
    }
  }
}
