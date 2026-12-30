/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.IPhysicalModel;
import org.pentaho.metadata.model.SqlDataSource;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.util.XmiParser;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.ClassicEngineInfo;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.MemoryDocumentBundle;
import com.crosswalkdata.studio.reporting.meta.MetadataResource;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/**
 * A Studio report as a Pentaho Report Designer bundle (.prpt) that opens and previews in Report Designer
 * as well as running on the server (CWBA-91).
 *
 * <p>The server resolves a PMD data source by its domain id from the metadata repository and ignores the
 * data source's {@code xmi-file}; Report Designer instead loads that file, relative to the report. So when
 * every connection of the domain is a JNDI name (no host, user or password in the metadata), the domain's
 * XMI is embedded in the bundle at {@link #XMI_DIR}{@code <domain>.xmi} and {@code xmi-file} points to it.
 * Report Designer then resolves the JNDI name with its own simple-jndi setup (e.g. SampleData). A domain
 * with any non-JNDI connection is not embedded, so no connection details leave the server.</p>
 */
public class PrptExporter {
  static final String XMI_DIR = "metadata/";

  /** Result: the bundle bytes, and whether the domain's metadata was embedded for Report Designer. */
  public static final class Bundle {
    public final byte[] bytes;
    public final boolean metadataEmbedded;
    public final String note;

    Bundle( byte[] bytes, boolean metadataEmbedded, String note ) {
      this.bytes = bytes;
      this.metadataEmbedded = metadataEmbedded;
      this.note = note;
    }
  }

  private final ReportCompiler compiler;
  private final MetadataResource metadata;

  public PrptExporter() {
    this( new ReportCompiler(), new MetadataResource() );
  }

  PrptExporter( ReportCompiler compiler, MetadataResource metadata ) {
    this.compiler = compiler;
    this.metadata = metadata;
  }

  public Bundle export( JsonNode file ) throws Exception {
    return export( file, Collections.emptyMap() );
  }

  public Bundle export( JsonNode file, Map<String, java.util.List<String>> params ) throws Exception {
    if ( com.crosswalkdata.studio.reporting.sources.SourceQuery.has( file ) ) {
      return exportSource( file, params );
    }
    JsonNode query = file.path( "exec" ).path( "query" );
    String domainId = Json.required( query, "domain" );
    Domain domain = metadata.readableDomain( domainId, Json.required( query, "model" ) );
    // CWBA-518: headings that are the model's names follow the reader's language. Only the compiled report gets the
    // marks worked out for a report saved before; the settings kept in the file stay as the author saved them.
    JsonNode marked = ModelHeadings.mark( file, domain.findLogicalModel( Json.required( query, "model" ) ) );
    MasterReport report = compiler.compile( marked, params );
    return exportMetadata( file, report, domainId, domain );
  }

  private Bundle exportSource( JsonNode file, Map<String, java.util.List<String>> params ) throws Exception {
    MasterReport report = compiler.compile( file, params );
    // CWBA-104: the query's own data source (JNDI connection or Mondrian catalog), no metadata to embed
    report.setDataFactory( com.crosswalkdata.studio.reporting.sources.SourceQuery.forExport( report.getDataFactory() ) );
    return new Bundle( write( report, null, null, kept( file ) ), false, note( null, file ) );
  }

  private Bundle exportMetadata( JsonNode file, MasterReport report, String domainId, Domain domain ) throws Exception {
    JsonNode query = file.path( "exec" ).path( "query" );
    String reason = jndiOnly( domain );
    String xmi = null;
    PmdDataFactory df = (PmdDataFactory) report.getDataFactory();
    // CWBA-714: the copy's stock data source keeps an aggregation only if the model lists it for the field. Report
    // Designer reads the embedded metadata, which gets them listed; Pentaho's viewer and scheduler read the server's.
    java.util.List<String[]> used = StudioPmdDataFactory.aggregations( df );
    java.util.List<String> unlisted = unlisted( domain, file );
    if ( reason == null ) {
      xmi = new XmiParser().generateXmi( domain );
      String listed = StudioPmdDataFactory.withAggregations( xmi, Json.required( query, "model" ), used );
      xmi = listed == null ? xmi : listed;
      df.setXmiFile( xmiPath( domainId ) );
    }
    String first = reason == null ? null : "Report Designer will ask for the metadata: " + reason + ".";
    String why = unlistedNote( unlisted, reason == null );
    if ( why != null ) {
      first = first == null ? why : first + " " + why;
    }
    return new Bundle( write( report, xmi == null ? null : xmiPath( domainId ), xmi, kept( file ) ), xmi != null,
      note( first, file ) );
  }

