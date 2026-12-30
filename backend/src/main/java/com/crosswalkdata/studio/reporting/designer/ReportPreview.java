/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.ExtendedResourceBundleFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import org.pentaho.reporting.libraries.base.config.Configuration;
import org.pentaho.reporting.platform.plugin.PentahoReportEnvironment;
import org.pentaho.studio.util.Json;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The preview of the unsaved document (RD-7.1, CWBA-259): what saving the document and running the report would show,
 * without saving it.
 * <ol>
 *   <li>{@link #edited}: {@link DocumentSave} makes the .prpt a save would write, in memory, with a save's refusals.</li>
 *   <li>{@link #render}: that file is opened again and checked as a whole ({@link PreviewRules}); its parameters are
 *   read as in RD-4.2 ({@link ParameterPreview}); when all have valid values, the report runs and one page comes back
 *   ({@link PreviewHtml}).</li>
 * </ol>
 * Nothing is written to the repository or to disk. The chart editor (RD-8.1) can call the same two steps with its own
 * {@link PreviewRun} view.
 */
final class ReportPreview {
  private static final Log LOG = LogFactory.getLog( ReportPreview.class );
  /** The most rows each query of a preview returns. */
  static final int MAX_ROWS = 10_000;
  static final int MAX_PAGES = 500;
  /** The most bytes of one page, images included. */
  static final int MAX_HTML = 24 * 1024 * 1024;

  private ReportPreview() {
  }

  /** The .prpt a save of this document would write, or null when it has no changes. */
  static byte[] edited( byte[] stored, JsonNode document ) throws Exception {
    return DocumentSave.save( stored, document );
  }

  /**
   * @return {parameters: […] and notes as in {@link ParameterPreview}, and, when every parameter has a valid value:
   * html, page (0-based; the last one when the report got shorter), pages}
   */
  static ObjectNode render( byte[] prpt, JsonNode values, int page, PreviewRun run ) throws Exception {
    return render( prpt, values, page, run, null );
  }

  /** @param locale RD-10.3: the language the report's resource bundles are read in; null for the server's. */
  static ObjectNode render( byte[] prpt, JsonNode values, int page, PreviewRun run, Locale locale ) throws Exception {
    try {
      return open( prpt, values, page, run, locale );
    } catch ( Exception e ) {
      run.check(); // what a stopped run fails with (a closed connection, an interrupted report) only follows from stopping it
      throw e;
    }
  }

  private static ObjectNode open( byte[] prpt, JsonNode values, int page, PreviewRun run, Locale locale ) throws Exception {
    MasterReport report = DocumentIO.parse( prpt );
    language( report, locale );
    run.check();
    PreviewRules.check( report );
    Map<String, Object> current = new LinkedHashMap<>();
    ObjectNode out = ParameterPreview.panel( report, null, values, current );
    run.check();
    for ( JsonNode p : out.get( "parameters" ) ) {
      if ( p.has( "error" ) ) {
        return out; // the report runs once its parameters are valid
      }
    }
    PreviewCrosstabs crosstabs = new PreviewCrosstabs( false );
    boolean ownLimit = PreviewRules.confine( report, run, MAX_ROWS, DesignerFields.TIMEOUT_SECONDS, crosstabs );
    parameters( report, current );
    environment( report );
    PreviewImages images = new PreviewImages( run );
    report.getResourceManager().registerLoader( images ); // opened with the report's own files only (DocumentIO)
    PreviewBarcodes barcodes = PreviewBarcodes.watch( report );
    PreviewHtml.Page shown;
    try {
      shown = PreviewHtml.render( report, page, run );
    } catch ( Exception e ) {
      run.check();
      crosstabs.check();
      throw e;
    }
    out.put( "html", shown.html() ).put( "page", shown.page() ).put( "pages", shown.pages() );
    ArrayNode notes = (ArrayNode) out.get( "notes" );
    if ( ownLimit && shown.rowLimitReached() ) {
      notes.add( "The preview stops at the first " + String.format( Locale.US, "%,d", MAX_ROWS )
        + " rows of the report's query; totals and charts cover only those" );
    }
    images.notes().forEach( notes::add );
    barcodes.notes().forEach( notes::add );
    crosstabs.notes().forEach( notes::add );
    shown.notes().forEach( notes::add );
    return out;
  }

  /**
   * The parameters as plain ones with the values the panel worked out (defaults, formulas and lists already checked
   * and applied there), so the engine doesn't run their formulas or list queries again.
   */
  static void parameters( MasterReport report, Map<String, Object> values ) {
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    String core = ParameterAttributeNames.Core.NAMESPACE;
    for ( ParameterDefinitionEntry p : report.getParameterDefinition() == null ? new ParameterDefinitionEntry[ 0 ]
      : report.getParameterDefinition().getParameterDefinitions() ) {
      PlainParameter plain = new PlainParameter( p.getName(), p.getValueType() == null ? String.class : p.getValueType() );
      for ( String ns : p.getParameterAttributeNamespaces() ) {
        for ( String a : p.getParameterAttributeNames( ns ) ) {
          plain.setParameterAttribute( ns, a, p.getParameterAttribute( ns, a, null ) );
        }
      }
      plain.setParameterAttribute( core, ParameterAttributeNames.Core.DEFAULT_VALUE_FORMULA, null );
      plain.setParameterAttribute( core, ParameterAttributeNames.Core.POST_PROCESSOR_FORMULA, null );
      def.addParameterDefinition( plain );
      report.getParameterValues().put( p.getName(), values.get( p.getName() ) );
    }
    report.setParameterDefinition( def );
  }

  /**
   * RD-10.3: the report reads its resource bundles in this language (de: {@code name_de.properties}, then
   * {@code name.properties}), as Report Designer's preview does with its locale setting.
   */
  static void language( MasterReport report, Locale locale ) throws CloneNotSupportedException {
    if ( locale == null || !( report.getResourceBundleFactory() instanceof ExtendedResourceBundleFactory ) ) {
      return;
    }
    ExtendedResourceBundleFactory f = (ExtendedResourceBundleFactory) ( (ExtendedResourceBundleFactory) report.getResourceBundleFactory() ).clone();
    f.setLocale( locale );
    report.setResourceBundleFactory( f );
  }

  /** RD-10.3: a preview's language as the request gives it (de, de_AT), or null for the server's. */
  static Locale locale( String tag ) {
    if ( tag == null || tag.isEmpty() ) {
      return null;
    }
    if ( !BundleTexts.LOCALE.matcher( tag ).matches() ) {
      throw new Json.BadRequest( "locale is a language such as de or de_AT" );
    }
    String[] p = tag.split( "_" );
    return p.length == 1 ? new Locale( p[ 0 ] ) : new Locale( p[ 0 ], p[ 1 ] );
  }

  static void environment( MasterReport report ) {
    try {
      report.setReportEnvironment( new Environment( report.getConfiguration() ) );
    } catch ( RuntimeException | LinkageError e ) {
      LOG.debug( "No platform: the engine's own report environment is used", e );
    }
  }

  /** The viewer's environment, without the server's folder: the designer doesn't show it (RD-4.3). */
  private static final class Environment extends PentahoReportEnvironment {
    private static final long serialVersionUID = 1L;

    Environment( Configuration configuration ) {
      super( configuration );
    }

    @Override
    public String getEnvironmentProperty( String key ) {
      return "solutionRoot".equals( key ) ? null : super.getEnvironmentProperty( key );
    }
  }
}
