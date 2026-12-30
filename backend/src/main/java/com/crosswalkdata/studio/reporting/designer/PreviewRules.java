/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DynamicExpression;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ParameterMapping;
import org.pentaho.reporting.engine.classic.core.ReportPreProcessor;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionPropertyMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
import org.pentaho.reporting.engine.classic.core.metadata.ReportPreProcessorRegistry;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.ConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SimpleSQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a preview may run (RD-7.1, CWBA-259). The edits were checked as a save checks them; this checks the whole
 * report, because a preview also runs what was already in the file (made in Report Designer, or uploaded), and a save
 * only leaves that alone.
 * <ul>
 *   <li>{@link #check}: expressions are types the engine registers and not the restricted ones (scripts, PDI); their
 *   formulas pass {@link DesignerFormulas}; no chart has a post-processing script; pre-processors are registered and
 *   aren't scripts. Anything else refuses the preview.</li>
 *   <li>{@link #confine}: each data source keeps only the queries the designer may run for this user (the rules of
 *   the parameter preview, RD-4.2), so nothing in the report can reach another one. A report or sub-report whose own
 *   query isn't left refuses the preview with the reason. Queries get row and time limits, SQL runs on read-only
 *   connections, and results aren't shared through the engine's data cache.</li>
 * </ul>
 */
final class PreviewRules {
  /** What failed, by exception type, for the log: the messages may have the report's data in them, so they are for DEBUG only. */
  static String kinds( Throwable e ) {
    StringBuilder b = new StringBuilder();
    int n = 0;
    for ( Throwable t = e; t != null && n++ < 10; t = t.getCause() == t ? null : t.getCause() ) {
      b.append( n > 1 ? " < " : "" ).append( t.getClass().getName() );
      if ( t.getStackTrace().length > 0 ) {
        b.append( " at " ).append( t.getStackTrace()[ 0 ] );
      }
    }
    return b.toString();
  }

  private static final Pattern PLACEHOLDER = Pattern.compile( "\\$\\{([^},]+)" );
  private static final Pattern MDX_PARAMETER = Pattern.compile( "(?i)Parameter\\s*\\(\\s*\"([^\"]*)\"" );

  private PreviewRules() {
  }

  /** Every element of a report, its sub-reports' included. */
  static void walk( Element e, Consumer<Element> f ) {
    f.accept( e );
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        walk( s.getElement( i ), f );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand b = (RootLevelBand) e;
      for ( int i = 0; i < b.getSubReportCount(); i++ ) {
        walk( b.getSubReport( i ), f );
      }
    }
  }

  static void check( MasterReport report ) {
    SystemValues.check( report );
    walk( report, e -> {
      String where = e instanceof MasterReport ? "The report" : e.getName() == null || e.getName().isBlank() ? "A " + e.getElementTypeName() : e.getName();
      for ( String ns : e.getAttributeExpressionNamespaces() ) {
        for ( String name : e.getAttributeExpressionNames( ns ) ) {
          expression( e.getAttributeExpression( ns, name ), where + ": " + name );
        }
      }
      // an attribute's value can be an expression too, which the engine runs (a chart's data collectors)
      for ( String ns : e.getAttributeNamespaces() ) {
        for ( String name : e.getAttributeNames( ns ) ) {
          values( e.getAttribute( ns, name ), where + ": " + name );
        }
      }
      e.getStyleExpressions().forEach( ( key, x ) -> expression( x, where + ": " + key.getName() ) );
      if ( e instanceof AbstractReportDefinition ) {
        AbstractReportDefinition def = (AbstractReportDefinition) e;
        for ( Expression x : def.getExpressions().getExpressions() ) {
          expression( x, "The function " + x.getName() );
        }
        for ( ReportPreProcessor p : def.getPreProcessors() ) {
          String cls = p.getClass().getName();
          if ( DesignerMetadata.restriction( cls ) != null || !ReportPreProcessorRegistry.getInstance().isReportPreProcessorRegistered( cls ) ) {
            throw refused( where + " has a pre-processor the web designer doesn't run (" + simple( cls ) + ")" );
          }
        }
      }
    } );
  }

  private static void values( Object v, String where ) {
    if ( v instanceof Expression ) {
      expression( (Expression) v, where );
    } else if ( v instanceof Object[] ) {
      for ( Object o : (Object[]) v ) {
        values( o, where );
      }
    } else if ( v instanceof Map ) {
      ( (Map<?, ?>) v ).values().forEach( o -> values( o, where ) );
    } else if ( v instanceof Iterable ) {
      ( (Iterable<?>) v ).forEach( o -> values( o, where ) );
    }
  }

  private static void expression( Expression x, String where ) {
    if ( x == null ) {
      return;
    }
    String cls = x.getClass().getName();
    String why = DesignerMetadata.restriction( cls );
    if ( why != null ) {
      throw refused( where + " can't run here (" + simple( cls ) + "): " + why );
    }
    ExpressionRegistry registry = ExpressionRegistry.getInstance();
    if ( !registry.isExpressionRegistered( cls ) ) {
      throw refused( where + " can't run here: " + simple( cls ) + " isn't an expression type the engine offers" );
    }
    Object script = ConnectionRules.call( x, "getPostProcessingScript", null );
    if ( script != null && !String.valueOf( script ).isBlank() ) {
      throw refused( where + " can't run here: the chart has a post-processing script, which the web designer doesn't run" );
    }
    try {
      BeanUtility bean = null;
      for ( ExpressionPropertyMetaData p : registry.getExpressionMetaData( cls ).getPropertyDescriptions() ) {
        if ( "Formula".equalsIgnoreCase( p.getPropertyRole() ) ) {
          bean = bean == null ? new BeanUtility( x ) : bean;
          Object formula = bean.getProperty( p.getName() );
          why = formula == null ? null : DesignerFormulas.refusal( String.valueOf( formula ) );
          if ( why != null ) {
            throw refused( where + ": " + why );
          }
        }
      }
    } catch ( DocumentApplier.Refused r ) {
      throw r;
    } catch ( Exception e ) {
      // a formula that can't be read can't be checked
      throw refused( where + " can't run here: its formula can't be read" );
    }
    if ( x instanceof DynamicExpression && ( (DynamicExpression) x ).getExpressionMap() != null ) {
      ( (DynamicExpression) x ).getExpressionMap().forEach( ( name, inner ) -> {
        if ( ExpressionRules.SCRIPT.contains( name ) ) {
          // the formula's result would be the script
          throw refused( where + " can't run here: a formula works out the chart's post-processing script" );
        }
        // RD-8.4: the engine runs only formula expressions here, and never on a resource the server fetches
        String risk = x instanceof org.pentaho.plugin.jfreereport.reportcharts.ChartExpression ? ChartSources.formulaRisk( x, name ) : null;
        if ( risk != null ) {
          throw refused( where + " can't run here: " + risk );
        }
        if ( x instanceof org.pentaho.plugin.jfreereport.reportcharts.ChartExpression
          && ( inner == null || !ChartSources.FORMULA.equals( inner.getClass().getName() ) ) ) {
          throw refused( where + " can't run here: " + name + " is worked out by a formula expression only" );
        }
        expression( inner, where + ": " + name );
      } );
    }
  }

  /**
   * Leaves in the report only the queries that may run, with their limits.
   *
   * @param crosstabs limits how wide crosstabs get
   * @return whether the row limit is the preview's own (the main report asked for more rows, or for all)
   */
  static boolean confine( MasterReport report, PreviewRun run, int maxRows, int maxSeconds, PreviewCrosstabs crosstabs ) {
    boolean own = report.getQueryLimit() > 0 && report.getQueryLimit() <= maxRows;
    definition( report, report, new HashMap<>(), null, run, maxRows, maxSeconds, crosstabs );
    return !own;
  }

  private static void definition( MasterReport master, AbstractReportDefinition def, Map<String, String> inherited, CompoundDataFactory around, PreviewRun run, int maxRows, int maxSeconds,
    PreviewCrosstabs crosstabs ) {
    Map<String, String> refusals = new HashMap<>( inherited );
    CompoundDataFactory usable = new CompoundDataFactory();
    String dropped = null;
    if ( def.getDataFactory() != null ) {
      for ( DataFactory df : DesignerFields.flatten( def.getDataFactory(), def ) ) {
        boolean keep = false;
        for ( String q : df.getQueryNames() ) {
          String why = ParameterPreview.reason( List.of( df ), q, "The query " + q, parameters( master, def, df, q ) );
          if ( why == null ) {
            keep = true;
            refusals.remove( q );
          } else {
            refusals.put( q, why );
            if ( DesignerFields.queryable.test( df.getClass().getName() ) ) {
              ReportData.remove( df, q );
            }
          }
        }
        if ( keep ) {
          if ( df instanceof SimpleSQLReportDataFactory ) {
            SimpleSQLReportDataFactory sql = (SimpleSQLReportDataFactory) df;
            sql.setConnectionProvider( new Stoppable( ReadOnlyConnections.wrap( sql.getConnectionProvider() ), run ) );
          }
          usable.add( df );
        } else if ( df.getQueryNames().length == 0 && !DesignerFields.queryable.test( df.getClass().getName() ) ) {
          // it has no named queries: it would run the query's own text (Advanced JDBC), or anything it is asked
          dropped = "The report's data comes from a " + simple( df.getClass().getName() ) + " data source, which the web designer doesn't run";
        }
      }
      def.setDataFactory( usable );
    }
    String query = def.getQuery();
    if ( query != null && refusals.containsKey( query ) ) {
      throw refused( refusals.get( query ) );
    }
    // the engine shows no data for a query it doesn't find; say why instead when it was taken out here. A query whose
    // name a formula works out may be any of them
    boolean computed = def.getAttributeExpression( AttributeNames.Internal.NAMESPACE, AttributeNames.Internal.QUERY ) != null;
    if ( dropped != null && ( computed || query != null && !List.of( usable.getQueryNames() ).contains( query ) ) ) {
      throw refused( dropped );
    }
    if ( computed && !refusals.isEmpty() ) {
      throw refused( refusals.values().iterator().next() );
    }
    // the limits are the smaller of the report's and the preview's; a formula can't raise them
    def.setQueryLimit( def.getQueryLimit() > 0 ? Math.min( maxRows, def.getQueryLimit() ) : maxRows );
    def.setQueryTimeout( def.getQueryTimeout() > 0 ? Math.min( maxSeconds, def.getQueryTimeout() ) : maxSeconds );
    def.setAttributeExpression( AttributeNames.Internal.NAMESPACE, AttributeNames.Internal.QUERY_LIMIT, null );
    def.setAttributeExpression( AttributeNames.Internal.NAMESPACE, AttributeNames.Internal.QUERY_TIMEOUT, null );
    // the cache is shared by the whole server: a preview neither reads another run's rows nor leaves its own
    def.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.DATA_CACHE, Boolean.FALSE );
    // a sub-report without data sources uses those around it
    CompoundDataFactory its = def.getDataFactory() != null ? usable : around;
    subReports( def, s -> definition( master, s, refusals, its, run, maxRows, maxSeconds, crosstabs ) );
    crosstabs.limit( def, its );
  }

  /** The sub-reports directly in a report (not those inside them). */
  private static void subReports( Section s, Consumer<SubReport> f ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      if ( e instanceof SubReport ) {
        f.accept( (SubReport) e );
      } else if ( e instanceof Section ) {
        subReports( (Section) e, f );
      }
    }
    if ( s instanceof RootLevelBand ) {
      for ( SubReport r : ( (RootLevelBand) s ).getSubReports() ) {
        f.accept( r );
      }
    }
  }

  /**
   * The names a query may use as parameters. A sub-report also gets fields from its parent: the ones it imports, or
   * all of them, whose names aren't known here, so then the names its query uses. The engine binds their values.
   */
  private static Set<String> parameters( MasterReport master, AbstractReportDefinition def, DataFactory df, String query ) {
    Set<String> names = ParameterPreview.names( master );
    if ( def instanceof SubReport ) {
      boolean all = false;
      for ( ParameterMapping m : ( (SubReport) def ).getInputMappings() ) {
        all |= "*".equals( m.getName() );
        names.add( m.getAlias() );
      }
      Object text = all ? ConnectionRules.call( df, "getQuery", query ) : null;
      if ( text != null ) {
        for ( Pattern p : new Pattern[] { PLACEHOLDER, MDX_PARAMETER } ) {
          for ( Matcher m = p.matcher( String.valueOf( text ) ); m.find(); ) {
            names.add( m.group( 1 ) );
          }
        }
      }
    }
    return new LinkedHashSet<>( names );
  }

  private static String simple( String cls ) {
    return cls.substring( cls.lastIndexOf( '.' ) + 1 );
  }

  private static DocumentApplier.Refused refused( String why ) {
    return new DocumentApplier.Refused( why.endsWith( "in Report Designer" ) ? why : why + "; preview it in Report Designer" );
  }

  /** Connections a stopped preview ends, with the query running on them. */
  static final class Stoppable implements ConnectionProvider {
    private static final long serialVersionUID = 1L;
    private final ConnectionProvider delegate;
    private final transient PreviewRun run;

    Stoppable( ConnectionProvider delegate, PreviewRun run ) {
      this.delegate = delegate;
      this.run = run;
    }

    @Override
    public Connection createConnection( String user, String password ) throws SQLException {
      run.check();
      Connection c = delegate.createConnection( user, password );
      if ( c != null ) {
        run.onStop( () -> {
          try {
            if ( !c.isClosed() ) {
              c.abort( Runnable::run );
            }
          } catch ( SQLException | AbstractMethodError e ) {
            throw new IllegalStateException( e );
          }
        } );
      }
      return c;
    }

    @Override
    public Object getConnectionHash() {
      return delegate.getConnectionHash();
    }
  }
}