  /**
   * What the user should know about the copy: the given note, then what a .prpt does differently from Studio.
   * Null when there is nothing to say.
   */
  static String note( String first, JsonNode file ) {
    java.util.List<String> notes = new java.util.ArrayList<>();
    if ( first != null ) {
      notes.add( first );
    }
    if ( "sql".equals( Json.text( file.path( "source" ), "type", "" ) ) ) {
      // CWBA-104 review: Studio runs the query read-only with a row limit and timeout; the copy's data source is the plain
      // JNDI connection, as in any .prpt
      notes.add( "The copy queries the connection directly: Pentaho's own viewer and scheduler run it without Studio's "
        + "read-only setting, row limit and timeout, so the connection's database account must be read-only." );
    }
    if ( ConditionalFormats.hasRank( file ) ) {
      // Studio recompiles the report on every run and schedule; the copy keeps today's cut-offs
      notes.add( "Top/bottom formatting keeps the cut-offs from today's data: in Report Designer or a Pentaho schedule "
        + "it won't follow newer data. Save the copy again after the data changes." );
    }
    return notes.isEmpty() ? null : String.join( " ", notes );
  }

  /** Bundle-relative path of the embedded XMI. */
  static String xmiPath( String domainId ) {
    String base = domainId.replaceAll( "\\.xmi$", "" ).replaceAll( "[^A-Za-z0-9._-]", "_" );
    return XMI_DIR + ( base.isEmpty() ? "domain" : base ) + ".xmi";
  }

  /** Null when every physical connection is a JNDI name; otherwise why the XMI is not embedded. */
  private static final Map<String, String> AGGREGATION_NAMES = Map.of( "SUM", "total", "AVERAGE", "average", "COUNT", "count",
    "COUNT_DISTINCT", "distinct count", "MINIMUM", "minimum", "MAXIMUM", "maximum", "NONE", "not added up" );

  /**
   * The report's columns whose aggregation the model doesn't list for the field (CWBA-714), as "Countries (distinct
   * count)": a .prpt copy shows them as the model defines them when Pentaho's viewer or scheduler runs it.
   */
  static java.util.List<String> unlisted( Domain domain, JsonNode file ) {
    JsonNode query = file.path( "exec" ).path( "query" );
    org.pentaho.metadata.model.LogicalModel model = domain.findLogicalModel( Json.text( query, "model", "" ) );
    java.util.Set<String> out = new java.util.LinkedHashSet<>();
    if ( model == null ) {
      return new java.util.ArrayList<>();
    }
    java.util.List<JsonNode> asked = new java.util.ArrayList<>();
    query.path( "columns" ).forEach( asked::add );
    query.path( "sorts" ).forEach( asked::add );
    for ( JsonNode q : asked ) {
      String agg = Json.text( q, "aggregation", "NONE" ).toUpperCase( java.util.Locale.ROOT );
      org.pentaho.metadata.model.LogicalColumn c = model.findLogicalColumnInCategories( Json.text( q, "column", "" ) );
      org.pentaho.metadata.model.concept.types.AggregationType a;
      try {
        a = org.pentaho.metadata.model.concept.types.AggregationType.valueOf( agg );
      } catch ( IllegalArgumentException e ) {
        continue;
      }
      if ( c != null && !StudioPmdDataFactory.listed( c, a ) ) {
        out.add( caption( file, Json.text( q, "column", "" ) ) + " (" + AGGREGATION_NAMES.getOrDefault( agg, agg.toLowerCase( java.util.Locale.ROOT ) ) + ")" );
      }
    }
    return new java.util.ArrayList<>( out );
  }

  /** The column's or group's caption in the report, else the field id. */
  private static String caption( JsonNode file, String column ) {
    for ( String part : new String[] { "columns", "groups" } ) {
      for ( JsonNode c : file.path( part ) ) {
        if ( column.equals( Json.text( c, "column", "" ) ) && !Json.text( c, "caption", "" ).isBlank() ) {
          return Json.text( c, "caption", "" );
        }
      }
    }
    return column;
  }

