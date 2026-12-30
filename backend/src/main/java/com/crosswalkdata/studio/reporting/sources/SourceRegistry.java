/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.studio.common.ApprovedSources;
import org.pentaho.studio.util.Json;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The allow-list of report data sources (CWBA-104): JNDI connections for SQL and Mondrian catalogs for MDX that
 * authors may build reports on. Kept in the repository at {@value #PATH} (survives plugin redeploys), read and written
 * by the plugin as the system, changed only through the admin API:
 * <pre>{"sql": [{"name": "SampleData", "label": "Sample data"}], "olap": [{"name": "SteelWheels", "label": "Steel Wheels"}]}</pre>
 */
public class SourceRegistry {
  private static final org.apache.commons.logging.Log LOG = org.apache.commons.logging.LogFactory.getLog( SourceRegistry.class );
  /** Where the allow-list used to be kept (the repository); read once, to import it, then never trusted again. */
  public static final String PATH = "/etc/studio-reporting/sources.json";
  public static final List<String> TYPES = List.of( "sql", "olap" );

  /**
   * The file that holds the allow-list (RD-3.6 review): on the server's file system, in
   * pentaho-solutions/system/studio-reporting-settings (outside the plugin's folder, so redeploys keep it). Not in the
   * repository: the repository's create and publish permissions give write access to all of /etc (its "magic" ACEs),
   * so any author could have replaced an allow-list kept there and approved a connection for themselves. Only the
   * administrators' API ({@link #write}) writes this file. Where it is comes from studio-common, as Studio Models
   * reads it too. Replaceable in tests.
   */
  static java.util.function.Supplier<java.nio.file.Path> file = org.pentaho.studio.common.ApprovedSources::file;
  /** The repository copy kept before RD-3.6, as {json, last author}, or null; replaceable in tests. */
  static java.util.function.Supplier<String[]> legacy = SourceRegistry::legacyCopy;
  /** Whether a user is an administrator (the server's administrator role); replaceable in tests. */
  static java.util.function.Predicate<String> administrator = SourceRegistry::isAdministrator;

  /**
   * Set when an allow-list in the repository wasn't imported (not known to be an administrator's); shown to
   * administrators in Report data sources until they save the list again. Logged once, at ERROR (the server logs
   * org.pentaho at ERROR only).
   */
  static volatile String ignoredLegacy;

  /** Why the earlier allow-list wasn't imported, for administrators, or null. */
  public static String ignoredLegacy() {
    return ignoredLegacy;
  }

  /**
   * CWBA-1283: one save at a time, and a read never sees half of one. Held by {@link SourcesResource} around a whole
   * conditional save (compare the version, then write), so two administrators can't overwrite each other.
   */
  static final Object LOCK = new Object();

  /**
   * CWBA-1283: the list's version as a strong HTTP entity tag (quoted SHA-256 of the list as stored and shown,
   * JDBC policy included). The content is the version: nothing else is stored.
   */
  public static String etag( JsonNode list ) {
    try {
      byte[] d = java.security.MessageDigest.getInstance( "SHA-256" ).digest( list.toString().getBytes( StandardCharsets.UTF_8 ) );
      return "\"" + java.util.HexFormat.of().formatHex( d ) + "\"";
    } catch ( java.security.NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }

  /** The allow-list (empty when none was saved). */
  public JsonNode read() {
    synchronized ( LOCK ) {
      return readNow();
    }
  }

  private JsonNode readNow() {
    java.nio.file.Path f = file.get();
    try {
      if ( java.nio.file.Files.exists( f ) ) {
        return current( normalize( Json.parse( java.nio.file.Files.readString( f, StandardCharsets.UTF_8 ) ) ) );
      }
      // the allow-list kept in the repository before RD-3.6: imported once, only if an administrator wrote it last
      String[] old = legacy.get();
      if ( old == null ) {
        return empty();
      }
      if ( old[ 1 ] == null || !administrator.test( old[ 1 ] ) ) {
        if ( ignoredLegacy == null ) {
          ignoredLegacy = "The approved connections and catalogs saved before this version (in " + PATH + ") weren't carried over: the"
            + " repository can't show that an administrator wrote them last. Choose them again and save.";
          LOG.error( ignoredLegacy );
        }
        return empty();
      }
      JsonNode list = normalize( Json.parse( old[ 0 ] ) );
      store( list );
      LOG.info( "The report data source allow-list was moved from " + PATH + " to " + f );
      return current( list );
    } catch ( java.io.IOException | RuntimeException e ) {
      throw new IllegalStateException( "Could not read the data source allow-list", e );
    }
  }

  /** Saves the allow-list (the caller has checked the user is an administrator). */
  public void write( JsonNode list ) {
    synchronized ( LOCK ) {
      writeNow( list );
    }
  }

  private void writeNow( JsonNode list ) {
    try {
      store( bind( normalize( list ) ) );
      ignoredLegacy = null;
    } catch ( java.io.IOException e ) {
      throw new IllegalStateException( "Could not save the data source allow-list", e );
    }
  }

  private static void store( JsonNode clean ) throws java.io.IOException {
    java.nio.file.Path f = file.get();
    java.nio.file.Files.createDirectories( f.getParent() );
    java.nio.file.Path tmp = java.nio.file.Files.createTempFile( f.getParent(), "sources", ".tmp" );
    java.nio.file.Files.writeString( tmp, clean.toString(), StandardCharsets.UTF_8 );
    java.nio.file.Files.move( tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE );
  }

  /** The repository copy and who changed it last (its newest version's author, else its creator), or null. */
  private static String[] legacyCopy() {
    try {
      return SecurityHelper.getInstance().runAsSystem( () -> {
        IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
        RepositoryFile f = repo == null ? null : repo.getFile( PATH );
        if ( f == null ) {
          return null;
        }
        String author = f.getCreatorId();
        try {
          List<org.pentaho.platform.api.repository2.unified.VersionSummary> versions = repo.getVersionSummaries( f.getId() );
          if ( versions != null && !versions.isEmpty() ) {
            author = versions.get( versions.size() - 1 ).getAuthor();
          }
        } catch ( RuntimeException e ) {
          // versioning off: the creator
        }
        try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
          return new String[] { new String( in.readAllBytes(), StandardCharsets.UTF_8 ), author };
        }
      } );
    } catch ( Exception e ) {
      return null;
    }
  }

  /**
   * CWBA-1295: each approved connection is tied to the connection it was approved for. Saving gives every connection
   * entry its connection's repository id ("" for a listed connection without one); an id a client sends is not
   * believed, and a connection the server doesn't have is left out. The rule is studio-common's (CWBA-1296), so every
   * Studio plugin applies the same one.
   */
  private static JsonNode bind( JsonNode list ) {
    java.util.Map<String, String> now = ApprovedSources.connections.get();
    if ( now == null ) {
      throw new IllegalStateException( "The server's connections can't be listed, so approved connections can't be saved" );
    }
    ObjectNode out = list.deepCopy();
    out.set( "sql", ApprovedSources.bind( list.path( "sql" ), now ) );
    return out;
  }

  /**
   * The connection entries that still count ({@link ApprovedSources#counts}): a connection with that name AND that id
   * exists now. Entries that no longer count are dropped from the file (logged at INFO), so the other Studio plugins
   * stop seeing them too. A list saved before CWBA-1295 has no ids: each name is tied once to the connection that has
   * it now, and names without a connection are dropped, so the list never grows. Without the server's connections
   * nothing counts, and nothing is dropped.
   */
  private static JsonNode current( JsonNode list ) throws java.io.IOException {
    java.util.Map<String, String> now = ApprovedSources.connections.get();
    ObjectNode out = list.deepCopy();
    if ( now == null ) {
      LOG.warn( "The server's connections can't be listed, so no connection counts as approved for reports" );
      out.putArray( "sql" );
      return out;
    }
    ApprovedSources.Current c = ApprovedSources.current( list.path( "sql" ), now );
    c.tied.forEach( n -> LOG.info( "Approved report connection \"" + n + "\" was tied to the connection that has that name now" ) );
    c.unknown.forEach( n -> LOG.info( "Approved report connection \"" + n + "\" was dropped: no connection has that name now" ) );
    c.stale.forEach( n -> LOG.info( "Approved report connection \"" + n + "\" was dropped: it was deleted or renamed" ) );
    out.set( "sql", c.entries );
    if ( c.changed() ) {
      store( out );
    }
    return out;
  }

  private static boolean isAdministrator( String user ) {
    try {
      String role = PentahoSystem.get( String.class, "singleTenantAdminAuthorityName", null );
      org.pentaho.platform.api.engine.IUserRoleListService roles =
        PentahoSystem.get( org.pentaho.platform.api.engine.IUserRoleListService.class );
      return role != null && roles != null && roles.getRolesForUser( null, user ).contains( role );
    } catch ( RuntimeException | LinkageError e ) {
      return false;
    }
  }

  /** Whether a source of this type and name is approved. */
  public boolean approved( String type, String name ) {
    for ( JsonNode s : read().path( type ) ) {
      if ( name.equals( Json.text( s, "name", "" ) ) ) {
        return true;
      }
    }
    return false;
  }

  public void requireApproved( String type, String name ) {
    if ( !TYPES.contains( type ) ) {
      throw new Json.BadRequest( "Unknown data source type " + type );
    }
    if ( name == null || !approved( type, name ) ) {
      throw new SecurityException( "The data source " + name + " is not approved for reports" );
    }
  }

  static JsonNode empty() {
    ObjectNode o = Json.MAPPER.createObjectNode();
    TYPES.forEach( o::putArray );
    return o;
  }

  /**
   * The embedded JDBC policy (CWBA-298), kept with the allow-list as {"jdbc": {"mode": "ALLOW_LIST" | "JNDI_ONLY",
   * "schemes": [...]}}; the default (nothing saved) is the allow-list of known schemes with the deny-lists on.
   */
  public JdbcPolicy jdbcPolicy() {
    return policy( read().path( "jdbc" ) );
  }

  static JdbcPolicy policy( JsonNode j ) {
    if ( !j.isObject() ) {
      return JdbcPolicy.defaults();
    }
    JdbcPolicy.Mode mode = "JNDI_ONLY".equals( Json.text( j, "mode", "" ) ) ? JdbcPolicy.Mode.JNDI_ONLY : JdbcPolicy.Mode.ALLOW_LIST;
    java.util.Set<String> schemes = new java.util.LinkedHashSet<>();
    j.path( "schemes" ).forEach( x -> {
      String sc = x.asText( "" ).trim().toLowerCase( java.util.Locale.ROOT );
      if ( JdbcPolicy.DRIVERS.containsKey( sc ) ) {
        schemes.add( sc ); // only schemes whose dangerous options are known can be allowed
      }
    } );
    return new JdbcPolicy( mode, j.has( "schemes" ) ? schemes : JdbcPolicy.DEFAULT_SCHEMES );
  }

  /** Only {type: [{name, label}]} and the JDBC policy survive; names must be plain. */
  static JsonNode normalize( JsonNode in ) {
    ObjectNode o = Json.MAPPER.createObjectNode();
    if ( in.path( "jdbc" ).isObject() ) {
      JdbcPolicy p = policy( in.get( "jdbc" ) );
      ObjectNode j = o.putObject( "jdbc" ).put( "mode", p.mode().name() );
      ArrayNode sc = j.putArray( "schemes" );
      new java.util.TreeSet<>( p.schemes() ).forEach( sc::add );
    }
    for ( String t : TYPES ) {
      ArrayNode a = o.putArray( t );
      List<String> seen = new ArrayList<>();
      for ( JsonNode s : in.path( t ) ) {
        String name = Json.text( s, "name", "" ).trim();
        if ( name.isEmpty() || name.length() > 200 || seen.contains( name ) ) {
          continue;
        }
        seen.add( name );
        ObjectNode e = a.addObject().put( "name", name ).put( "label", Json.text( s, "label", name ).trim() );
        if ( "sql".equals( t ) && s.path( "id" ).isTextual() ) {
          e.put( "id", s.get( "id" ).asText() ); // CWBA-1295: the connection it was approved for
        }
      }
    }
    return o;
  }
}
