package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractNamedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.CubeFileProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DataSourceProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DefaultCubeFileProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DenormalizedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.JndiDataSourceProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.LegacyBandedMDXDataFactory;
import org.pentaho.studio.reporting.sources.QueryGuard;
import org.pentaho.studio.util.Json;

import java.beans.BeanInfo;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * The Mondrian (MDX) editor's part of the document (RD-3.4, CWBA-248): an MDX data source's catalog, its mode
 * (banded, denormalized, or legacy banded), its queries' MDX and their scripts, as {"mdx": {"family": "mondrian" |
 * "olap4j", "mode", "catalog", "cubeFile", "jndi", "texts", "scripts", "globalScript"}}.
 * <ul>
 *   <li>The catalog is the Mondrian schema the platform publishes (the cube connection name). Older reports name
 *   only a design-time file (../steelwheels.mondrian.xml); its name stands for the catalog of that name
 *   (SteelWheels). A catalog is chosen from the ones an administrator approved (CWBA-104); its JNDI data source
 *   comes with it.</li>
 *   <li>Writing MDX needs the Write Report Queries permission and an approved catalog; the query guard (one SELECT,
 *   only Parameter("name", ...) for the report's parameters) applies to authors who aren't administrators.</li>
 *   <li>The mode switches a Mondrian source between its banded, denormalized and legacy kinds, keeping its
 *   connection, settings and queries. Scripts are shown, never changed.</li>
 * </ul>
 */
final class MdxSources {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final int MAX_TEXT = 20_000;
  static final Map<String, Class<? extends AbstractNamedMDXDataFactory>> MODES = Map.of(
    "banded", BandedMDXDataFactory.class, "denormalized", DenormalizedMDXDataFactory.class, "legacy", LegacyBandedMDXDataFactory.class );

  /** The catalogs approved for report queries (CWBA-104); replaceable in tests. */
  static java.util.function.Supplier<java.util.List<String>> approvedCatalogs = () -> {
    try {
      java.util.List<String> out = new java.util.ArrayList<>();
      new org.pentaho.studio.reporting.sources.SourceRegistry().read().path( "olap" ).forEach( c -> out.add( c.path( "name" ).asText() ) );
      return out;
    } catch ( RuntimeException e ) {
      return java.util.List.of();
    }
  };
  /** A catalog's JNDI data source (from the platform's Mondrian catalog), or null; replaceable in tests. */
  static Function<String, String> catalogJndi = name -> {
    try {
      org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService s = org.pentaho.platform.engine.core.system.PentahoSystem.get(
        org.pentaho.platform.plugin.action.mondrian.catalog.IMondrianCatalogService.class, org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
      org.pentaho.platform.plugin.action.mondrian.catalog.MondrianCatalog c = s == null ? null : s.getCatalog( name, org.pentaho.platform.engine.core.system.PentahoSessionHolder.getSession() );
      String info = c == null ? null : c.getDataSourceInfo();
      if ( info != null ) {
        for ( String part : info.split( ";" ) ) {
          String[] kv = part.split( "=", 2 );
          if ( kv.length == 2 && kv[ 0 ].trim().equalsIgnoreCase( "DataSource" ) ) {
            return kv[ 1 ].trim();
          }
        }
      }
      return null;
    } catch ( RuntimeException | LinkageError e ) {
      return null;
    }
  };

  private MdxSources() {
  }

  /** Whether a new source of this class is an MDX source the editor creates (Mondrian's three kinds). */
  static boolean creates( String className ) {
    return MODES.values().stream().anyMatch( c -> c.getName().equals( className ) );
  }

  static boolean handles( Object df ) {
    return df instanceof AbstractNamedMDXDataFactory
      || df != null && df.getClass().getName().startsWith( "org.pentaho.reporting.engine.classic.extensions.datasources.olap4j." )
      && df.getClass().getSimpleName().endsWith( "MDXDataFactory" );
  }

  static String mode( DataFactory df ) {
    String n = df.getClass().getSimpleName();
    return n.startsWith( "Denormalized" ) ? "denormalized" : n.startsWith( "Legacy" ) ? "legacy" : "banded";
  }

  /** The catalog a source stands for: its cube connection name, else its design-time file's name. */
  static String catalog( DataFactory df ) {
    if ( df instanceof AbstractMDXDataFactory ) {
      CubeFileProvider c = ( (AbstractMDXDataFactory) df ).getCubeFileProvider();
      String name = c == null ? null : c.getCubeConnectionName();
      if ( name != null && !name.isBlank() ) {
        return name;
      }
      String file = c == null ? null : c.getDesignTimeFile();
      if ( file == null || file.isBlank() ) {
        file = c instanceof DefaultCubeFileProvider ? ( (DefaultCubeFileProvider) c ).getMondrianCubeFile() : null;
      }
      if ( file != null && !file.isBlank() ) {
        String base = file.replace( '\\', '/' );
        base = base.substring( base.lastIndexOf( '/' ) + 1 );
        return base.replaceAll( "(?i)(\\.mondrian)?\\.xml$", "" );
      }
    }
    return null;
  }

  /** The approved catalog a name stands for (case-insensitive, as design-time file names are lower case), or null. */
  static String approved( String name ) {
    if ( name == null ) {
      return null;
    }
    java.util.List<String> list = approvedCatalogs.get();
    if ( list.contains( name ) ) {
      return name;
    }
    for ( String a : list ) {
      if ( a.equalsIgnoreCase( name ) ) {
        return a;
      }
    }
    return null;
  }

  static ObjectNode read( DataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "family", df instanceof AbstractNamedMDXDataFactory ? "mondrian" : "olap4j" );
    n.put( "mode", mode( df ) );
    n.put( "catalog", catalog( df ) );
    if ( df instanceof AbstractMDXDataFactory ) {
      AbstractMDXDataFactory m = (AbstractMDXDataFactory) df;
      CubeFileProvider c = m.getCubeFileProvider();
      n.put( "cubeFile", c == null ? null : c.getDesignTimeFile() != null ? c.getDesignTimeFile()
        : c instanceof DefaultCubeFileProvider ? ( (DefaultCubeFileProvider) c ).getMondrianCubeFile() : null );
      DataSourceProvider d = m.getDataSourceProvider();
      n.put( "jndi", jndiOf( d ) );
      n.put( "connection", d == null ? "other" : d instanceof JndiDataSourceProvider || d.getClass().getSimpleName().contains( "Pentaho" ) ? "jndi"
        : d.getClass().getSimpleName().startsWith( "Driver" ) ? "jdbc" : "other" );
    } else {
      n.put( "connection", "other" );
    }
    ObjectNode texts = n.putObject( "texts" );
    ObjectNode scripts = n.putObject( "scripts" );
    for ( String q : df.getQueryNames() ) {
      texts.put( q, (String) ConnectionRules.call( df, "getQuery", q ) );
      String script = (String) ConnectionRules.call( df, "getScript", q );
      if ( script != null && !script.isBlank() ) {
        String lang = (String) ConnectionRules.call( df, "getScriptingLanguage", q );
        scripts.put( q, lang == null ? "script" : lang );
      }
    }
    String global = (String) ConnectionRules.call( df, "getGlobalScript", null );
    String globalLang = (String) ConnectionRules.call( df, "getGlobalScriptLanguage", null );
    n.put( "globalScript", global == null || global.isBlank() ? null : globalLang == null ? "script" : globalLang );
    return n;
  }

  /**
   * Applies a stored MDX source's edits; returns the source to keep (a new one when its mode changed).
   */
  static DataFactory apply( AbstractReportDefinition report, String id, DataFactory df, JsonNode before, JsonNode after, int[] changes ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return df;
    }
    String where = id + ": MDX data source";
    scriptsUnchanged( where, df, before, after );
    if ( !Objects.equals( before.path( "family" ), after.path( "family" ) ) ) {
      throw new DocumentApplier.Refused( where + ": its kind (Mondrian or olap4j) isn't changed here" );
    }
    if ( !Objects.equals( before.path( "cubeFile" ), after.path( "cubeFile" ) ) || !Objects.equals( before.path( "jndi" ), after.path( "jndi" ) )
      || !Objects.equals( before.path( "connection" ), after.path( "connection" ) ) ) {
      throw new DocumentApplier.Refused( where + ": the connection follows the catalog; choose another catalog instead" );
    }
    // the mode: another Mondrian factory with the same settings and queries
    String mode = after.path( "mode" ).asText( mode( df ) );
    if ( !mode.equals( mode( df ) ) ) {
      if ( !( df instanceof AbstractNamedMDXDataFactory ) || !MODES.containsKey( mode ) ) {
        throw new DocumentApplier.Refused( where + ": the mode is banded, denormalized or legacy, for Mondrian sources" );
      }
      SqlSources.mayWrite( where );
      df = convert( (AbstractNamedMDXDataFactory) df, MODES.get( mode ) );
      changes[ 0 ]++;
    }
    // the catalog: an approved one, with its JNDI data source
    String bc = before.path( "catalog" ).asText( null );
    String ac = after.path( "catalog" ).asText( null );
    if ( !Objects.equals( bc, ac ) ) {
      if ( !( df instanceof AbstractMDXDataFactory ) ) {
        throw new DocumentApplier.Refused( where + ": an olap4j source's connection is edited in Report Designer" );
      }
      SqlSources.mayWrite( where );
      if ( ac == null || ac.isBlank() || ac.length() > 200 || approved( ac ) == null ) {
        throw new DocumentApplier.Refused( where + ": the catalog " + ac + " isn't approved for reports; an administrator approves catalogs" );
      }
      setCatalog( (AbstractMDXDataFactory) df, approved( ac ) );
      changes[ 0 ]++;
    }
    changes[ 0 ] += texts( report, where, df, after.path( "texts" ) );
    return df;
  }

  static DataFactory create( AbstractReportDefinition report, String id, JsonNode a ) {
    String where = id + ": new MDX data source";
    JsonNode mdx = a.path( "mdx" );
    if ( mdx.has( "globalScript" ) && !mdx.get( "globalScript" ).isNull() || mdx.path( "scripts" ).size() > 0 ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set on the web" );
    }
    SqlSources.mayWrite( where );
    Class<? extends AbstractNamedMDXDataFactory> type = MODES.get( mdx.path( "mode" ).asText( "banded" ) );
    if ( type == null || !type.getName().equals( a.path( "class" ).asText() ) ) {
      throw new DocumentApplier.Refused( where + ": the mode is banded, denormalized or legacy" );
    }
    String catalog = approved( mdx.path( "catalog" ).asText( null ) );
    if ( catalog == null ) {
      throw new DocumentApplier.Refused( where + ": choose an approved catalog" );
    }
    AbstractNamedMDXDataFactory df;
    try {
      df = type.getDeclaredConstructor().newInstance();
    } catch ( ReflectiveOperationException e ) {
      throw new DocumentApplier.Refused( where + ": couldn't be created" );
    }
    setCatalog( df, catalog );
    for ( JsonNode q : a.path( "queries" ) ) {
      ReportData.name( q.asText(), where );
      df.setQuery( q.asText(), "", null, null );
    }
    texts( report, where, df, mdx.path( "texts" ) );
    return df;
  }

  /** A Mondrian data source's JNDI name (the engine's provider, or the platform's), or null. */
  static String jndiOf( DataSourceProvider d ) {
    if ( d instanceof JndiDataSourceProvider ) {
      return ( (JndiDataSourceProvider) d ).getConnectionPath();
    }
    if ( d instanceof org.pentaho.reporting.platform.plugin.connection.PentahoMondrianDataSourceProvider ) {
      return DocumentWriter.dataSourceName( (org.pentaho.reporting.platform.plugin.connection.PentahoMondrianDataSourceProvider) d );
    }
    return null;
  }

  private static void setCatalog( AbstractMDXDataFactory df, String catalog ) {
    df.setCubeFileProvider( new DefaultCubeFileProvider( null, catalog ) );
    String jndi = catalogJndi.apply( catalog );
    if ( jndi != null && !jndi.isBlank() ) {
      df.setDataSourceProvider( new JndiDataSourceProvider( jndi ) );
    }
  }

  /** Another Mondrian factory kind with this one's settings (its bean properties) and queries. */
  static AbstractNamedMDXDataFactory convert( AbstractNamedMDXDataFactory from, Class<? extends AbstractNamedMDXDataFactory> to ) {
    try {
      AbstractNamedMDXDataFactory n = to.getDeclaredConstructor().newInstance();
      BeanInfo info = Introspector.getBeanInfo( AbstractMDXDataFactory.class );
      for ( PropertyDescriptor p : info.getPropertyDescriptors() ) {
        if ( p.getReadMethod() != null && p.getWriteMethod() != null ) {
          p.getWriteMethod().invoke( n, p.getReadMethod().invoke( from ) );
        }
      }
      n.setGlobalScript( from.getGlobalScript() );
      n.setGlobalScriptLanguage( from.getGlobalScriptLanguage() );
      for ( String q : from.getQueryNames() ) {
        n.setQuery( q, from.getQuery( q ), from.getScriptingLanguage( q ), from.getScript( q ) );
      }
      return n;
    } catch ( Exception e ) {
      throw new DocumentApplier.Refused( "The data source's mode couldn't be changed" );
    }
  }

  private static void scriptsUnchanged( String where, DataFactory df, JsonNode before, JsonNode after ) {
    if ( !Objects.equals( before.path( "globalScript" ), after.path( "globalScript" ) ) ) {
      throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
    }
    JsonNode as = after.path( "scripts" );
    for ( String q : df.getQueryNames() ) {
      String now = as.path( q ).isTextual() ? as.get( q ).asText() : null;
      String script = (String) ConnectionRules.call( df, "getScript", q );
      String lang = (String) ConnectionRules.call( df, "getScriptingLanguage", q );
      String had = script == null || script.isBlank() ? null : lang == null ? "script" : lang;
      if ( !Objects.equals( now, had ) ) {
        throw new DocumentApplier.Refused( where + ": scripts can't be set or changed on the web; edit them in Report Designer" );
      }
    }
  }

  private static int texts( AbstractReportDefinition report, String where, DataFactory df, JsonNode texts ) {
    int changes = 0;
    for ( String q : df.getQueryNames() ) {
      JsonNode t = texts.get( q );
      if ( t == null || !t.isTextual() || t.asText().equals( ConnectionRules.call( df, "getQuery", q ) ) ) {
        continue;
      }
      String text = t.asText();
      String why = writable( df, text, report );
      if ( why != null ) {
        throw new DocumentApplier.Refused( where + ": query " + q + ": " + why );
      }
      try {
        df.getClass().getMethod( "setQuery", String.class, String.class, String.class, String.class )
          .invoke( df, q, text, ConnectionRules.call( df, "getScriptingLanguage", q ), ConnectionRules.call( df, "getScript", q ) );
      } catch ( ReflectiveOperationException e ) {
        throw new DocumentApplier.Refused( where + ": the query couldn't be set" );
      }
      changes++;
    }
    return changes;
  }

  /** Why MDX written on the web may not be saved or run on this source, or null. */
  static String writable( DataFactory df, String text, AbstractReportDefinition report ) {
    if ( !Boolean.TRUE.equals( ConnectionRules.mayWriteQueries.get() ) ) {
      return "writing report queries needs the Write Report Queries permission";
    }
    if ( text.length() > MAX_TEXT ) {
      return "MDX is at most " + MAX_TEXT + " characters";
    }
    if ( !( df instanceof AbstractMDXDataFactory ) ) {
      return "an olap4j source's queries are edited in Report Designer";
    }
    String catalog = catalog( df );
    if ( approved( catalog ) == null ) {
      return "the catalog " + catalog + " isn't approved for report queries; an administrator approves catalogs";
    }
    if ( !Boolean.TRUE.equals( ConnectionRules.admin.get() ) && !text.isBlank() ) {
      Set<String> params = new LinkedHashSet<>();
      MasterReport m = report instanceof MasterReport ? (MasterReport) report
        : report.getMasterReport() instanceof MasterReport ? (MasterReport) report.getMasterReport() : null;
      if ( m != null && m.getParameterDefinition() != null ) {
        for ( ParameterDefinitionEntry p : m.getParameterDefinition().getParameterDefinitions() ) {
          params.add( p.getName() );
        }
      }
      try {
        QueryGuard.checkMdx( text, params );
      } catch ( Json.BadRequest e ) {
        return e.getMessage();
      }
    }
    return null;
  }
}