  /** The note on {@link #unlisted} columns, or null when there are none. */
  static String unlistedNote( java.util.List<String> columns, boolean embedded ) {
    if ( columns.isEmpty() ) {
      return null;
    }
    return "The data model doesn't add up " + String.join( ", ", columns ) + " this way. When Pentaho's report viewer or "
      + "scheduler runs the copy, those columns show the values as the model defines them"
      + ( embedded ? " (Report Designer uses the copy's own metadata, where they add up as here)" : "" )
      + ". An administrator can allow these in the data model.";
  }

  /** {@link #unlistedNote} for a saved report, before a copy is made; null when there is nothing to say or it can't be told. */
  public String modelNote( JsonNode file ) {
    try {
      if ( com.crosswalkdata.studio.reporting.sources.SourceQuery.has( file ) ) {
        return null;
      }
      JsonNode query = file.path( "exec" ).path( "query" );
      Domain domain = metadata.readableDomain( Json.required( query, "domain" ), Json.required( query, "model" ) );
      return unlistedNote( unlisted( domain, file ), jndiOnly( domain ) == null );
    } catch ( Exception e ) {
      return null;
    }
  }

  static String jndiOnly( Domain domain ) {
    for ( IPhysicalModel pm : domain.getPhysicalModels() ) {
      if ( !( pm instanceof SqlPhysicalModel ) ) {
        return "its model uses a " + pm.getClass().getSimpleName() + " source";
      }
      SqlDataSource ds = ( (SqlPhysicalModel) pm ).getDatasource();
      if ( ds == null || ds.getType() != SqlDataSource.DataSourceType.JNDI ) {
        return "its connection " + ( ds == null ? "" : "'" + ds.getDatabaseName() + "' " ) + "is not a JNDI data source";
      }
    }
    return null;
  }

  /**
   * Report Designer refuses a bundle whose {@code prpt-spec.version} is newer than itself ("created with
   * Pentaho Reporting 11.1 but you are trying to run it with 11.0"), and the engine stamps its own release.
   * Studio reports only use long-established elements, so the bundle is stamped {@code <major>.0.0} of the
   * running engine: any Report Designer of the same major version opens it.
   */
  static void stampSpecVersion( MemoryDocumentBundle bundle ) {
    int major = specMajor( ClassicEngineInfo.getInstance().getReleaseMajor() );
    if ( major <= 0 ) {
      return; // development build: keep what the writer stamped
    }
    String ns = ClassicEngineBoot.METADATA_NAMESPACE;
    bundle.getWriteableDocumentMetaData().setBundleAttribute( ns, "prpt-spec.version.major", major );
    bundle.getWriteableDocumentMetaData().setBundleAttribute( ns, "prpt-spec.version.minor", 0 );
    bundle.getWriteableDocumentMetaData().setBundleAttribute( ns, "prpt-spec.version.patch", 0 );
  }

  static int specMajor( String releaseMajor ) {
    try {
      return Integer.parseInt( releaseMajor );
    } catch ( NumberFormatException e ) {
      return -1;
    }
  }

  /** The report's bundle, plus the XMI entry when given, as .prpt (zip) bytes. */
  static byte[] write( MasterReport report, String xmiPath, String xmi ) throws Exception {
    return write( report, xmiPath, xmi, null );
  }

  /** The Quick settings to keep in the .prpt: the report's own when the administrator turned that on (CWBA-384). */
  private static JsonNode kept( JsonNode file ) {
    return com.crosswalkdata.studio.reporting.designer.QuickSettings.enabled() ? file : null;
  }

  /** @param quick the Quick report to keep in the .prpt, or null */
  static byte[] write( MasterReport report, String xmiPath, String xmi, JsonNode quick ) throws Exception {
    if ( quick != null ) {
      QuickIds.mark( report, quick );
    }
    StudioPmdDataFactory.forBundle( report );
    MemoryDocumentBundle bundle = new MemoryDocumentBundle();
    new BundleWriter().writeReport( bundle, report );
    stampSpecVersion( bundle );
    if ( xmi != null ) {
      try ( OutputStream os = bundle.createEntry( xmiPath, "text/xml" ) ) {
        os.write( xmi.getBytes( StandardCharsets.UTF_8 ) );
      }
      // CWBA-545: kept when Report Designer or the web designer saves the file again (their writer drops the rest)
      bundle.getWriteableDocumentMetaData().setEntryAttribute( xmiPath, BundleUtilities.STICKY_FLAG, "true" );
    }
    if ( quick != null ) {
      com.crosswalkdata.studio.reporting.designer.QuickSettings.add( bundle, quick );
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleUtilities.writeAsZip( out, bundle );
    return out.toByteArray();
  }
}
