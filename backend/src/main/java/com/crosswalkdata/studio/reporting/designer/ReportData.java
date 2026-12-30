/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;

import javax.swing.table.DefaultTableModel;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The data sources panel's edits (RD-3.1, CWBA-245): a report's active query, and the queries of its data sources
 * added (empty, for the query editors of RD-3.2 to RD-3.5 to fill), renamed (keeping the query's text and script)
 * and deleted, and data sources deleted. Only the types the web designer can run (the field list's allow-list) are
 * changed; scripting, PDI and other sources are kept exactly as they are, and a data source can't be added here (each
 * type's editor adds its own).
 *
 * <p>The document lists each data source as {id: "d0", class, queries: [names], renamed: {new: old}} (renamed is set
 * by the web designer when a query is renamed, so its text follows).
 */
final class ReportData {
  static final int MAX_NAME = 200;
  static final int MAX_QUERIES = 200;
  /** RD-13.3: a source whose table the caller hands over as a parameter; it has no queries of its own. */
  static final String EXTERNAL = org.pentaho.reporting.engine.classic.core.ExternalDataFactory.class.getName();

  private ReportData() {
  }

  /** Whether the queries of a data source type can be changed on the web. */
  static boolean editable( String className ) {
    return DesignerFields.QUERYABLE.contains( className ) || XmlSources.TYPE.equals( className ) || KettleSources.TYPE.equals( className )
      || SequenceSources.TYPE.equals( className ) || CdaSources.TYPE.equals( className ) || EXTERNAL.equals( className )
      || ScriptSources.TYPE.equals( className );
  }

  /** Whether this data source's queries can be changed on the web (RD-13.1: a PDI source of transformation files only). */
  static boolean editable( DataFactory d ) {
    return editable( d.getClass().getName() ) && ( !KettleSources.handles( d ) || KettleSources.filesOnly( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) d ) )
      && ( !SequenceSources.handles( d ) || SequenceSources.allKnown( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) d ) )
      && ( !CdaSources.handles( d ) || !CdaSources.remote( (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) d ) )
      && ( !ScriptSources.handles( d ) || ScriptSources.mayEdit() );
  }

  /** The report's own data sources (not copies) in the order the document lists them (d0, d1, …). */
  static List<DataFactory> sources( DataFactory df ) {
    List<DataFactory> out = new ArrayList<>();
    if ( df instanceof CompoundDataFactory ) {
      CompoundDataFactory c = (CompoundDataFactory) df;
      for ( int i = 0; i < c.size(); i++ ) {
        out.add( c.getReference( i ) ); // get(i) returns a derived copy; edits must reach the report's own
      }
    } else if ( df != null ) {
      out.add( df );
    }
    return out;
  }

  /** Applies data source and active query changes to a report; returns how many changed. */
  static int apply( AbstractReportDefinition report, String id, JsonNode before, JsonNode after ) {
    int changes = 0;
    JsonNode bs = before.path( "dataSources" );
    JsonNode as = after.path( "dataSources" );
    if ( !Objects.equals( bs, as ) ) {
      changes += sources( report, id, bs, as );
    }
    // RD-3.2: the report's row limit and query timeout (0: none), bounded
    for ( String[] k : new String[][] { { "queryLimit", "1000000" }, { "queryTimeout", "3600" } } ) {
      JsonNode a = after.get( k[ 0 ] );
      // compared with the report as it is now, see the query below
      if ( a == null || a.isIntegralNumber() && a.asLong() == ( k[ 0 ].equals( "queryLimit" ) ? report.getQueryLimit() : report.getQueryTimeout() ) ) {
        continue;
      }
      int max = Integer.parseInt( k[ 1 ] );
      // -1 and 0: none (the engine's default is -1)
      if ( !a.canConvertToInt() || a.asInt() < -1 || a.asInt() > max || ( a.isNumber() && !a.isIntegralNumber() ) ) {
        throw new DocumentApplier.Refused( id + ": " + ( k[ 0 ].equals( "queryLimit" ) ? "the row limit" : "the query timeout" ) + " is a whole number from 0 to " + max );
      }
      if ( k[ 0 ].equals( "queryLimit" ) ) {
        report.setQueryLimit( a.asInt() );
      } else {
        report.setQueryTimeout( a.asInt() );
      }
      changes++;
    }
    // The engine also keeps the query and the limits as attributes of the report, which are in the document and were just
    // applied. After a save the browser still has those of the file it opened, so they would put the old query back (CWBA-425).
    String bq = report.getQuery() == null || report.getQuery().isEmpty() ? null : report.getQuery();
    String aq = after.path( "query" ).isTextual() && !after.get( "query" ).asText().isEmpty() ? after.get( "query" ).asText() : null;
    if ( !Objects.equals( bq, aq ) ) {
      if ( aq != null ) {
        name( aq, id + ": the active query" );
        Set<String> known = queryNames( report );
        if ( !known.isEmpty() && !known.contains( aq ) ) {
          throw new DocumentApplier.Refused( id + ": the active query " + aq + " isn't a query of the report's data sources" );
        }
      }
      report.setQuery( aq );
      changes++;
    }
    return changes;
  }

  static Set<String> queryNames( AbstractReportDefinition report ) {
    Set<String> names = new LinkedHashSet<>();
    for ( DataFactory d : sources( report.getDataFactory() ) ) {
      names.addAll( List.of( d.getQueryNames() ) );
    }
    return names;
  }

  private static int sources( AbstractReportDefinition report, String id, JsonNode before, JsonNode after ) {
    List<DataFactory> stored = sources( report.getDataFactory() );
    if ( before.size() != stored.size() ) {
      throw new DocumentApplier.Refused( id + ": the report's data sources changed since it was opened" );
    }
    // every edited source must be a stored one (by id), in the stored order; none added
    List<DataFactory> kept = new ArrayList<>();
    int changes = 0;
    int next = 0;
    Set<String> seen = new LinkedHashSet<>();
    List<DataFactory> added = new ArrayList<>();
    boolean rebuilt = false;
    for ( JsonNode a : after ) {
      String sid = a.path( "id" ).asText( "" );
      // RD-3.2: a new SQL data source from the SQL editor, after the stored ones
      String cls = a.path( "class" ).asText();
      boolean sqlNew = SQLReportDataFactory.class.getName().equals( cls );
      boolean tableNew = TableDataFactory.class.getName().equals( cls );
      boolean xmlNew = XmlSources.TYPE.equals( cls );
      boolean pdiNew = KettleSources.TYPE.equals( cls );
      boolean seqNew = SequenceSources.TYPE.equals( cls );
      boolean cdaNew = CdaSources.TYPE.equals( cls );
      boolean extNew = EXTERNAL.equals( cls );
      boolean scriptNew = ScriptSources.TYPE.equals( cls );
      if ( sid.startsWith( DocumentApplier.NEW ) && ( seqNew || cdaNew || extNew || scriptNew ) ) {
        if ( added.size() >= 20 ) {
          throw new DocumentApplier.Refused( id + ": at most 20 data sources can be added at once" );
        }
        added.add( seqNew ? SequenceSources.create( id, a ) : cdaNew ? CdaSources.create( id, a ) : scriptNew ? ScriptSources.create( id, a ) : external( id, a ) );
        changes++;
        continue;
      }
      if ( sid.startsWith( DocumentApplier.NEW ) && ( sqlNew || tableNew || xmlNew || pdiNew || MqlSources.PMD.equals( cls ) || MdxSources.creates( cls ) ) ) {
        if ( added.size() >= 20 ) {
          throw new DocumentApplier.Refused( id + ": at most 20 data sources can be added at once" );
        }
        added.add( sqlNew ? SqlSources.create( report, id, a ) : tableNew ? TableSources.create( id, a ) : xmlNew ? XmlSources.create( id, a ) : pdiNew ? KettleSources.create( report, id, a )
          : MqlSources.PMD.equals( cls ) ? MqlSources.create( id, a ) : MdxSources.create( report, id, a ) );
        changes++;
        continue;
      }
      if ( !added.isEmpty() ) {
        throw new DocumentApplier.Refused( id + ": new data sources come after the report's own" );
      }
      int i = sid.startsWith( "d" ) ? index( sid.substring( 1 ) ) : -1;
      if ( i < 0 || i >= stored.size() || !seen.add( sid ) ) {
        throw new DocumentApplier.Refused( id + ": data sources can't be added in the data sources panel; each type's editor adds its own" );
      }
      if ( i < next ) {
        throw new DocumentApplier.Refused( id + ": data sources can't be reordered" );
      }
      for ( int gone = next; gone < i; gone++ ) {
        changes += deleted( id, stored.get( gone ) );
      }
      next = i + 1;
      DataFactory d = stored.get( i );
      // RD-3.4: an MDX source may change its mode (another Mondrian kind), which MdxSources makes
      boolean modeChange = MdxSources.handles( d ) && MdxSources.creates( a.path( "class" ).asText() ) && MdxSources.creates( d.getClass().getName() );
      if ( !Objects.equals( a.path( "class" ).asText(), d.getClass().getName() ) && !modeChange ) {
        throw new DocumentApplier.Refused( id + ": a data source can't change its type" );
      }
      // RD-13.1: only administrators change a PDI source
      if ( KettleSources.handles( d ) && !Objects.equals( before.get( i ), a ) ) {
        KettleSources.requireAdmin( id );
      }
      // RD-13.4: only administrators change a scriptable source, and only while scripting is allowed
      if ( ScriptSources.handles( d ) && !Objects.equals( before.get( i ), a ) ) {
        ScriptSources.require( id );
      }
      int renamed = queries( id, d, before.get( i ), a );
      changes += renamed;
      if ( KettleSources.handles( d ) ) {
        changes += KettleSources.apply( report, id, (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) d, before.get( i ).path( "pdi" ), a.path( "pdi" ), renamed > 0 );
      }
      if ( d instanceof SQLReportDataFactory ) {
        changes += SqlSources.apply( report, id, (SQLReportDataFactory) d, before.get( i ).path( "sql" ), a.path( "sql" ) );
      }
      if ( d instanceof org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory ) {
        changes += MqlSources.apply( report, id, (org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory) d,
          before.get( i ).path( "mql" ), a.path( "mql" ) );
      }
      if ( SequenceSources.handles( d ) ) {
        changes += SequenceSources.apply( id, (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) d,
          before.get( i ).path( "sequence" ), a.path( "sequence" ) );
      }
      if ( ScriptSources.handles( d ) ) {
        changes += ScriptSources.apply( id, (org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory) d,
          before.get( i ).path( "script" ), a.path( "script" ) );
      }
      if ( CdaSources.handles( d ) ) {
        changes += CdaSources.apply( id, (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) d, before.get( i ).path( "cda" ), a.path( "cda" ) );
      }
      if ( XmlSources.handles( d ) ) {
        changes += XmlSources.apply( id, (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory) d, before.get( i ).path( "xml" ), a.path( "xml" ) );
      }
      if ( TableSources.handles( d ) ) {
        changes += TableSources.apply( id, (TableDataFactory) d, before.get( i ).path( "table" ), a.path( "table" ) );
      }
      if ( MdxSources.handles( d ) ) {
        int[] n = { 0 };
        DataFactory replaced = MdxSources.apply( report, id, d, before.get( i ).path( "mdx" ), a.path( "mdx" ), n );
        changes += n[ 0 ];
        if ( replaced != d ) {
          d = replaced;
          rebuilt = true;
        }
      }
      kept.add( d );
    }
    for ( int gone = next; gone < stored.size(); gone++ ) {
      changes += deleted( id, stored.get( gone ) );
    }
    if ( kept.size() != stored.size() || !added.isEmpty() || rebuilt ) {
      CompoundDataFactory c = new CompoundDataFactory();
      for ( DataFactory d : kept ) {
        c.add( d );
      }
      for ( DataFactory d : added ) {
        c.add( d );
      }
      report.setDataFactory( c );
    }
    return changes;
  }

  /** RD-13.3: a new external data source (no queries; the caller hands over its table). */
  private static DataFactory external( String id, JsonNode a ) {
    if ( a.path( "queries" ).size() > 0 ) {
      throw new DocumentApplier.Refused( id + ": an external data source has no queries of its own" );
    }
    SqlSources.mayWrite( id + ": new external data source" );
    return new org.pentaho.reporting.engine.classic.core.ExternalDataFactory();
  }

  private static int deleted( String id, DataFactory d ) {
    if ( !editable( d ) ) {
      throw new DocumentApplier.Refused( id + ": a " + d.getClass().getSimpleName() + " data source is kept as it is; delete it in Report Designer" );
    }
    return 1;
  }

  private static int index( String s ) {
    try {
      return s.matches( "[0-9]{1,4}" ) ? Integer.parseInt( s ) : -1;
    } catch ( NumberFormatException e ) {
      return -1;
    }
  }

  /** Query names: not blank, at most 200 characters, no control characters. */
  static void name( String n, String where ) {
    if ( n.isBlank() || n.length() > MAX_NAME || n.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) ) {
      throw new DocumentApplier.Refused( where + ": a query name is 1 to " + MAX_NAME + " characters, without control characters" );
    }
  }

  private static int queries( String id, DataFactory d, JsonNode before, JsonNode after ) {
    List<String> was = names( before.path( "queries" ) );
    List<String> now = names( after.path( "queries" ) );
    if ( was.equals( now ) ) {
      return 0;
    }
    String type = d.getClass().getSimpleName();
    if ( !editable( d ) ) {
      throw new DocumentApplier.Refused( id + ": the queries of a " + type + " data source are kept as they are; edit them in Report Designer" );
    }
    if ( !was.equals( List.of( d.getQueryNames() ) ) ) {
      throw new DocumentApplier.Refused( id + ": the report's data sources changed since it was opened" );
    }
    if ( now.size() > MAX_QUERIES || new LinkedHashSet<>( now ).size() != now.size() ) {
      throw new DocumentApplier.Refused( id + ": a data source has at most " + MAX_QUERIES + " queries, each with its own name" );
    }
    JsonNode renamed = after.path( "renamed" );
    // the stored queries (text, script), read before anything changes
    List<Object[]> stored = new ArrayList<>();
    for ( String q : was ) {
      stored.add( read( d, q ) );
    }
    int changes = 0;
    Set<String> moved = new LinkedHashSet<>();
    for ( String q : now ) {
      if ( was.contains( q ) ) {
        continue;
      }
      name( q, id + ": " + type );
      String from = renamed.path( q ).isTextual() ? renamed.get( q ).asText() : null;
      if ( from != null && was.contains( from ) && !now.contains( from ) && moved.add( from ) ) {
        write( d, q, stored.get( was.indexOf( from ) ) );
      } else {
        write( d, q, null );
      }
      changes++;
    }
    for ( String q : was ) {
      if ( !now.contains( q ) ) {
        remove( d, q );
        changes++;
      }
    }
    return changes;
  }

  private static List<String> names( JsonNode a ) {
    List<String> out = new ArrayList<>();
    for ( JsonNode n : a ) {
      if ( !n.isTextual() ) {
        throw new DocumentApplier.Refused( "A query name must be text" );
      }
      out.add( n.asText() );
    }
    return out;
  }

  /** A query's text and script ({text, scriptLanguage, script}, or a table for a table data source). */
  private static Object[] read( DataFactory d, String q ) {
    if ( d instanceof TableDataFactory ) {
      return new Object[] { ( (TableDataFactory) d ).getTable( q ) };
    }
    if ( XmlSources.handles( d ) ) {
      return new Object[] { ( (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory) d ).getQuery( q ) };
    }
    if ( KettleSources.handles( d ) ) {
      return new Object[] { ( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) d ).getQuery( q ) };
    }
    if ( ScriptSources.handles( d ) ) {
      return new Object[] { ( (org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory) d ).getQuery( q ) };
    }
    if ( SequenceSources.handles( d ) ) {
      return new Object[] { ( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) d ).getSequence( q ) };
    }
    if ( CdaSources.handles( d ) ) {
      return new Object[] { ( (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) d ).getQueryEntry( q ) };
    }
    return new Object[] { call( d, "getQuery", q ), call( d, "getScriptingLanguage", q ), call( d, "getScript", q ) };
  }

  /** Writes a query (null: a new, empty one). */
  private static void write( DataFactory d, String q, Object[] v ) {
    if ( d instanceof TableDataFactory ) {
      ( (TableDataFactory) d ).addTable( q, v == null ? new DefaultTableModel() : (javax.swing.table.TableModel) v[ 0 ] );
      return;
    }
    if ( KettleSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) d ).setQuery( q, v == null ? KettleSources.placeholder()
        : (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleTransformationProducer) v[ 0 ] );
      return;
    }
    if ( ScriptSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory) d ).setQuery( q, v == null || v[ 0 ] == null ? "" : (String) v[ 0 ] );
      return;
    }
    if ( SequenceSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) d ).addSequence( q, v == null || v[ 0 ] == null
        ? SequenceSources.placeholder() : (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.Sequence) v[ 0 ] );
      return;
    }
    if ( CdaSources.handles( d ) ) {
      org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry was =
        v == null ? null : (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry) v[ 0 ];
      org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry e =
        new org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry( q, was == null ? "" : was.getId() );
      if ( was != null ) {
        e.setParameters( was.getParameters() );
      }
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) d ).setQueryEntry( q, e );
      return;
    }
    if ( XmlSources.handles( d ) ) {
      org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory.QueryDefinition was =
        v == null ? null : (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory.QueryDefinition) v[ 0 ];
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory) d ).setQuery( q, was == null ? "" : was.getXpathExpression(), was != null && was.isLegacyQuery() );
      return;
    }
    try {
      Method m = d.getClass().getMethod( "setQuery", String.class, String.class, String.class, String.class );
      m.invoke( d, q, v == null ? "" : v[ 0 ], v == null ? null : v[ 1 ], v == null ? null : v[ 2 ] );
    } catch ( ReflectiveOperationException e ) {
      throw new DocumentApplier.Refused( "The " + d.getClass().getSimpleName() + " data source's queries can't be changed" );
    }
  }

  static void remove( DataFactory d, String q ) {
    if ( d instanceof TableDataFactory ) {
      ( (TableDataFactory) d ).removeTable( q );
      return;
    }
    if ( KettleSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory) d ).setQuery( q, null );
      return;
    }
    if ( XmlSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory) d ).setQuery( q, null, false );
      return;
    }
    if ( ScriptSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory) d ).setQuery( q, null );
      return;
    }
    if ( SequenceSources.handles( d ) ) {
      SequenceSources.remove( (org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory) d, q );
      return;
    }
    if ( CdaSources.handles( d ) ) {
      ( (org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory) d ).setQueryEntry( q, null );
      return;
    }
    try {
      d.getClass().getMethod( "remove", String.class ).invoke( d, q );
    } catch ( ReflectiveOperationException e ) {
      throw new DocumentApplier.Refused( "The " + d.getClass().getSimpleName() + " data source's queries can't be changed" );
    }
  }

  private static Object call( DataFactory d, String method, String q ) {
    try {
      return d.getClass().getMethod( method, String.class ).invoke( d, q );
    } catch ( ReflectiveOperationException e ) {
      throw new DocumentApplier.Refused( "The " + d.getClass().getSimpleName() + " data source's queries can't be read" );
    }
  }
}
