/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactoryDesignTimeSupport;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.designtime.datafactory.DesignTimeDataFactoryContext;
import org.pentaho.reporting.engine.classic.core.designtime.DesignTimeDataSchemaModel;
import org.pentaho.reporting.engine.classic.core.StaticDataRow;
import org.pentaho.reporting.engine.classic.core.states.QueryDataRowWrapper;
import org.pentaho.reporting.engine.classic.core.util.CloseableTableModel;
import org.pentaho.reporting.engine.classic.core.wizard.DataAttributes;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchema;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchemaCompiler;
import org.pentaho.reporting.engine.classic.core.wizard.DefaultDataAttributeContext;
import org.pentaho.reporting.engine.classic.core.MetaAttributeNames;
import org.pentaho.reporting.engine.classic.core.MetaTableModel;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactoryModule;

import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The report's fields (RD-1.9, CWBA-238), as Report Designer's field list shows them: the query's columns with their
 * types, the report's functions and expressions, and its parameters, compiled by the engine's DataSchemaCompiler.
 * <p>
 * This is the first place the designer runs a report's query, so (review of #48):
 * <ul>
 * <li>only the stored report's own data sources are used (the caller passes the parsed stored file);</li>
 * <li>only data source types on {@link #QUERYABLE} are set up and asked, never scripts, PDI, XPath outside {@link XmlSources} (files and URLs)
 * or any other type: those are left out with a note, so their columns are missing;</li>
 * <li>the query is asked for its structure with at most one row, and stops after {@link #TIMEOUT_SECONDS} (or the
 * report's own timeout when shorter): the data source's query timeout is set, and past the limit the query is
 * cancelled and its thread interrupted;</li>
 * <li>a failure answers with a generic message and an id; the details (SQL, connection) go to the log at DEBUG.</li>
 * </ul>
 */
public final class DesignerFields {
  private static final Log LOG = LogFactory.getLog( DesignerFields.class );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  /** The longest a field list waits for a data source. */
  public static final int TIMEOUT_SECONDS = 30;

  /** Data source types the designer may ask for their query's columns: the engine's own, matched exactly. */
  static final Set<String> QUERYABLE = Set.of(
    "org.pentaho.reporting.engine.classic.core.TableDataFactory",
    "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DenormalizedMDXDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.LegacyBandedMDXDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.BandedMDXDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.DenormalizedMDXDataFactory",
    "org.pentaho.reporting.engine.classic.extensions.datasources.olap4j.LegacyBandedMDXDataFactory",
    // RD-13.2: an XML data source runs only as the copy that checks its file ({@link #flatten} makes it)
    XmlSources.Checked.class.getName(),
    // RD-13.1: a PDI source runs only as the copy that applies the transformation policy ({@link #flatten(DataFactory, AbstractReportDefinition)})
    KettleSources.Checked.class.getName(),
    // RD-13.3: sequence and CDA sources run only as the copies that check them
    SequenceSources.Checked.class.getName(),
    CdaSources.Checked.class.getName() );

  /** Whether a data source type may be asked (tests add their own slow or failing types). */
  static java.util.function.Predicate<String> queryable = QUERYABLE::contains;

  /**
   * Runs a query on a new thread, never a pooled one: the platform's session is inherited when a thread is created,
   * so a reused thread would run one user's query (its data security, its role's catalogs) as another (RD-7.1).
   */
  private static <T> Future<T> start( java.util.concurrent.Callable<T> query ) {
    java.util.concurrent.FutureTask<T> f = new java.util.concurrent.FutureTask<>( query );
    Thread t = new Thread( f, "studio-reporting-fields" );
    t.setDaemon( true );
    t.start();
    return f;
  }

  private DesignerFields() {
  }

  /** The fields of a stored report (the caller holds no lock on it: a copy is used). */
  public static ObjectNode fields( MasterReport stored ) throws org.pentaho.reporting.engine.classic.core.ReportDataFactoryException {
    return fields( stored, TIMEOUT_SECONDS * 1000L, null );
  }

  static ObjectNode fields( MasterReport stored, long timeoutMs ) throws org.pentaho.reporting.engine.classic.core.ReportDataFactoryException {
    return fields( stored, timeoutMs, null );
  }

  /**
   * @param query RD-3.1: another of the stored report's queries (the active query chosen in the data sources panel
   *              before saving); null for the report's own
   */
  public static ObjectNode fields( MasterReport stored, long timeoutMs, String query ) throws org.pentaho.reporting.engine.classic.core.ReportDataFactoryException {
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    ObjectNode out = F.objectNode();
    ArrayNode notes = out.putArray( "notes" );
    if ( query != null ) {
      if ( !ReportData.queryNames( copy ).contains( query ) ) {
        throw new IllegalArgumentException( "The report has no query named " + query );
      }
      copy.setQuery( query );
      out.put( "query", query );
    }
    CompoundDataFactory usable = new CompoundDataFactory();
    for ( DataFactory df : flatten( copy.getDataFactory(), copy ) ) {
      String cls = df.getClass().getName();
      String refused = queryable.test( cls ) ? ConnectionRules.runReason( df ) : null;
      if ( queryable.test( cls ) && refused == null ) {
        usable.add( df );
      } else if ( refused != null ) {
        notes.add( "The columns of a " + cls.substring( cls.lastIndexOf( '.' ) + 1 ) + " data source aren't listed: " + refused );
      } else {
        String why = DesignerMetadata.restriction( cls );
        notes.add( "The columns of a " + cls.substring( cls.lastIndexOf( '.' ) + 1 ) + " data source aren't listed: "
          + ( why != null ? why.substring( 0, 1 ).toLowerCase() + why.substring( 1 ) : "the web designer doesn't run this type of data source" ) );
      }
    }
    copy.setDataFactory( usable );
    int reportTimeout = copy.getQueryTimeout();
    int seconds = (int) Math.max( 1, Math.min( timeoutMs / 1000, reportTimeout > 0 ? reportTimeout : Integer.MAX_VALUE ) );

    TableModel columns = new DefaultTableModel();
    query = copy.getQuery();
    if ( query != null && usable.size() > 0 ) {
      try {
        if ( !usable.isQueryExecutable( query, new StaticDataRow() ) ) {
          throw new NoQuery();
        }
        String scripted = scripted( usable, query );
        if ( scripted != null ) {
          notes.add( scripted );
          throw new Skipped();
        }
        columns = structure( copy, usable, query, seconds, timeoutMs );
      } catch ( Skipped e ) {
        // noted
      } catch ( NoQuery e ) {
        notes.add( "No listed data source has the report's query " + query );
      } catch ( TimeoutException e ) {
        out.put( "error", "The report's query took longer than " + seconds + ( seconds == 1 ? " second" : " seconds" ) + "; its columns aren't listed" );
      } catch ( Exception e ) {
        String id = UUID.randomUUID().toString().substring( 0, 8 );
        if ( LOG.isDebugEnabled() ) {
          LOG.debug( "Reading the fields of the report's query failed [" + id + "]", e );
        }
        out.put( "error", "The report's query couldn't be run to list its columns (error " + id + ")" );
      }
    }

    Schema model = new Schema( copy );
    DataSchema schema = new DataSchemaCompiler( model.getDataSchemaDefinition(), model.getDataAttributeContext(), copy.getResourceManager() )
      .compile( columns, copy.getExpressions().getExpressions(), model.parameterRow(), model.parameterEntries(), copy.getReportEnvironment() );
    ArrayNode fields = out.putArray( "fields" );
    DefaultDataAttributeContext ctx = new DefaultDataAttributeContext();
    for ( String name : schema.getNames() ) {
      DataAttributes a = schema.getAttributes( name );
      String source = text( a.getMetaAttribute( MetaAttributeNames.Core.NAMESPACE, MetaAttributeNames.Core.SOURCE, String.class, ctx ) );
      if ( Boolean.TRUE.equals( a.getMetaAttribute( MetaAttributeNames.Core.NAMESPACE, MetaAttributeNames.Core.INDEXED_COLUMN, Boolean.class, ctx ) ) ) {
        continue; // the ::column::n aliases aren't fields to place
      }
      boolean system = MetaAttributeNames.Core.SOURCE_VALUE_ENVIRONMENT.equals( source );
      if ( system && SystemValues.label( name ) == null ) {
        continue; // RD-4.3: only the system values the engine maps (env::username, env::roles...)
      }
      Object type = a.getMetaAttribute( MetaAttributeNames.Core.NAMESPACE, MetaAttributeNames.Core.TYPE, Class.class, ctx );
      Object label = system ? SystemValues.label( name )
        : a.getMetaAttribute( MetaAttributeNames.Formatting.NAMESPACE, MetaAttributeNames.Formatting.LABEL, String.class, ctx );
      if ( ( label == null || label.equals( name ) ) && columns instanceof TypedColumns
        && ( source == null || MetaAttributeNames.Core.SOURCE_VALUE_TABLE.equals( source ) ) ) {
        label = ( (TypedColumns) columns ).labels.get( name );
      }
      ObjectNode f = fields.addObject();
      f.put( "name", name );
      f.put( "type", type instanceof Class ? ( (Class<?>) type ).getName() : "java.lang.Object" );
      f.put( "source", source == null ? MetaAttributeNames.Core.SOURCE_VALUE_TABLE : source );
      if ( label instanceof String && !( (String) label ).isBlank() && !label.equals( name ) ) {
        f.put( "label", (String) label );
      }
    }
    return out;
  }

  /**
   * The first row of the stored report's query (RD-2.2: what the formula editor evaluates against), under the same
   * rules as the field list: allow-listed data sources only, one row, the time limit. Empty when none can be read.
   */
  public static java.util.Map<String, Object> firstRow( MasterReport stored ) {
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    CompoundDataFactory usable = new CompoundDataFactory();
    for ( DataFactory df : flatten( copy.getDataFactory(), copy ) ) {
      if ( queryable.test( df.getClass().getName() ) && ConnectionRules.runReason( df ) == null ) {
        usable.add( df );
      }
    }
    copy.setDataFactory( usable );
    java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
    String query = copy.getQuery();
    int reportTimeout = copy.getQueryTimeout();
    int seconds = Math.max( 1, Math.min( TIMEOUT_SECONDS, reportTimeout > 0 ? reportTimeout : Integer.MAX_VALUE ) );
    if ( query == null || usable.size() == 0 ) {
      return row;
    }
    try {
      if ( !usable.isQueryExecutable( query, new StaticDataRow() ) || scripted( usable, query ) != null ) {
        return row;
      }
      TableModel t = run( copy, usable, query, seconds, TIMEOUT_SECONDS * 1000L, 1, null, ParameterDefaults.row( copy, new java.util.ArrayList<>() ) );
      if ( t.getRowCount() > 0 ) {
        for ( int c = 0; c < t.getColumnCount(); c++ ) {
          row.put( t.getColumnName( c ), t.getValueAt( 0, c ) );
        }
      }
    } catch ( Exception e ) {
      if ( LOG.isDebugEnabled() ) {
        LOG.debug( "Reading the first row of the report's query failed", e );
      }
    }
    return row;
  }

  /** The most rows the data preview shows (RD-3.1), and the most characters of a value. */
  public static final int PREVIEW_ROWS = 100;
  static final int PREVIEW_CELL = 200;

  /**
   * The first rows of one of the stored report's queries (RD-3.1: the data sources panel's preview), run with the
   * report's parameter defaults under the field list's rules: allow-listed data sources, the time limit, at most
   * {@link #PREVIEW_ROWS} rows, values as short text, generic errors. {columns: [{name, type}], rows: [[text]],
   * more, notes} or {error}.
   */
  public static ObjectNode preview( MasterReport stored, String query, int limit ) {
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    ObjectNode out = F.objectNode().put( "query", query );
    ArrayNode notes = out.putArray( "notes" );
    if ( !ReportData.queryNames( copy ).contains( query ) ) {
      throw new IllegalArgumentException( "The report has no query named " + query );
    }
    CompoundDataFactory usable = new CompoundDataFactory();
    for ( DataFactory df : flatten( copy.getDataFactory(), copy ) ) {
      if ( queryable.test( df.getClass().getName() ) && ConnectionRules.runReason( df ) == null ) {
        usable.add( df );
      }
    }
    copy.setDataFactory( usable );
    if ( usable.size() == 0 || !usable.isQueryExecutable( query, new StaticDataRow() ) ) {
      String refused = null;
      for ( DataFactory df : flatten( stored.getDataFactory(), stored ) ) {
        if ( java.util.List.of( df.getQueryNames() ).contains( query ) && queryable.test( df.getClass().getName() ) ) {
          refused = ConnectionRules.runReason( df );
        }
      }
      return out.put( "error", refused != null ? "The query's connection isn't opened: " + refused
        : "The query's data source can't be previewed on the web; preview it in Report Designer" );
    }
    String scripted = scripted( usable, query );
    if ( scripted != null ) {
      return out.put( "error", scripted );
    }
    int n = Math.max( 1, Math.min( PREVIEW_ROWS, limit ) );
    int reportTimeout = copy.getQueryTimeout();
    int seconds = Math.max( 1, Math.min( TIMEOUT_SECONDS, reportTimeout > 0 ? reportTimeout : Integer.MAX_VALUE ) );
    java.util.List<String> paramNotes = new java.util.ArrayList<>();
    try {
      TableModel t = run( copy, usable, query, seconds, TIMEOUT_SECONDS * 1000L, n + 1, null, ParameterDefaults.row( copy, paramNotes ) );
      ArrayNode cols = out.putArray( "columns" );
      for ( int c = 0; c < t.getColumnCount(); c++ ) {
        cols.addObject().put( "name", t.getColumnName( c ) ).put( "type", t.getColumnClass( c ) == null ? "java.lang.Object" : t.getColumnClass( c ).getName() );
      }
      ArrayNode rows = out.putArray( "rows" );
      for ( int r = 0; r < Math.min( n, t.getRowCount() ); r++ ) {
        ArrayNode row = rows.addArray();
        for ( int c = 0; c < t.getColumnCount(); c++ ) {
          row.add( cell( t.getValueAt( r, c ) ) );
        }
      }
      out.put( "more", t.getRowCount() > n );
    } catch ( TimeoutException e ) {
      out.put( "error", "The query took longer than " + seconds + ( seconds == 1 ? " second" : " seconds" ) );
    } catch ( Exception e ) {
      String id = UUID.randomUUID().toString().substring( 0, 8 );
      if ( LOG.isDebugEnabled() ) {
        LOG.debug( "Previewing a query failed [" + id + "]", e );
      }
      out.put( "error", "The query couldn't be run (error " + id + ")" );
    }
    paramNotes.forEach( notes::add );
    return out;
  }

  /**
   * RD-3.2: a query being written in the SQL editor, run like the preview on its stored SQL data source (by document
   * id, d0, d1…): the connection is the stored file's, never the browser's. Needs the Write Report Queries permission
   * (SecurityException), an approved JNDI connection or one the JDBC policy allows, no script on the source or the
   * query, and the query guard for authors who aren't administrators ({error} otherwise).
   */
  public static ObjectNode test( MasterReport stored, String sourceId, String query, String text ) {
    return test( stored, sourceId, query, text, null );
  }

  /** builder: RD-3.3, a Metadata query in the builder's form (the server builds its MQL); otherwise text is the query. */
  public static ObjectNode test( MasterReport stored, String sourceId, String query, String text, com.fasterxml.jackson.databind.JsonNode builder ) {
    return test( stored, sourceId, query, text, builder, null );
  }

  /**
   * CWBA-1282: {@code jndi}, the server connection shown in the SQL editor when it isn't the saved one (a new source,
   * or a changed connection): the query runs on that connection, if it is approved now, with every check of a saved
   * run. Custom JDBC connections still run only once saved (their details pass the JDBC policy on save).
   */
  public static ObjectNode test( MasterReport stored, String sourceId, String query, String text, com.fasterxml.jackson.databind.JsonNode builder,
                                 String jndi ) {
    return test( stored, sourceId, query, text, builder, jndi, null );
  }

  /**
   * CWBA-1346: {@code newSource}, a Metadata or MDX data source not saved yet, as the document sends it on Apply. The
   * server builds it on a copy of the report with the code Apply uses (permission, domain, approved catalog, no
   * scripts; an olap4j connection only from an approved catalog), with just the query being run, which then takes the
   * path of a saved source's query.
   */
  public static ObjectNode test( MasterReport stored, String sourceId, String query, String text, com.fasterxml.jackson.databind.JsonNode builder,
                                 String jndi, com.fasterxml.jackson.databind.JsonNode newSource ) {
    if ( !Boolean.TRUE.equals( ConnectionRules.mayWriteQueries.get() ) ) {
      throw new SecurityException( "Running queries you write needs the Write Report Queries permission" );
    }
    ReportData.name( query, "The query" );
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    ObjectNode out = F.objectNode().put( "query", query );
    out.putArray( "notes" );
    java.util.List<DataFactory> sources = ReportData.sources( copy.getDataFactory() );
    int i = sourceId != null && sourceId.matches( "d[0-9]{1,4}" ) ? Integer.parseInt( sourceId.substring( 1 ) ) : -1;
    if ( newSource != null && newSource.isObject() && ( i < 0 || i >= sources.size() ) ) {
      String cls = newSource.path( "class" ).asText( "" );
      if ( MqlSources.PMD.equals( cls ) || MdxSources.creates( cls ) ) {
        // only the query being run: its text or builder form comes below, checked as a saved source's
        ObjectNode a = newSource.deepCopy();
        a.putArray( "queries" ).add( query );
        if ( !( a.get( MqlSources.PMD.equals( cls ) ? "mql" : "mdx" ) instanceof ObjectNode ) ) {
          return out.put( "error", "Save the report first: the query runs on a saved SQL, Metadata or MDX data source" );
        }
        ObjectNode part = (ObjectNode) a.get( MqlSources.PMD.equals( cls ) ? "mql" : "mdx" );
        part.putObject( "texts" ).put( query, "" );
        if ( part.has( "builder" ) ) {
          part.putObject( "builder" );
        }
        DataFactory made;
        try {
          made = MqlSources.PMD.equals( cls ) ? MqlSources.create( "Unsaved", a ) : MdxSources.create( copy, "Unsaved", a );
        } catch ( DocumentApplier.Refused r ) {
          return out.put( "error", r.getMessage() );
        }
        CompoundDataFactory all = new CompoundDataFactory();
        sources.forEach( all::add );
        all.add( made );
        copy.setDataFactory( all );
        sources = ReportData.sources( copy.getDataFactory() );
        i = sources.size() - 1;
      }
    }
    if ( i >= 0 && i < sources.size() && sources.get( i ) instanceof org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory ) {
      org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory pmd =
        (org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory) sources.get( i );
      String why = ConnectionRules.scriptReason( pmd, query );
      String mql;
      try {
        if ( why != null ) {
          return out.put( "error", why );
        }
        mql = builder != null && builder.isObject() ? MqlSources.built( "The query", pmd, builder ) : MqlSources.raw( "The query", pmd, text );
      } catch ( DocumentApplier.Refused r ) {
        return out.put( "error", r.getMessage() );
      }
      pmd.setQuery( query, mql, pmd.getScriptingLanguage( query ), pmd.getScript( query ) );
      for ( DataFactory other : sources ) {
        if ( other != pmd && java.util.List.of( other.getQueryNames() ).contains( query ) ) {
          return out.put( "error", "Another data source has a query named " + query + "; rename one of them" );
        }
      }
      ObjectNode result;
      try {
        result = preview( copy, query, PREVIEW_ROWS );
      } catch ( RuntimeException e ) {
        String id = UUID.randomUUID().toString().substring( 0, 8 );
        LOG.debug( "Testing a Metadata query failed [" + id + "]", e );
        result = F.objectNode().put( "query", query ).put( "error", "The query couldn't be run (error " + id + ")" );
        result.putArray( "notes" );
      }
      return result.put( "mql", mql );
    }
    if ( i >= 0 && i < sources.size() && MdxSources.handles( sources.get( i ) ) ) {
      DataFactory mdx = sources.get( i );
      String why = ConnectionRules.scriptReason( mdx, query );
      if ( why == null ) {
        why = MdxSources.writable( mdx, text, copy );
      }
      if ( why != null ) {
        return out.put( "error", why.substring( 0, 1 ).toUpperCase() + why.substring( 1 ) );
      }
      try {
        mdx.getClass().getMethod( "setQuery", String.class, String.class, String.class, String.class )
          .invoke( mdx, query, text, ConnectionRules.call( mdx, "getScriptingLanguage", query ), ConnectionRules.call( mdx, "getScript", query ) );
      } catch ( ReflectiveOperationException e ) {
        return out.put( "error", "The query couldn't be set" );
      }
      for ( DataFactory other : sources ) {
        if ( other != mdx && java.util.List.of( other.getQueryNames() ).contains( query ) ) {
          return out.put( "error", "Another data source has a query named " + query + "; rename one of them" );
        }
      }
      try {
        return preview( copy, query, PREVIEW_ROWS );
      } catch ( RuntimeException e ) {
        String id = UUID.randomUUID().toString().substring( 0, 8 );
        LOG.debug( "Testing an MDX query failed [" + id + "]", e );
        ObjectNode r = F.objectNode().put( "query", query ).put( "error", "The query couldn't be run (error " + id + ")" );
        r.putArray( "notes" );
        return r;
      }
    }
    boolean storedSql = i >= 0 && i < sources.size()
      && sources.get( i ) instanceof org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
    org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory df;
    if ( jndi != null ) {
      // checked here, now: what the page shows may be out of date
      String name = jndi.trim();
      if ( name.isEmpty() || name.length() > 200 || !ConnectionRules.approvedJndi.test( name ) ) {
        return out.put( "error", "The connection " + name + " isn't approved for reports; an administrator approves connections" );
      }
      // CWBA-1414: found as the platform finds a saved report's connection (repository connections included)
      org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider provider = ConnectionRules.serverConnection( name );
      if ( storedSql ) {
        df = (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory) sources.get( i );
        df.setConnectionProvider( provider );
      } else if ( i < 0 || i >= sources.size() ) {
        // a source not saved yet: added to the copy only
        df = new org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory( provider );
        CompoundDataFactory all = new CompoundDataFactory();
        sources.forEach( all::add );
        all.add( df );
        copy.setDataFactory( all );
        sources = ReportData.sources( copy.getDataFactory() );
        // the compound keeps its own copy of each source
        df = (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory) sources.get( sources.size() - 1 );
      } else {
        return out.put( "error", "Save the report first: the query runs on a saved SQL, Metadata or MDX data source" );
      }
    } else if ( storedSql ) {
      df = (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory) sources.get( i );
    } else {
      return out.put( "error", "Save the report first: the query runs on a saved SQL, Metadata or MDX data source" );
    }
    if ( text.length() > SqlSources.MAX_TEXT ) {
      return out.put( "error", "A query is at most " + SqlSources.MAX_TEXT + " characters" );
    }
    String why = SqlSources.runnable( df );
    if ( why == null ) {
      why = ConnectionRules.scriptReason( df, query );
    }
    if ( why == null ) {
      try {
        SqlSources.guard( "The query", text, copy );
      } catch ( DocumentApplier.Refused r ) {
        why = r.getMessage();
      }
    }
    if ( why != null ) {
      return out.put( "error", why.substring( 0, 1 ).toUpperCase() + why.substring( 1 ) );
    }
    // the query's text in the copy, on the stored source's own connection
    df.setQuery( query, text, df.getScriptingLanguage( query ), df.getScript( query ) );
    // other sources may not answer the name first
    for ( DataFactory other : sources ) {
      if ( other != df && java.util.List.of( other.getQueryNames() ).contains( query ) ) {
        return out.put( "error", "Another data source has a query named " + query + "; rename one of them" );
      }
    }
    return preview( copy, query, PREVIEW_ROWS );
  }

  /** A value as the preview shows it: short text; binary values aren't sent. */
  static String cell( Object v ) {
    if ( v == null ) {
      return null;
    }
    if ( v instanceof byte[] || v instanceof java.sql.Blob || v instanceof java.awt.Image || v instanceof java.io.InputStream ) {
      return "(binary)";
    }
    String s = v instanceof java.util.Date ? new java.text.SimpleDateFormat( "yyyy-MM-dd HH:mm:ss" ).format( (java.util.Date) v )
      : v instanceof java.math.BigDecimal ? ( (java.math.BigDecimal) v ).toPlainString() : String.valueOf( v );
    return s.length() > PREVIEW_CELL ? s.substring( 0, PREVIEW_CELL ) + "…" : s;
  }

  /** The most rows conditional formatting's top/bottom rules read (RD-2.5). */
  public static final int MAX_ROWS = 50_000;

  /**
   * Some columns of the stored report's rows (RD-2.5: top/bottom thresholds per group), under the field list's
   * rules (allow-listed data sources, the time limit), at most {@link #MAX_ROWS}; null when there are more, or none
   * can be read.
   */
  public static java.util.List<Object[]> rows( MasterReport stored, String[] columns ) {
    MasterReport copy;
    synchronized ( stored ) {
      copy = (MasterReport) stored.derive( true );
    }
    CompoundDataFactory usable = new CompoundDataFactory();
    for ( DataFactory df : flatten( copy.getDataFactory(), copy ) ) {
      if ( queryable.test( df.getClass().getName() ) && ConnectionRules.runReason( df ) == null ) {
        usable.add( df );
      }
    }
    copy.setDataFactory( usable );
    String query = copy.getQuery();
    int reportTimeout = copy.getQueryTimeout();
    int seconds = Math.max( 1, Math.min( TIMEOUT_SECONDS, reportTimeout > 0 ? reportTimeout : Integer.MAX_VALUE ) );
    if ( query == null || usable.size() == 0 ) {
      return null;
    }
    try {
      if ( !usable.isQueryExecutable( query, new StaticDataRow() ) || scripted( usable, query ) != null ) {
        return null;
      }
      TableModel t = run( copy, usable, query, seconds, TIMEOUT_SECONDS * 1000L, MAX_ROWS + 1, columns, ParameterDefaults.row( copy, new java.util.ArrayList<>() ) );
      if ( t.getRowCount() > MAX_ROWS ) {
        return null;
      }
      int[] idx = new int[ columns.length ];
      for ( int i = 0; i < columns.length; i++ ) {
        idx[ i ] = -1;
        for ( int c = 0; c < t.getColumnCount(); c++ ) {
          if ( columns[ i ].equals( t.getColumnName( c ) ) ) {
            idx[ i ] = c;
          }
        }
        if ( idx[ i ] < 0 ) {
          return null;
        }
      }
      java.util.List<Object[]> out = new java.util.ArrayList<>();
      for ( int r = 0; r < t.getRowCount(); r++ ) {
        Object[] row = new Object[ idx.length ];
        for ( int i = 0; i < idx.length; i++ ) {
          row[ i ] = t.getValueAt( r, idx[ i ] );
        }
        out.add( row );
      }
      return out;
    } catch ( Exception e ) {
      if ( LOG.isDebugEnabled() ) {
        LOG.debug( "Reading the report's rows failed", e );
      }
      return null;
    }
  }

  /** The query's columns (at most one row), asked on a thread the time limit can stop. */
  private static TableModel structure( MasterReport copy, CompoundDataFactory df, String query, int seconds, long timeoutMs ) throws Exception {
    return run( copy, df, query, seconds, timeoutMs, 0, null, ParameterDefaults.row( copy, new java.util.ArrayList<>() ) );
  }

  /** rows 0: the columns only (design-time structure); n: the first n rows of data. */
  /** keep: the only columns whose values are kept (review of #54: top/bottom needs the group and value columns); null keeps all. */
  /** parameters: the stored report's parameter defaults ({@link ParameterDefaults}). */
  static TableModel run( MasterReport copy, CompoundDataFactory df, String query, int seconds, long timeoutMs, int rows, String[] keep,
                                 org.pentaho.reporting.engine.classic.core.DataRow parameters ) throws Exception {
    final boolean data = rows > 0;
    AtomicReference<DataFactory> running = new AtomicReference<>();
    Future<TableModel> f = start( () -> {
      DataFactory d = df.derive();
      // review of #57: SQL runs on read-only connections, rolled back when closed
      for ( DataFactory each : flatten( d ) ) {
        if ( each instanceof org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory ) {
          org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory sql =
            (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory) each;
          sql.setConnectionProvider( ReadOnlyConnections.wrap( sql.getConnectionProvider() ) );
        }
      }
      running.set( d );
      d.initialize( new DesignTimeDataFactoryContext( copy ) );
      try {
        // the Integer constructor is (timeout, limit); the int one is (limit, timeout)
        QueryDataRowWrapper params = new QueryDataRowWrapper( parameters, Integer.valueOf( seconds ), Integer.valueOf( Math.max( 1, rows ) ) );
        TableModel t = !data && d instanceof DataFactoryDesignTimeSupport
          ? ( (DataFactoryDesignTimeSupport) d ).queryDesignTimeStructure( query, params )
          : d.queryData( query, params );
        // the column names and types (and, for data, the first row)
        DefaultTableModel shape = new TypedColumns( t );
        java.util.Set<String> kept = keep == null ? null : java.util.Set.of( keep );
        for ( int r = 0; data && r < Math.min( rows, t.getRowCount() ); r++ ) {
          Object[] row = new Object[ t.getColumnCount() ];
          for ( int c = 0; c < row.length; c++ ) {
            row[ c ] = kept == null || kept.contains( t.getColumnName( c ) ) ? t.getValueAt( r, c ) : null;
          }
          shape.addRow( row );
        }
        if ( t instanceof CloseableTableModel ) {
          ( (CloseableTableModel) t ).close();
        }
        return shape;
      } finally {
        d.close();
      }
    } );
    try {
      return f.get( Math.min( timeoutMs, seconds * 1000L ), TimeUnit.MILLISECONDS );
    } catch ( TimeoutException e ) {
      // the engine's compound data source doesn't pass a cancel on to its data sources: cancel each one
      DataFactory d = running.get();
      for ( DataFactory each : flatten( d ) ) {
        try {
          each.cancelRunningQuery();
        } catch ( RuntimeException ignored ) {
          // best effort; the interrupt follows
        }
      }
      f.cancel( true );
      throw e;
    } catch ( java.util.concurrent.ExecutionException e ) {
      throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
    }
  }

  private static final class NoQuery extends Exception {
  }

  private static final class Skipped extends Exception {
  }

  /** RD-3.2: why a query isn't run (a script runs with it on the server), or null. */
  static String scripted( CompoundDataFactory usable, String query ) {
    for ( DataFactory df : flatten( usable ) ) {
      if ( java.util.List.of( df.getQueryNames() ).contains( query ) ) {
        return ConnectionRules.scriptReason( df, query );
      }
    }
    return null;
  }

  /** A table with the query's column names and types and no rows. */
  private static final class TypedColumns extends DefaultTableModel {
    private final Class<?>[] types;
    /** CWBA-432: what the data source calls its columns (a Metadata model's column names; their ids are the fields' names). */
    final java.util.Map<String, String> labels = new java.util.HashMap<>();

    TypedColumns( TableModel t ) {
      super( 0, t.getColumnCount() );
      String[] names = new String[ t.getColumnCount() ];
      types = new Class<?>[ t.getColumnCount() ];
      for ( int i = 0; i < names.length; i++ ) {
        names[ i ] = t.getColumnName( i );
        types[ i ] = t.getColumnClass( i );
        DataAttributes a = t instanceof MetaTableModel ? ( (MetaTableModel) t ).getColumnAttributes( i ) : null;
        for ( String domain : a == null ? new String[ 0 ] : new String[] { MetaAttributeNames.Formatting.NAMESPACE, PmdDataFactoryModule.META_DOMAIN } ) {
          Object label = a.getMetaAttribute( domain, domain.equals( PmdDataFactoryModule.META_DOMAIN ) ? "name" : MetaAttributeNames.Formatting.LABEL,
            String.class, new DefaultDataAttributeContext() );
          if ( label instanceof String && !( (String) label ).isBlank() ) {
            labels.putIfAbsent( names[ i ], (String) label );
          }
        }
      }
      setColumnIdentifiers( names );
    }

    @Override
    public Class<?> getColumnClass( int c ) {
      return types[ c ];
    }
  }

  static java.util.List<DataFactory> flatten( DataFactory df ) {
    return flatten( df, null );
  }

  /**
   * A report's data sources, each as the web designer runs it. RD-13.1: with the report they belong to, a PDI source of
   * transformation files becomes the copy that applies the transformation policy and the versions approved in the
   * report; without one, it stays as it is (not run).
   */
  static java.util.List<DataFactory> flatten( DataFactory df, org.pentaho.reporting.engine.classic.core.AbstractReportDefinition owner ) {
    java.util.List<DataFactory> out = new java.util.ArrayList<>();
    if ( df instanceof CompoundDataFactory ) {
      CompoundDataFactory c = (CompoundDataFactory) df;
      for ( int i = 0; i < c.size(); i++ ) {
        out.addAll( flatten( c.getReference( i ), owner ) );
      }
    } else if ( owner != null && KettleSources.handles( df ) ) {
      DataFactory checked = KettleSources.checked( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) df, owner );
      out.add( checked != null ? checked : df );
    } else if ( df != null ) {
      // RD-13.2: an XML data source reads its file only through the checks; RD-13.3: so do sequence and CDA sources
      out.add( CdaSources.checked( SequenceSources.checked( XmlSources.checked( df ) ) ) );
    }
    return out;
  }

  private static String text( Object o ) {
    return o == null ? null : String.valueOf( o );
  }

  /** The engine's schema definitions and parameter values (its design-time model's helpers; it isn't asked to query). */
  private static final class Schema extends DesignTimeDataSchemaModel {
    private Schema( MasterReport r ) {
      super( r );
    }

    org.pentaho.reporting.engine.classic.core.ParameterDataRow parameterRow() {
      return computeParameterData();
    }

    org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry[] parameterEntries() {
      return computeParameterDefinitionEntries();
    }
  }
}
