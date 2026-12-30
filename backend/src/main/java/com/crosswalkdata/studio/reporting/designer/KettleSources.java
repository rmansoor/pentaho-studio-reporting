/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.extensions.datasources.kettle.FormulaArgument;
import org.pentaho.reporting.engine.classic.extensions.datasources.kettle.FormulaParameter;
import org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleTransFromFileProducer;
import org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleTransformationProducer;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The PDI (Kettle) data source (RD-13.1, CWBA-274): a transformation from the repository, the step whose rows the
 * report reads, and the values it is given, as {"pdi": {"queries": {name: {"file", "step", "arguments": [formula],
 * "parameters": [{"name", "formula"}]}}}}. It runs under data-access's transformation policy ({@link PdiPolicy}):
 * <ul>
 * <li>only administrators add a PDI source or change one; saving it approves the transformation's current version
 * (kept in the report as {@value #NAMESPACE} {@value #APPROVED});</li>
 * <li>whenever the web designer runs one, the file must be in the administrators' folder, changeable by
 * administrators only and still the approved version, and steps that run code are refused unless administrators
 * allowed them. The transformation is read as the signed-in user;</li>
 * <li>transformations kept inside the report or in a PDI repository are shown read-only and not run.</li>
 * </ul>
 */
final class KettleSources {
  static final String TYPE = KettleDataFactory.class.getName();
  static final String NAMESPACE = "http://helix.pentaho.org/namespaces/studio-reporting/pdi";
  static final String APPROVED = "approved-transformations";
  static final int MAX_FORMULAS = 50;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final ObjectMapper JSON = new ObjectMapper();
  static final String READ_ONLY = "Runs a PDI transformation kept in the report or in a PDI repository: edit it in Report Designer. The web designer doesn't run it";
  static final String ADMINS = "Only administrators add or change a PDI data source; it runs under the transformation policy";

  private KettleSources() {
  }

  static boolean handles( Object df ) {
    return df != null && df.getClass() == KettleDataFactory.class;
  }

  /** Whether every query is a transformation file (the kind the web designer edits and runs). */
  /**
   * The transformation-file producers: the engine's, and the platform's (which the report parser makes on the server,
   * where the reporting plugin's module is loaded). Matched exactly; a source of any other producer is read-only.
   */
  static final java.util.Set<String> FILE_PRODUCERS = java.util.Set.of( KettleTransFromFileProducer.class.getName(),
    "org.pentaho.reporting.platform.plugin.connection.PentahoKettleTransFromFileProducer" );

  static boolean filesOnly( KettleDataFactory df ) {
    for ( String q : df.getQueryNames() ) {
      KettleTransformationProducer p = df.getQuery( q );
      if ( p == null || !FILE_PRODUCERS.contains( p.getClass().getName() ) ) {
        return false;
      }
    }
    return true;
  }

  static ObjectNode read( KettleDataFactory df ) {
    ObjectNode n = F.objectNode();
    ObjectNode qs = n.putObject( "queries" );
    for ( String q : df.getQueryNames() ) {
      KettleTransformationProducer p = df.getQuery( q );
      ObjectNode qn = qs.putObject( q );
      if ( !( p instanceof KettleTransFromFileProducer ) ) {
        qn.put( "kind", "other" );
        continue;
      }
      KettleTransFromFileProducer f = (KettleTransFromFileProducer) p;
      qn.put( "kind", "file" ).put( "file", f.getTransformationFile() ).put( "step", f.getStepName() );
      ArrayNode args = qn.putArray( "arguments" );
      for ( FormulaArgument a : f.getArguments() ) {
        args.add( a.getFormula() );
      }
      ArrayNode ps = qn.putArray( "parameters" );
      for ( FormulaParameter p2 : f.getParameter() ) {
        ps.addObject().put( "name", p2.getName() ).put( "formula", p2.getFormula() );
      }
    }
    return n;
  }

  /** A new PDI data source from the editor (administrators only). */
  static KettleDataFactory create( AbstractReportDefinition report, String id, JsonNode a ) {
    requireAdmin( id );
    JsonNode names = a.path( "queries" );
    if ( !names.isArray() || names.isEmpty() || names.size() > 100 ) {
      throw new DocumentApplier.Refused( id + ": a PDI data source has 1 to 100 queries" );
    }
    KettleDataFactory df = new KettleDataFactory();
    for ( JsonNode q : names ) {
      ReportData.name( q.asText(), id + ": PDI" );
      df.setQuery( q.asText(), placeholder() );
    }
    apply( report, id, df, F.objectNode(), a.path( "pdi" ), true );
    return df;
  }

  /** An empty query the editor fills (a query added in the data sources panel). */
  static KettleTransFromFileProducer placeholder() {
    return new KettleTransFromFileProducer( "", "", "", null, null, new FormulaArgument[ 0 ], new FormulaParameter[ 0 ] );
  }

  static void requireAdmin( String id ) {
    if ( !Boolean.TRUE.equals( ConnectionRules.admin.get() ) ) {
      throw new DocumentApplier.Refused( id + ": " + ADMINS );
    }
  }

  /**
   * Applies the editor's changes (the panel added, renamed or deleted the queries already), checks every query and
   * approves the transformations' current versions. Only administrators change a PDI source.
   */
  static int apply( AbstractReportDefinition report, String id, KettleDataFactory df, JsonNode before, JsonNode after, boolean changed ) {
    int changes = 0;
    JsonNode qs = after.path( "queries" );
    if ( !after.isMissingNode() && !after.isNull() && !after.equals( before ) ) {
      requireAdmin( id );
      if ( !filesOnly( df ) ) {
        throw new DocumentApplier.Refused( id + ": " + READ_ONLY );
      }
      for ( Iterator<String> it = qs.fieldNames(); it.hasNext(); ) {
        String q = it.next();
        if ( df.getQuery( q ) == null ) {
          throw new DocumentApplier.Refused( id + ": the PDI data source has no query " + q );
        }
        JsonNode qn = qs.get( q );
        if ( qn.equals( before.path( "queries" ).path( q ) ) ) {
          continue;
        }
        df.setQuery( q, producer( id + ": " + q, qn ) );
        changes++;
      }
    }
    if ( changes > 0 || changed ) {
      requireAdmin( id );
      approve( report, id, df );
    }
    return changes;
  }

  private static KettleTransFromFileProducer producer( String where, JsonNode qn ) {
    String file = qn.path( "file" ).asText( "" ).trim();
    String step = qn.path( "step" ).asText( "" ).trim();
    String why = pathReason( file );
    if ( why != null ) {
      throw new DocumentApplier.Refused( where + ": " + why );
    }
    if ( step.isEmpty() || step.length() > 500 ) {
      throw new DocumentApplier.Refused( where + ": choose the step whose rows the report reads" );
    }
    List<FormulaArgument> args = new ArrayList<>();
    for ( JsonNode a : qn.path( "arguments" ) ) {
      args.add( new FormulaArgument( formula( where, a.asText() ) ) );
    }
    List<FormulaParameter> params = new ArrayList<>();
    for ( JsonNode p : qn.path( "parameters" ) ) {
      String name = p.path( "name" ).asText( "" ).trim();
      if ( name.isEmpty() || name.length() > 200 || name.chars().anyMatch( ch -> ch < 0x20 ) ) {
        throw new DocumentApplier.Refused( where + ": a transformation parameter needs its name" );
      }
      params.add( new FormulaParameter( name, formula( where, p.path( "formula" ).asText() ) ) );
    }
    if ( args.size() > MAX_FORMULAS || params.size() > MAX_FORMULAS ) {
      throw new DocumentApplier.Refused( where + ": at most " + MAX_FORMULAS + " arguments and " + MAX_FORMULAS + " parameters" );
    }
    return new KettleTransFromFileProducer( "", file, step, null, null, args.toArray( new FormulaArgument[ 0 ] ),
      params.toArray( new FormulaParameter[ 0 ] ) );
  }

  private static String formula( String where, String text ) {
    String t = text == null ? "" : text.trim();
    if ( t.isEmpty() || t.length() > 4000 ) {
      throw new DocumentApplier.Refused( where + ": a value given to the transformation is a field or formula, such as [CUSTOMER] or =[YEAR] + 1" );
    }
    // a field's name or [NAME] reads the field, as Report Designer writes it; anything else is a formula
    if ( !t.startsWith( "=" ) ) {
      String field = t.startsWith( "[" ) && t.endsWith( "]" ) ? t.substring( 1, t.length() - 1 ) : t;
      t = "=" + org.pentaho.reporting.libraries.formula.util.FormulaUtil.quoteReference( field );
    }
    String problem = DesignerFormulas.problem( t );
    if ( problem != null ) {
      throw new DocumentApplier.Refused( where + ": " + problem );
    }
    return t;
  }

  /** Why a transformation path isn't kept: a repository path (absolute), .ktr, no .., no addresses. */
  static String pathReason( String path ) {
    if ( path == null || path.isEmpty() ) {
      return "choose the transformation";
    }
    if ( !path.startsWith( "/" ) || path.startsWith( "//" ) || path.contains( ":" ) || path.contains( "\\" ) || path.length() > 1000
      || path.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) ) {
      return "the transformation is a repository file, such as " + PdiPolicy.DEFAULT_FOLDER + "/sales.ktr";
    }
    for ( String part : path.substring( 1 ).split( "/", -1 ) ) {
      if ( part.isEmpty() || part.equals( "." ) || part.equals( ".." ) ) {
        return "the transformation's path has an empty part, . or ..";
      }
    }
    if ( !path.toLowerCase( Locale.ROOT ).endsWith( ".ktr" ) ) {
      return "the transformation is a .ktr file";
    }
    return null;
  }

  /** Records the current version of each of the source's transformations as approved, after checking rules 1, 2 and 4. */
  private static void approve( AbstractReportDefinition report, String id, KettleDataFactory df ) {
    MasterReport master = master( report );
    Map<String, String> approved = approved( master );
    for ( String q : df.getQueryNames() ) {
      KettleTransFromFileProducer p = (KettleTransFromFileProducer) df.getQuery( q );
      String file = p.getTransformationFile();
      String why = pathReason( file );
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": " + why );
      }
      if ( p.getStepName() == null || p.getStepName().isEmpty() ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": choose the step whose rows the report reads" );
      }
      String stamp = PdiPolicy.files.stamp( file );
      why = PdiPolicy.fileReason( file, stamp );
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": the transformation " + file + " won't run: " + why );
      }
      byte[] ktr = PdiPolicy.content.apply( file );
      if ( ktr == null || ktr.length > PdiPolicy.MAX_BYTES ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": the transformation " + file + " can't be read" );
      }
      try {
        why = PdiPolicy.codeReason( ktr );
      } catch ( IOException e ) {
        why = e.getMessage();
      }
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": the transformation " + file + " won't run: " + why );
      }
      approved.put( file, stamp );
    }
    try {
      master.setAttribute( NAMESPACE, APPROVED, JSON.writeValueAsString( approved ) );
    } catch ( IOException e ) {
      throw new IllegalStateException( e );
    }
  }

  static MasterReport master( AbstractReportDefinition report ) {
    if ( report instanceof MasterReport ) {
      return (MasterReport) report;
    }
    Object m = report == null ? null : report.getMasterReport();
    return m instanceof MasterReport ? (MasterReport) m : null;
  }

  /** The approved versions the report keeps: {path: stamp}. */
  static Map<String, String> approved( MasterReport master ) {
    Map<String, String> out = new LinkedHashMap<>();
    Object v = master == null ? null : master.getAttribute( NAMESPACE, APPROVED );
    if ( v instanceof String ) {
      try {
        JsonNode n = JSON.readTree( (String) v );
        n.fields().forEachRemaining( e -> out.put( e.getKey(), e.getValue().asText() ) );
      } catch ( IOException e ) {
        // not ours: nothing approved
      }
    }
    return out;
  }

  /**
   * The data source the web designer runs in place of a report's own: transformation files only, each checked
   * against the policy and the version approved in the report before it runs. Others are left out (null).
   */
  static DataFactory checked( KettleDataFactory df, AbstractReportDefinition owner ) {
    if ( !filesOnly( df ) ) {
      return null;
    }
    Map<String, String> approved = approved( master( owner ) );
    Checked c = new Checked();
    for ( String q : df.getQueryNames() ) {
      KettleTransFromFileProducer p = (KettleTransFromFileProducer) df.getQuery( q );
      c.setQuery( q, new CheckedProducer( p, approved.get( p.getTransformationFile() ) ) );
    }
    return c;
  }

  /** A PDI data source whose queries are {@link CheckedProducer}s. */
  static final class Checked extends KettleDataFactory {
    private static final long serialVersionUID = 1L;

    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TYPE );
    }
  }

  /** A transformation file checked against the policy and read from the repository as the signed-in user. */
  static final class CheckedProducer extends KettleTransFromFileProducer {
    private static final long serialVersionUID = 1L;
    private final String approved;

    CheckedProducer( KettleTransFromFileProducer p, String approved ) {
      super( "", p.getTransformationFile(), p.getStepName(), null, null, p.getArguments(), p.getParameter() );
      this.approved = approved;
    }

    @Override
    protected TransMeta loadTransformation( Repository repository, ResourceManager resourceManager, ResourceKey contextKey )
      throws ReportDataFactoryException, KettleException {
      String file = getTransformationFile();
      String refused = "The transformation " + file + " won't run: ";
      String why = pathReason( file );
      if ( why == null ) {
        why = PdiPolicy.fileReason( file, approved );
      }
      if ( why != null ) {
        throw new ReportDataFactoryException( refused + why );
      }
      byte[] ktr = PdiPolicy.content.apply( file );
      if ( ktr == null || ktr.length > PdiPolicy.MAX_BYTES ) {
        throw new ReportDataFactoryException( refused + "you can't read it" );
      }
      try {
        why = PdiPolicy.codeReason( ktr );
        if ( why != null ) {
          throw new ReportDataFactoryException( refused + why );
        }
        Document doc = PdiPolicy.parse( ktr );
        Node node = XMLHandler.getSubNode( doc, TransMeta.XML_TAG );
        if ( node == null ) {
          throw new ReportDataFactoryException( refused + "it isn't a transformation" );
        }
        TransMeta meta = new TransMeta( node, null );
        meta.setFilename( file );
        return meta;
      } catch ( IOException e ) {
        throw new ReportDataFactoryException( refused + e.getMessage(), e );
      }
    }
  }
}
