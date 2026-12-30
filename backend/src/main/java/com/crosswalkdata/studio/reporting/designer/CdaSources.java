/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactoryContext;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryBackend;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.HttpQueryBackend;

import javax.swing.table.TableModel;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The CDA data source (RD-13.3, CWBA-276): queries of a CDA file in the repository, run by the server's own CDA plugin
 * as the signed-in user, as {"cda": {"path": "/public/sales.cda", "remote": false, "queries": {name: {"id":
 * dataAccessId, "parameters": [{"field": report field, "name": CDA parameter}]}}}}.
 * <ul>
 * <li>Only the server's own CDA plugin is called. A source that names another server (a base address, an address
 * field, a user name or password) is kept as it is and is read-only; it is never run here.</li>
 * <li>The file is an absolute repository path of a {@code .cda} file, without {@code ..}, empty parts or web
 * addresses.</li>
 * <li>The web designer runs a CDA source only as {@link Checked}, which uses the server's local CDA backend and
 * refuses a source that names another server.</li>
 * </ul>
 */
final class CdaSources {
  static final String TYPE = CdaDataFactory.class.getName();
  static final String LOCAL_BACKEND = "org.pentaho.reporting.platform.plugin.connection.CdaPluginLocalQueryBackend";
  static final String REMOTE = "This CDA data source calls another server, which the web designer doesn't do; edit it in Report Designer";
  static final Pattern ID = Pattern.compile( "[A-Za-z0-9_.\\-]{1,100}" );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  /** The server's local CDA backend class, or null when there is none; replaceable in tests. */
  static Supplier<Class<?>> localBackend = () -> {
    try {
      return Class.forName( LOCAL_BACKEND, false, CdaSources.class.getClassLoader() );
    } catch ( ClassNotFoundException | LinkageError e ) {
      return null;
    }
  };

  private CdaSources() {
  }

  static boolean handles( Object df ) {
    return df instanceof CdaDataFactory;
  }

  /** Whether a CDA source names another server, or isn't a local call. */
  static boolean remote( CdaDataFactory df ) {
    return !df.isUseLocalCall() || set( df.getBaseUrl() ) || set( df.getBaseUrlField() ) || set( df.getUsername() ) || set( df.getPassword() );
  }

  private static boolean set( String s ) {
    return s != null && !s.isEmpty();
  }

