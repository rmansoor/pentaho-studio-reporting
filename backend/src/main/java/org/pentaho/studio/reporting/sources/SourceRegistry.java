package org.pentaho.studio.reporting.sources;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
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
  public static final String PATH = "/etc/studio-reporting/sources.json";
  public static final List<String> TYPES = List.of( "sql", "olap" );

  /** The allow-list (empty when none was saved). */
  public JsonNode read() {
    try {
      return SecurityHelper.getInstance().runAsSystem( () -> {
        IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
        RepositoryFile f = repo == null ? null : repo.getFile( PATH );
        if ( f == null ) {
          return empty();
        }
        try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
          return normalize( Json.parse( new String( in.readAllBytes(), StandardCharsets.UTF_8 ) ) );
        }
      } );
    } catch ( Exception e ) {
      throw new IllegalStateException( "Could not read the data source allow-list", e );
    }
  }

  /** Saves the allow-list (the caller has checked the user is an administrator). */
  public void write( JsonNode list ) {
    JsonNode clean = normalize( list );
    byte[] bytes = clean.toString().getBytes( StandardCharsets.UTF_8 );
    try {
      SecurityHelper.getInstance().runAsSystem( () -> {
        IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class );
        RepositoryFile folder = repo.getFile( "/etc/studio-reporting" );
        if ( folder == null ) {
          folder = repo.createFolder( repo.getFile( "/etc" ).getId(),
            new RepositoryFile.Builder( "studio-reporting" ).folder( true ).hidden( true ).build(), "CWBA-104 report data sources" );
        }
        SimpleRepositoryFileData data = new SimpleRepositoryFileData( new ByteArrayInputStream( bytes ), "UTF-8", "application/json" );
        RepositoryFile f = repo.getFile( PATH );
        if ( f == null ) {
          repo.createFile( folder.getId(), new RepositoryFile.Builder( "sources.json" ).hidden( true ).build(), data, "report data sources" );
        } else {
          repo.updateFile( f, data, "report data sources" );
        }
        return null;
      } );
    } catch ( Exception e ) {
      throw new IllegalStateException( "Could not save the data source allow-list", e );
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

  /** Only {type: [{name, label}]} survives; names must be plain. */
  static JsonNode normalize( JsonNode in ) {
    ObjectNode o = Json.MAPPER.createObjectNode();
    for ( String t : TYPES ) {
      ArrayNode a = o.putArray( t );
      List<String> seen = new ArrayList<>();
      for ( JsonNode s : in.path( t ) ) {
        String name = Json.text( s, "name", "" ).trim();
        if ( name.isEmpty() || name.length() > 200 || seen.contains( name ) ) {
          continue;
        }
        seen.add( name );
        a.addObject().put( "name", name ).put( "label", Json.text( s, "label", name ).trim() );
      }
    }
    return o;
  }
}
