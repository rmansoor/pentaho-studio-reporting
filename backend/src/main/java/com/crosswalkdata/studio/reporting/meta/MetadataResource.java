/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.commons.connection.IPentahoResultSet;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.model.concept.types.DataType;
import org.pentaho.metadata.query.model.CombinationType;
import org.pentaho.metadata.query.model.Constraint;
import org.pentaho.metadata.query.model.Order;
import org.pentaho.metadata.query.model.Parameter;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.Selection;
import org.pentaho.metadata.repository.IMetadataDomainRepository;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.pentahometadata.MetadataQueryComponent;
import org.pentaho.platform.util.messages.LocaleHelper;
import org.pentaho.studio.common.NoDataAccess;
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Relational (Pentaho Metadata) endpoints used by the Report workspace.
 * Served at /pentaho/plugin/studio-reporting/api/meta/*. Queries are expressed as a structured
 * JSON spec and executed through MetadataQueryComponent, so model security and row-level
 * security of the platform apply.
 */
@Path( "/studio-reporting/api/meta" )
public class MetadataResource {
  private static final Log LOG = LogFactory.getLog( MetadataResource.class );
  public static final int HARD_ROW_LIMIT = 50_000;

  protected IMetadataDomainRepository repo() {
    IMetadataDomainRepository r = PentahoSystem.get( IMetadataDomainRepository.class, PentahoSessionHolder.getSession() );
    if ( r == null ) {
      throw new IllegalStateException( "Metadata domain repository is not available" );
    }
    return r;
  }

  private static String locale() {
    return LocaleHelper.getLocale().toString();
  }