  static ObjectNode read( CdaDataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "path", path( df ) );
    n.put( "remote", remote( df ) );
    ObjectNode qs = n.putObject( "queries" );
    for ( String q : df.getQueryNames() ) {
      CdaQueryEntry e = df.getQueryEntry( q );
      ObjectNode o = qs.putObject( q ).put( "id", e == null ? "" : e.getId() );
      ArrayNode ps = o.putArray( "parameters" );
      if ( e != null && e.getParameters() != null ) {
        for ( ParameterMapping m : e.getParameters() ) {
          ps.addObject().put( "field", m.getName() ).put( "name", m.getAlias() );
        }
      }
    }
    return n;
  }

  /** The file a source reads: its path, or (older reports) solution, path and file joined. */
  static String path( CdaDataFactory df ) {
    if ( df.isSugarMode() || !set( df.getFile() ) ) {
      return df.getPath();
    }
    StringBuilder b = new StringBuilder();
    for ( String p : new String[] { df.getSolution(), df.getPath(), df.getFile() } ) {
      if ( set( p ) ) {
        if ( b.length() == 0 || b.charAt( b.length() - 1 ) != '/' ) {
          b.append( '/' );
        }
        b.append( p.startsWith( "/" ) ? p.substring( 1 ) : p );
      }
    }
    return b.toString();
  }

  /** A new CDA data source from the editor: a local call on a repository file. */
  static CdaDataFactory create( String id, JsonNode a ) {
    SqlSources.mayWrite( id + ": new CDA data source" );
    CdaDataFactory df = new CdaDataFactory();
    df.setUseLocalCall( true );
    df.setSugarMode( true );
    JsonNode names = a.path( "queries" );
    if ( !names.isArray() || names.isEmpty() || names.size() > 100 ) {
      throw new DocumentApplier.Refused( id + ": a CDA data source has 1 to 100 queries" );
    }
    for ( JsonNode q : names ) {
      ReportData.name( q.asText(), id + ": CDA" );
      df.setQueryEntry( q.asText(), new CdaQueryEntry( q.asText(), "" ) );
    }
    JsonNode cda = a.path( "cda" );
    if ( cda.path( "remote" ).asBoolean( false ) ) {
      throw new DocumentApplier.Refused( id + ": " + REMOTE );
    }
    apply( id, df, F.objectNode(), cda );
    if ( !set( df.getPath() ) ) {
      throw new DocumentApplier.Refused( id + ": a CDA data source needs its file" );
    }
    return df;
  }

  /** Applies the file and the queries' CDA ids and parameters that changed. */
  static int apply( String id, CdaDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() || after.equals( before ) ) {
      return 0;
    }
    if ( remote( df ) ) {
      throw new DocumentApplier.Refused( id + ": " + REMOTE );
    }
    SqlSources.mayWrite( id + ": CDA data source" );
    int changes = 0;
    JsonNode path = after.get( "path" );
    if ( path != null && !path.equals( before.get( "path" ) ) ) {
      String p = path.isTextual() ? path.asText().trim() : "";
      String why = pathReason( p );
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + why );
      }
      df.setSugarMode( true );
      df.setSolution( null );
      df.setFile( null );
      df.setPath( p );
      changes++;
    }
    JsonNode qs = after.path( "queries" );
    for ( Iterator<String> it = qs.fieldNames(); it.hasNext(); ) {
      String q = it.next();
      if ( df.getQueryEntry( q ) == null ) {
        throw new DocumentApplier.Refused( id + ": the CDA data source has no query " + q );
      }
      JsonNode a = qs.get( q );
      if ( a.equals( before.path( "queries" ).path( q ) ) ) {
        continue;
      }
      df.setQueryEntry( q, entry( id + ": " + q, q, a ) );
      changes++;
    }
    return changes;
  }

  private static CdaQueryEntry entry( String where, String q, JsonNode a ) {
    String cdaId = a.path( "id" ).asText( "" ).trim();
    if ( !ID.matcher( cdaId ).matches() ) {
      throw new DocumentApplier.Refused( where + ": the CDA query id is 1 to 100 letters, digits, _ . or -" );
    }
    CdaQueryEntry e = new CdaQueryEntry( q, cdaId );
    List<ParameterMapping> ps = new ArrayList<>();
    JsonNode params = a.path( "parameters" );
    if ( params.size() > 50 ) {
      throw new DocumentApplier.Refused( where + ": at most 50 parameters" );
    }
    for ( JsonNode p : params ) {
      String field = p.path( "field" ).asText( "" ).trim();
      String name = p.path( "name" ).asText( "" ).trim();
      ReportData.name( field, where + ": a parameter's field" );
      if ( !ID.matcher( name ).matches() ) {
        throw new DocumentApplier.Refused( where + ": a CDA parameter name is 1 to 100 letters, digits, _ . or -" );
      }
      ps.add( new ParameterMapping( field, name ) );
    }
    e.setParameters( ps.toArray( new ParameterMapping[ 0 ] ) );
    return e;
  }

  /** Why a CDA file path isn't one the web designer keeps, or null. */
  static String pathReason( String p ) {
    if ( p == null || p.isEmpty() ) {
      return "a CDA data source needs its file";
    }
    if ( p.length() > 1000 || p.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) ) {
      return "the file's path is at most 1,000 characters, without control characters";
    }
    if ( !p.startsWith( "/" ) || p.startsWith( "//" ) || p.contains( ":" ) || p.contains( "\\" ) ) {
      return "the CDA file is a repository file, such as /public/sales/orders.cda";
    }
    for ( String part : p.substring( 1 ).split( "/", -1 ) ) {
      if ( part.isEmpty() || part.equals( "." ) || part.equals( ".." ) ) {
        return "the file's path has an empty part, . or ..";
      }
    }
    if ( !p.toLowerCase( java.util.Locale.ROOT ).endsWith( ".cda" ) ) {
      return "the CDA data source reads .cda files";
    }
    return null;
  }

  /** The copy the web designer runs, or the source itself when it isn't a CDA source. */
  static DataFactory checked( DataFactory df ) {
    if ( !handles( df ) || df instanceof Checked ) {
      return df;
    }
    CdaDataFactory s = (CdaDataFactory) df;
    Checked c = new Checked();
    c.setUseLocalCall( s.isUseLocalCall() );
    c.setSugarMode( s.isSugarMode() );
    c.setBaseUrl( s.getBaseUrl() );
    c.setBaseUrlField( s.getBaseUrlField() );
    c.setUsername( s.getUsername() );
    c.setPassword( s.getPassword() );
    c.setSolution( s.getSolution() );
    c.setPath( s.getPath() );
    c.setFile( s.getFile() );
    for ( String q : s.getQueryNames() ) {
      c.setQueryEntry( q, s.getQueryEntry( q ) );
    }
    return c;
  }

  /** A CDA source that calls only the server's own CDA plugin, on a repository .cda file. */
  static final class Checked extends CdaDataFactory {
    private static final long serialVersionUID = 1L;

    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TYPE );
    }

    /** The reason this source isn't run, or null. */
    String refusal() {
      if ( remote( this ) ) {
        return REMOTE;
      }
      String why = pathReason( path( this ) );
      return why == null ? null : "The CDA data source isn't run: " + why;
    }

    @Override
    public void initialize( DataFactoryContext context ) throws ReportDataFactoryException {
      String why = refusal();
      if ( why != null ) {
        throw new ReportDataFactoryException( why );
      }
      Class<?> local = localBackend.get();
      if ( local == null || !CdaQueryBackend.class.isAssignableFrom( local ) || HttpQueryBackend.class.isAssignableFrom( local ) ) {
        throw new ReportDataFactoryException( "This server has no CDA plugin backend; the CDA data source isn't run" );
      }
      try {
        setBackend( (CdaQueryBackend) local.getDeclaredConstructor().newInstance() );
      } catch ( ReflectiveOperationException e ) {
        throw new ReportDataFactoryException( "This server's CDA backend couldn't be started", e );
      }
      super.initialize( context );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      String why = refusal();
      if ( why != null ) {
        throw new ReportDataFactoryException( why );
      }
      return super.queryData( query, parameters );
    }
  }
}