  @GET
  @Path( "/models" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response models() {
    try {
      return Json.ok( readableModels() );
    } catch ( Exception e ) {
      LOG.error( "models failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /**
   * The reporting models the current user may read, sorted by name: {@code [{domain, model, name, description}]}.
   * Also what the report assistant picks from (CWBA-1007).
   */
  public List<Map<String, Object>> readableModels() {
    IMetadataDomainRepository r = repo();
    String loc = locale();
    List<Map<String, Object>> out = new ArrayList<>();
    for ( String domainId : r.getDomainIds() ) {
      Domain d;
      try {
        d = r.getDomain( domainId );
      } catch ( Exception e ) {
        continue;
      }
      if ( d == null ) {
        continue;
      }
      for ( LogicalModel m : d.getLogicalModels() ) {
        if ( !r.hasAccess( IMetadataDomainRepository.ACCESS_TYPE_READ, m ) || isHidden( m ) ) {
          continue;
        }
        Map<String, Object> mm = new LinkedHashMap<>();
        mm.put( "domain", domainId );
        mm.put( "model", m.getId() );
        mm.put( "name", m.getName( loc ) );
        mm.put( "description", m.getDescription( loc ) );
        out.add( mm );
      }
    }
    out.sort( ( a, b ) -> String.valueOf( a.get( "name" ) ).compareToIgnoreCase( String.valueOf( b.get( "name" ) ) ) );
    return out;
  }

  private static boolean isHidden( LogicalModel m ) {
    Object v = m.getProperty( "visible" );
    return v != null && "false".equalsIgnoreCase( String.valueOf( v ).trim() );
  }

  @GET
  @Path( "/model" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response model( @QueryParam( "domain" ) String domainId, @QueryParam( "model" ) String modelId ) {
    try {
      return Json.ok( describeModel( domainId, modelId ) );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "model failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /**
   * The model's categories and columns as {@code GET model} answers them, for the current user. Also answers
   * {@code xtable.query}'s describe requests (CWBA-151) and the report assistant (CWBA-1007).
   */
  public Map<String, Object> describeModel( String domainId, String modelId ) throws Exception {
    Resolved rm = resolve( domainId, modelId );
    String loc = locale();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put( "domain", domainId );
    out.put( "model", modelId );
    out.put( "name", rm.model.getName( loc ) );
    List<Map<String, Object>> cats = new ArrayList<>();
    for ( Category c : rm.model.getCategories() ) {
      Map<String, Object> cm = new LinkedHashMap<>();
      cm.put( "id", c.getId() );
      cm.put( "name", c.getName( loc ) );
      List<Map<String, Object>> cols = new ArrayList<>();
      for ( LogicalColumn col : c.getLogicalColumns() ) {
        Object hidden = col.getProperty( "hidden" );
        if ( hidden != null && "true".equalsIgnoreCase( String.valueOf( hidden ) ) ) {
          continue;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put( "id", col.getId() );
        m.put( "category", c.getId() );
        m.put( "name", col.getName( loc ) );
        m.put( "description", col.getDescription( loc ) );
        m.put( "dataType", col.getDataType() == null ? "STRING" : col.getDataType().name() );
        m.put( "fieldType", col.getFieldType() == null ? null : col.getFieldType().name() );
        AggregationType agg = col.getAggregationType();
        m.put( "defaultAggregation", agg == null ? "NONE" : agg.name() );
        List<String> aggs = new ArrayList<>();
        if ( col.getAggregationList() != null ) {
          col.getAggregationList().forEach( a -> aggs.add( a.name() ) );
        }
        m.put( "aggregations", aggs );
        Object mask = col.getProperty( "mask" );
        if ( mask != null ) {
          m.put( "mask", String.valueOf( mask ) );
        }
        cols.add( m );
      }
      cm.put( "columns", cols );
      cats.add( cm );
    }
    out.put( "categories", cats );
    return out;
  }

  /** Distinct values of one column, for filter pickers and prompts. */
  @GET
  @Path( "/values" )
  @Produces( MediaType.APPLICATION_JSON )
  public Response values( @QueryParam( "domain" ) String domainId, @QueryParam( "model" ) String modelId,
                          @QueryParam( "column" ) String columnId, @QueryParam( "search" ) String search,
                          @QueryParam( "limit" ) Integer limit, @QueryParam( "where" ) String where ) {
    try {
      Resolved rm = resolve( domainId, modelId );
      ColumnRef ref = rm.column( columnId );
      Query q = new Query( rm.domain, rm.model );
      Selection s = new Selection( ref.category, ref.column, AggregationType.NONE );
      q.getSelections().add( s );
      q.getOrders().add( new Order( s, Order.Type.ASC ) );
      if ( search != null && !search.isBlank() ) {
        q.getConstraints().add( new Constraint( CombinationType.AND,
          MqlFormula.build( ref.formulaRef(), "CONTAINS", List.of( search ), MqlFormula.Kind.STRING ) ) );
      }
      // cascading prompts (CWBA-103): values of this column where other columns have the chosen values,
      // where = [{"column": id, "values": [...]}, ...]
      if ( where != null && !where.isBlank() ) {
        com.fasterxml.jackson.databind.JsonNode w = Json.parse( where );
        if ( !w.isArray() || w.size() > 10 ) {
          throw new Json.BadRequest( "where must be a list of at most 10 {column, values}" );
        }
        for ( com.fasterxml.jackson.databind.JsonNode c : w ) {
          List<String> vs = new ArrayList<>();
          c.path( "values" ).forEach( v -> vs.add( v.asText() ) );
          if ( vs.isEmpty() ) {
            continue;
          }
          ColumnRef wr = rm.column( Json.required( c, "column" ) );
          q.getConstraints().add( new Constraint( CombinationType.AND,
            MqlFormula.build( wr.formulaRef(), "IN", vs, kind( wr.column ) ) ) );
        }
      }
      q.setDisableDistinct( false );
      int max = limit == null || limit <= 0 ? 500 : Math.min( limit, 5000 );
      Map<String, Object> res = execute( q, max + 1 );
      @SuppressWarnings( "unchecked" )
      List<List<Object>> rows = (List<List<Object>>) res.get( "rows" );
      List<Object> vals = new ArrayList<>();
      for ( List<Object> row : rows ) {
        if ( vals.size() >= max ) {
          break;
        }
        vals.add( row.get( 0 ) );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "values", vals );
      out.put( "truncated", rows.size() > max );
      return Json.ok( out );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.error( "values failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /**
   * Body:
   * {domain, model, limit, distinct,
   *  columns:[{column, aggregation}],
   *  filters:[{column, op, values:[...], combine:"AND"|"OR"}],
   *  sorts:[{column, aggregation, dir:"ASC"|"DESC"}]}
   */
  @POST
  @Path( "/query" )
  @Consumes( MediaType.APPLICATION_JSON )
  @Produces( MediaType.APPLICATION_JSON )
  public Response query( String body ) {
    try {
      return Json.ok( runQuery( Json.parse( body ) ) );
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.warn( "metadata query failed", e );
      return Json.error( 500, e.getMessage() );
    }
  }

  /** Runs a structured query (see {@link #query}); also used by scheduled runs and PDF export. */
  public Map<String, Object> runQuery( JsonNode req ) {
    long start = System.currentTimeMillis();
    Query q = buildQuery( req );
    int limit = req.path( "limit" ).asInt( 1000 );
    limit = limit <= 0 ? HARD_ROW_LIMIT : Math.min( limit, HARD_ROW_LIMIT );
    Map<String, Object> out = execute( q, limit + 1 );
    @SuppressWarnings( "unchecked" )
    List<List<Object>> rows = (List<List<Object>>) out.get( "rows" );
    boolean truncated = rows.size() > limit;
    if ( truncated ) {
      rows.remove( rows.size() - 1 );
    }
    out.put( "truncated", truncated );
    List<String> formulas = new ArrayList<>();
    q.getConstraints().forEach( c -> formulas.add( c.getCombinationType() + " " + c.getFormula() ) );
    out.put( "constraints", formulas );
    out.put( "elapsedMs", System.currentTimeMillis() - start );
    return out;
  }

  /**
   * The Metadata {@link Query} for a structured request (columns, filters, sorts). Shared by
   * {@link #runQuery} and the PRD report compiler, which serializes it to MQL for a PmdDataFactory.
   */
  public Query buildQuery( JsonNode req ) {
    return buildQuery( req, null );
  }

  /** A filter compiled to an MQL parameter instead of literal values (see {@link #buildQuery(JsonNode, Map)}). */
  public static final class Prompt {
    public final String name;
    public final MqlFormula.Kind kind;
    public final boolean multi;
    public final List<String> defaults;

    Prompt( String name, MqlFormula.Kind kind, boolean multi, List<String> defaults ) {
      this.name = name;
      this.kind = kind;
      this.multi = multi;
      this.defaults = defaults;
    }
  }

  /**
   * Like {@link #buildQuery(JsonNode)}, but when {@code prompts} is non-null, filters that carry a
   * {@code param} name become MQL parameters ({@code [param:name]}) with their saved values as defaults,
   * and are reported in {@code prompts}. Only string and numeric filters with =, IN, NOT IN and
   * comparison operators are parameterized; the rest keep literal values. Filters with no values are
   * dropped, as on a scheduled run.
   */
  public Query buildQuery( JsonNode req, Map<String, Prompt> prompts ) {
    return buildQuery( req, prompts, false );
  }

  /**
   * @param designer whether this is the web Report Designer's Metadata editor (RD-3.3). It keeps the query's own order,
   *                 as Report Designer does (others sort the remaining columns too, see {@link #tieBreak}), and every
   *                 filter keeps its parameter or is refused, never quietly compared with the saved value instead
   */
  public Query buildQuery( JsonNode req, Map<String, Prompt> prompts, boolean designer ) {
    Resolved rm = resolve( Json.required( req, "domain" ), Json.required( req, "model" ) );
    Query q = new Query( rm.domain, rm.model );
    q.setDisableDistinct( !req.path( "distinct" ).asBoolean( false ) );

    Map<String, Selection> byKey = new LinkedHashMap<>();
    for ( JsonNode c : req.path( "columns" ) ) {
      ColumnRef ref = rm.column( Json.required( c, "column" ) );
      AggregationType agg = aggregation( Json.text( c, "aggregation", "NONE" ) );
      Selection s = new Selection( ref.category, ref.column, agg );
      q.getSelections().add( s );
      byKey.put( ref.column.getId() + "|" + agg.name(), s );
    }
    if ( q.getSelections().isEmpty() ) {
      throw new Json.BadRequest( "Select at least one column" );
    }
    Boolean previousOnTotals = null;
    for ( JsonNode f : req.path( "filters" ) ) {
      ColumnRef ref = rm.column( Json.required( f, "column" ) );
      List<String> vals = new ArrayList<>();
      f.path( "values" ).forEach( v -> vals.add( v.isNull() ? null : v.asText() ) );
      String op = Json.text( f, "op", "EQUAL" );
      AggregationType fagg = aggregation( Json.text( f, "aggregation", "NONE" ) );
      MqlFormula.Kind kind = filterKind( ref.column, fagg );
      if ( fagg != AggregationType.NONE ) {
        checkAggregateFilter( ref, fagg, op, Json.text( f, "combine", "AND" ) );
      }
      String fref = ref.formulaRef( fagg );
      String formula = null;
      if ( prompts != null ) {
        String param = Json.text( f, "param", null );
        if ( designer && param != null ) {
          formula = designerParameter( q, ref, fref, kind, op, param, vals );
        } else if ( vals.isEmpty() && !"IS_NULL".equals( op ) && !"NOT_NULL".equals( op ) ) {
          continue;
        } else if ( param != null && ( kind == MqlFormula.Kind.STRING || kind == MqlFormula.Kind.NUMERIC ) ) {
          formula = MqlFormula.buildParam( fref, op, param );
          if ( formula != null ) {
            boolean multi = MqlFormula.multiValued( op );
            vals.forEach( v -> MqlFormula.literal( v, kind ) ); // validates numbers
            q.getParameters().add( new Parameter( param,
              kind == MqlFormula.Kind.NUMERIC ? DataType.NUMERIC : DataType.STRING, csv( vals ) ) );
            prompts.put( param, new Prompt( param, kind, multi, vals ) );
          }
        }
      }
      if ( formula == null ) {
        formula = MqlFormula.build( fref, op, vals, kind );
      }
      String combine = Json.text( f, "combine", "AND" );
      boolean onTotals = fagg != AggregationType.NONE;
      checkCombination( previousOnTotals, onTotals, combine, ref );
      previousOnTotals = onTotals;
      q.getConstraints().add( new Constraint( "OR".equalsIgnoreCase( combine ) ? CombinationType.OR : CombinationType.AND,
        formula ) );
    }
    for ( JsonNode s : req.path( "sorts" ) ) {
      ColumnRef ref = rm.column( Json.required( s, "column" ) );
      AggregationType agg = aggregation( Json.text( s, "aggregation", "NONE" ) );
      Selection sel = byKey.get( ref.column.getId() + "|" + agg.name() );
      if ( sel == null ) {
        sel = new Selection( ref.category, ref.column, agg );
      }
      q.getOrders().add( new Order( sel, "DESC".equalsIgnoreCase( Json.text( s, "dir", "ASC" ) )
        ? Order.Type.DESC : Order.Type.ASC ) );
    }
    if ( !designer ) {
      tieBreak( q );
    }
    return q;
  }

  /**
   * CWBA-426: the condition of a designer's filter that reads a report parameter, and the query's parameter with the
   * filter's values as its default (none: the report's parameter has to have a value). The engine binds the report's
   * value as it is, so a date parameter compares as a date. A filter that can't read a parameter is refused.
   */
  static String designerParameter( Query q, ColumnRef ref, String fref, MqlFormula.Kind kind, String op, String param, List<String> vals ) {
    String name = "The filter on " + ref.column.getId() + " can't read the parameter " + param + ": ";
    if ( kind == MqlFormula.Kind.BOOLEAN ) {
      throw new Json.BadRequest( name + "true/false columns don't take one. Choose a value instead" );
    }
    boolean date = kind == MqlFormula.Kind.DATE;
    // one date compares with = or <>, which every database takes for a bound date
    String formula = date && "EQUAL".equals( op ) ? fref + " = [param:" + param + "]" : date && "NOT_EQUAL".equals( op ) ? fref + " <> [param:" + param + "]"
      : null;
    String general = MqlFormula.buildParam( fref, op, param );
    if ( general == null ) {
      throw new Json.BadRequest( name + ( "BETWEEN".equals( op ) ? "'between' needs two. Add two filters, 'at least' and 'at most', each with its own parameter"
        : "only equals, is one of, greater, less, at least and at most (and their opposites) take one, and its name is letters, digits, _ and -" ) );
    }
    vals.forEach( v -> MqlFormula.literal( v, kind ) ); // validates numbers and dates
    List<String> defaults = date ? vals.stream().map( v -> v.substring( 0, 10 ) ).toList() : vals;
    DataType type = date ? DataType.DATE : kind == MqlFormula.Kind.NUMERIC ? DataType.NUMERIC : DataType.STRING;
    // a parameter several filters read is in the query once, with one type and one default
    Parameter known = q.getParameters().stream().filter( p -> param.equals( p.getName() ) ).findFirst().orElse( null );
    if ( known != null && known.getType() != type ) {
      throw new Json.BadRequest( name + "another filter reads it as " + typeName( known.getType() ) + ", and this column is " + typeName( type )
        + ". Use a parameter of its own" );
    }
    String value = csv( defaults );
    String had = known == null ? "" : String.valueOf( known.getDefaultValue() );
    if ( !value.isEmpty() && !had.isEmpty() && !value.equals( had ) ) {
      throw new Json.BadRequest( name + "another filter reads it too, with another default value. Give both filters the same one, or a parameter each" );
    }
    if ( known == null || had.isEmpty() ) {
      q.getParameters().remove( known );
      q.getParameters().add( new Parameter( param, type, value ) );
    }
    return formula != null ? formula : general;
  }

  private static String typeName( DataType t ) {
    return t == DataType.DATE ? "a date" : t == DataType.NUMERIC ? "a number" : "text";
  }

  /**
   * Makes the row order deterministic: after the requested sorts, every other selected column is sorted
   * ascending. Without it, rows that tie on the requested sorts (e.g. the detail rows of a group) come back in
   * whatever order the database picks, which can differ between two runs of the same query. With a row limit
   * that even changes which rows are returned. The live view, exports, schedules and dashboards all build their
   * query here, so they agree row for row (found by the CWBA-92 parity suite).
   */
  static void tieBreak( Query q ) {
    java.util.Set<Selection> ordered = java.util.Collections.newSetFromMap( new java.util.IdentityHashMap<>() );
    java.util.Set<String> orderedKeys = new java.util.HashSet<>();
    for ( Order o : q.getOrders() ) {
      ordered.add( o.getSelection() );
      orderedKeys.add( key( o.getSelection() ) );
    }
    for ( Selection sel : q.getSelections() ) {
      if ( !ordered.contains( sel ) && orderedKeys.add( key( sel ) ) ) {
        q.getOrders().add( new Order( sel, Order.Type.ASC ) );
      }
    }
  }

  private static String key( Selection s ) {
    return s.getLogicalColumn().getId() + "|" + ( s.getAggregationType() == null ? "NONE" : s.getAggregationType().name() );
  }

  private Map<String, Object> execute( Query q, int maxRows ) {
    MetadataQueryComponent mqc = new MetadataQueryComponent();
    mqc.setQueryObject( q );
    mqc.setMaxRows( maxRows );
    mqc.setLive( false );
    boolean ran;
    try {
      ran = mqc.execute();
    } catch ( RuntimeException e ) {
      String why = refusal( e );
      if ( why != null ) {
        throw new Json.BadRequest( why );
      }
      throw e;
    }
    if ( !ran ) {
      throw new IllegalStateException( "Query execution failed - see pentaho.log for the SQL error" );
    }
    IPentahoResultSet rs = mqc.getResultSet();
    try {
      List<String> cols = new ArrayList<>();
      Object[][] headers = rs.getMetaData().getColumnHeaders();
      if ( headers != null && headers.length > 0 ) {
        for ( Object h : headers[0] ) {
          cols.add( String.valueOf( h ) );
        }
      }
      List<List<Object>> rows = new ArrayList<>();
      Object[] r;
      while ( rows.size() < maxRows && ( r = rs.next() ) != null ) {
        List<Object> row = new ArrayList<>( r.length );
        for ( Object v : r ) {
          row.add( jsonValue( v ) );
        }
        rows.add( row );
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put( "columns", cols );
      out.put( "rows", rows );
      return out;
    } finally {
      try {
        rs.close();
        rs.closeConnection();
      } catch ( Exception ignore ) {
        // best effort
      }
    }
  }

  public static Object jsonValue( Object v ) {
    return Json.value( v );
  }

  static AggregationType aggregation( String name ) {
    try {
      return AggregationType.valueOf( name.toUpperCase() );
    } catch ( Exception e ) {
      throw new Json.BadRequest( "Unknown aggregation " + name );
    }
  }

  /** MQL parameter default: values joined with '|', quoted (QueryXmlHelper parses it with a CSV tokenizer). */
  static String csv( List<String> vals ) {
    StringBuilder b = new StringBuilder();
    for ( String v : vals ) {
      if ( b.length() > 0 ) {
        b.append( '|' );
      }
      b.append( '"' ).append( v.replace( "\"", "\"\"" ) ).append( '"' );
    }
    return b.toString();
  }

  /** Operators a filter on an aggregated value may use: comparisons only (a list of sums has no values to pick). */
  static final java.util.Set<String> AGGREGATE_OPS = java.util.Set.of( "EQUAL", "NOT_EQUAL", "GT", "GTE", "LT", "LTE", "BETWEEN" );

  /** The type a filter compares: counts, sums and averages are numbers; minimum and maximum keep the column's type. */
  static MqlFormula.Kind filterKind( LogicalColumn c, AggregationType agg ) {
    switch ( agg ) {
      case SUM:
      case AVERAGE:
      case COUNT:
      case COUNT_DISTINCT:
        return MqlFormula.Kind.NUMERIC;
      default:
        return kind( c );
    }
  }

  /**
   * A filter on an aggregated value (CWBA-175) becomes SQL HAVING. HAVING is applied after the row filters, so it
   * cannot be OR-ed with them; sum and average need a numeric column; the operator must be a comparison.
   */
  static void checkAggregateFilter( ColumnRef ref, AggregationType agg, String op, String combine ) {
    String name = agg.name() + " of " + ref.column.getId();
    if ( "OR".equalsIgnoreCase( combine ) ) {
      throw new Json.BadRequest( "The filter on " + name + " cannot be combined with OR: filters on totals apply after the row filters" );
    }
    if ( ( agg == AggregationType.SUM || agg == AggregationType.AVERAGE ) && kind( ref.column ) != MqlFormula.Kind.NUMERIC ) {
      throw new Json.BadRequest( "Cannot filter on " + name + ": " + ref.column.getId() + " is not numeric" );
    }
    if ( !AGGREGATE_OPS.contains( op ) ) {
      throw new Json.BadRequest( "A filter on " + name + " must compare (=, ≠, >, ≥, <, ≤, between), not " + op );
    }
  }

  /**
   * CWBA-529: a filter on rows and one on totals can't be joined with OR, whichever comes first: the row filters go to
   * SQL WHERE and those on totals to HAVING, which applies to what WHERE left. The metadata layer refuses it too; this
   * says so in Studio's words.
   */
  static void checkCombination( Boolean previousOnTotals, boolean onTotals, String combine, ColumnRef ref ) {
    if ( previousOnTotals != null && previousOnTotals != onTotals && "OR".equalsIgnoreCase( combine ) ) {
      throw new Json.BadRequest( "The filter on " + ref.column.getId() + " can't be joined with OR to the filter before it: "
        + "one is on each row's value and the other on totals, and filters on totals apply after the row filters. "
        + "Join them with AND." );
    }
  }

  /**
   * CWBA-529: what to tell the user when the metadata layer refuses a condition SQL can't do as written, or null for
   * any other error. Never its own text: that has the query's formulas in it.
   */
  public static String refusal( Throwable t ) {
    for ( Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause() ) {
      String m = String.valueOf( c.getMessage() );
      if ( m.contains( "SqlGenerator.ERROR_0018" ) ) {
        return "A filter on each row's value and a filter on totals can't be joined with OR: filters on totals apply "
          + "after the row filters. Join them with AND.";
      }
      if ( m.contains( "SqlGenerator.ERROR_0019" ) ) {
        return "A filter mixes each row's value and totals. Use one filter for each, joined with AND.";
      }
      if ( m.contains( "SqlGenerator.ERROR_0020" ) ) {
        return "A filter asks for a total of a column that is a calculation of totals already. Filter on the column's "
          + "own value instead.";
      }
    }
    return null;
  }

  static MqlFormula.Kind kind( LogicalColumn c ) {
    DataType t = c.getDataType();
    if ( t == null ) {
      return MqlFormula.Kind.STRING;
    }
    switch ( t ) {
      case NUMERIC:
        return MqlFormula.Kind.NUMERIC;
      case DATE:
        return MqlFormula.Kind.DATE;
      case BOOLEAN:
        return MqlFormula.Kind.BOOLEAN;
      default:
        return MqlFormula.Kind.STRING;
    }
  }

  /** The domain of a model the current user may read (access-checked, same as queries). */
  public Domain readableDomain( String domainId, String modelId ) {
    return resolve( domainId, modelId ).domain;
  }

  private Resolved resolve( String domainId, String modelId ) {
    if ( domainId == null || modelId == null ) {
      throw new Json.BadRequest( "domain and model are required" );
    }
    IMetadataDomainRepository r = repo();
    Domain d = r.getDomain( domainId );
    // the repository leaves out what the user may not use, so all of these look alike here, and must to the user too
    LogicalModel m = d == null ? null : d.findLogicalModel( modelId );
    if ( m == null || !r.hasAccess( IMetadataDomainRepository.ACCESS_TYPE_READ, m ) ) {
      LOG.info( "Model " + modelId + " of " + domainId + " isn't there, or isn't open to the user" );
      throw new NoDataAccess( modelId );
    }
    repairInlineSql( d );
    return new Resolved( d, m );
  }

  /**
   * Data sources defined with a SQL query (Data Source Wizard "SQL Query" models) are stored as
   * INLINE_SQL physical tables, and Pentaho Metadata wraps that SQL in a sub-select:
   * {@code FROM (<sql>) alias}. A query saved with a trailing semicolon ("select * from customers;")
   * therefore fails on every database. The trailing semicolons are removed here.
   *
   * <p>This deliberately patches the platform's shared, cached Domain (cloning does not help: logical
   * columns keep references to the original tables). It only touches tables whose SQL ends in ';',
   * which no consumer can run anyway, so PIR, Mondrian-on-metadata and the wizard are fixed too, never
   * broken. Nothing is written back to the repository; the cache reloads from the stored XMI.</p>
   */
  static void repairInlineSql( Domain d ) {
    for ( org.pentaho.metadata.model.IPhysicalModel pm : d.getPhysicalModels() ) {
      for ( org.pentaho.metadata.model.IPhysicalTable t : pm.getPhysicalTables() ) {
        if ( t instanceof org.pentaho.metadata.model.SqlPhysicalTable ) {
          org.pentaho.metadata.model.SqlPhysicalTable st = (org.pentaho.metadata.model.SqlPhysicalTable) t;
          if ( st.getTargetTableType() == org.pentaho.metadata.model.concept.types.TargetTableType.INLINE_SQL ) {
            synchronized ( st ) {
              String sql = st.getTargetTable();
              String fixed = stripTrailingSemicolons( sql );
              if ( sql != null && !sql.equals( fixed ) ) {
                st.setTargetTable( fixed );
                LOG.info( "Analytics Studio: removed trailing ';' from the SQL of table " + st.getId() + " in " + d.getId() );
              }
            }
          }
        }
      }
    }
  }

  /** "select * from t; \n" -> "select * from t". Leaves SQL without trailing semicolons unchanged. */
  static String stripTrailingSemicolons( String sql ) {
    if ( sql == null ) {
      return null;
    }
    String t = sql.stripTrailing();
    if ( !t.endsWith( ";" ) ) {
      return sql;
    }
    while ( t.endsWith( ";" ) ) {
      t = t.substring( 0, t.length() - 1 ).stripTrailing();
    }
    return t;
  }

  static final class ColumnRef {
    final Category category;
    final LogicalColumn column;

    ColumnRef( Category category, LogicalColumn column ) {
      this.category = category;
      this.column = column;
    }

    String formulaRef() {
      return MqlFormula.ref( category.getId(), column.getId() );
    }

    /**
     * The reference a filter on this column uses. Each row's value of a column that adds up by default names NONE
     * (CWBA-529): unnamed, the metadata layer would use the column's own aggregation and filter its totals.
     */
    String formulaRef( AggregationType agg ) {
      AggregationType own = column.getAggregationType();
      if ( ( agg == null || agg == AggregationType.NONE ) && own != null && own != AggregationType.NONE ) {
        return MqlFormula.ref( category.getId(), column.getId(), AggregationType.NONE.name(), true );
      }
      return MqlFormula.ref( category.getId(), column.getId(), agg == null ? null : agg.name() );
    }
  }

  static final class Resolved {
    final Domain domain;
    final LogicalModel model;

    Resolved( Domain domain, LogicalModel model ) {
      this.domain = domain;
      this.model = model;
    }

    ColumnRef column( String columnId ) {
      for ( Category c : model.getCategories() ) {
        LogicalColumn col = c.findLogicalColumn( columnId );
        if ( col != null ) {
          return new ColumnRef( c, col );
        }
      }
      // not there for this user: hidden by the model's security, or removed. One answer, without the name (CWBA-530)
      throw new NoFieldAccess();
    }
  }
}
