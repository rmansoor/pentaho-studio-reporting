/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.ElementAlignment;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.function.AggregationFunction;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry;
import org.pentaho.reporting.engine.classic.core.util.TypedTableModel;
import org.pentaho.reporting.engine.classic.wizard.WizardProcessor;
import org.pentaho.reporting.engine.classic.wizard.WizardProcessorUtil;
import org.pentaho.reporting.engine.classic.wizard.model.DefaultDetailFieldDefinition;
import org.pentaho.reporting.engine.classic.wizard.model.DefaultGroupDefinition;
import org.pentaho.reporting.engine.classic.wizard.model.DefaultWizardSpecification;
import org.pentaho.reporting.engine.classic.wizard.model.DetailFieldDefinition;
import org.pentaho.reporting.engine.classic.wizard.model.GroupDefinition;
import org.pentaho.reporting.engine.classic.wizard.model.GroupType;
import org.pentaho.reporting.engine.classic.wizard.model.Length;
import org.pentaho.reporting.engine.classic.wizard.model.LengthUnit;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The report wizard (RD-12.2, CWBA-272): Report Designer's four steps (look, data, layout, format) on a saved report.
 * The answers become the engine's wizard specification, and the report is made as Report Designer's wizard makes it:
 * the chosen template (or the report's own look) with the report's data sources, the specification applied, and the
 * generated bands made real elements ({@link WizardProcessorUtil#materialize}).
 * <p>
 * No query runs to make the report: the fields and their types come from the field list ({@link DesignerFields}, with
 * its rules and time limit), and the wizard generates the bands against an empty table of those columns. The report
 * keeps its own data sources, parameters and settings.
 */
final class ReportWizard {
  static final int MAX_GROUPS = 20;
  static final int MAX_FIELDS = 100;
  static final int MAX_TEXT = 500;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  private static final Map<String, ElementAlignment> ALIGN = Map.of( "left", ElementAlignment.LEFT, "center", ElementAlignment.CENTER,
    "right", ElementAlignment.RIGHT, "justify", ElementAlignment.JUSTIFY );

  /** The fields of a report's query: {fields: [{name, type, label?}], error?}, as the field list gives them. */
  interface Fields {
    ObjectNode of( MasterReport report, String query ) throws Exception;
  }

  static final Fields FIELD_LIST = ( r, q ) -> DesignerFields.fields( r, DesignerFields.TIMEOUT_SECONDS * 1000L, q );

  private ReportWizard() {
  }

  /** The totals a field can have, as Report Designer's format step lists them: every aggregation function. */
  static Map<String, String> aggregations() {
    Map<String, String> out = new TreeMap<>();
    for ( ExpressionMetaData m : ExpressionRegistry.getInstance().getAllExpressionMetaDatas() ) {
      if ( AggregationFunction.class.isAssignableFrom( m.getExpressionType() ) && !m.isHidden() ) {
        out.put( m.getExpressionType().getName(), m.getDisplayName( Locale.ENGLISH ) );
      }
    }
    return out;
  }

  /** What the wizard offers: the totals by class with their names. */
  static ObjectNode options() {
    ObjectNode o = F.objectNode();
    ArrayNode a = o.putArray( "aggregations" );
    aggregations().forEach( ( cls, label ) -> a.addObject().put( "class", cls ).put( "label", label ) );
    return o;
  }

  /**
   * The report the answers make from a stored report.
   *
   * @param template the template's .prpt, or null to keep the report's own look
   * @param templateId what the report records as its template (Report Designer records the file)
   */
  static byte[] run( byte[] stored, byte[] template, String templateId, JsonNode answers, Fields fields ) throws Exception {
    MasterReport report = DocumentIO.parse( stored );
    String query = answers.path( "query" ).asText( "" );
    if ( !ReportData.queryNames( report ).contains( query ) ) {
      throw new Refused( query.isEmpty() ? "Choose the query the report shows" : "The report has no query named " + query );
    }
    ObjectNode listed = fields.of( report, query );
    if ( listed.hasNonNull( "error" ) ) {
      throw new Refused( listed.get( "error" ).asText() );
    }
    Map<String, JsonNode> byName = new LinkedHashMap<>();
    for ( JsonNode f : listed.path( "fields" ) ) {
      if ( "table".equals( f.path( "source" ).asText( "table" ) ) ) {
        byName.put( f.path( "name" ).asText(), f );
      }
    }
    DefaultWizardSpecification spec = spec( answers, byName );

    MasterReport target = report;
    if ( template != null ) {
      // as Report Designer when the look changes: the template, with the report's name and data
      target = DocumentIO.parse( template );
      target.setAttribute( AttributeNames.Wizard.NAMESPACE, "template", templateId );
      target.setName( report.getName() );
      target.setDataFactory( report.getDataFactory().derive() );
      target.setParameterDefinition( report.getParameterDefinition() );
    }
    target.setQuery( query );
    WizardProcessorUtil.applyWizardSpec( target, spec );
    WizardProcessorUtil.ensureWizardProcessorIsAdded( target, null );

    // the bands are generated against an empty table of the query's columns: nothing runs
    DataFactory own = target.getDataFactory();
    String[] names = byName.keySet().toArray( new String[ 0 ] );
    Class<?>[] types = new Class<?>[ names.length ];
    for ( int i = 0; i < names.length; i++ ) {
      types[ i ] = type( byName.get( names[ i ] ).path( "type" ).asText() );
    }
    target.setDataFactory( new TableDataFactory( query, new TypedTableModel( names, types ) ) );
    MasterReport made = WizardProcessorUtil.materialize( target, new WizardProcessor() );
    made.setDataFactory( own );
    made.setQuery( query );
    // the generated report loses the name a template was given; the report keeps its own
    made.setName( report.getName() );
    return DocumentWriter.write( made );
  }

  /** A field's type as the field list names it; anything not loadable is a plain object. */
  private static Class<?> type( String name ) {
    try {
      return Class.forName( name, false, MasterReport.class.getClassLoader() );
    } catch ( ClassNotFoundException | LinkageError e ) {
      return Object.class;
    }
  }

  /** The wizard specification of the answers' groups and fields, checked against the query's fields. */
  static DefaultWizardSpecification spec( JsonNode answers, Map<String, JsonNode> fields ) {
    JsonNode groups = answers.path( "groups" );
    JsonNode details = answers.path( "fields" );
    if ( !groups.isArray() && !groups.isMissingNode() || !details.isArray() ) {
      throw new Refused( "groups and fields are lists" );
    }
    if ( groups.size() > MAX_GROUPS || details.size() > MAX_FIELDS ) {
      throw new Refused( "The wizard takes at most " + MAX_GROUPS + " groups and " + MAX_FIELDS + " fields" );
    }
    if ( details.size() == 0 ) {
      throw new Refused( "Choose at least one field for the details" );
    }
    Map<String, String> aggregations = aggregations();
    List<GroupDefinition> gs = new ArrayList<>();
    Set<String> grouped = new LinkedHashSet<>();
    for ( JsonNode g : groups ) {
      String field = field( g, fields );
      if ( !grouped.add( field ) ) {
        throw new Refused( "The report is grouped by " + field + " twice" );
      }
      DefaultGroupDefinition d = new DefaultGroupDefinition( GroupType.RELATIONAL, field );
      d.setDisplayName( text( g, "label", labelOf( fields.get( field ) ) ) );
      d.setGroupTotalsLabel( text( g, "totalsLabel", null ) );
      gs.add( d );
    }
    List<DetailFieldDefinition> ds = new ArrayList<>();
    for ( JsonNode f : details ) {
      String field = field( f, fields );
      DefaultDetailFieldDefinition d = new DefaultDetailFieldDefinition( field );
      d.setDisplayName( text( f, "label", labelOf( fields.get( field ) ) ) );
      d.setDataFormat( text( f, "format", null ) );
      d.setNullString( text( f, "nullText", null ) );
      String agg = text( f, "aggregation", null );
      if ( agg != null ) {
        if ( !aggregations.containsKey( agg ) ) {
          throw new Refused( "Unknown total for " + field + ": " + agg );
        }
        d.setAggregationFunction( type( agg ) );
      }
      String align = text( f, "alignment", null );
      if ( align != null ) {
        if ( !ALIGN.containsKey( align ) ) {
          throw new Refused( "The alignment of " + field + " is left, center, right or justify" );
        }
        d.setHorizontalAlignment( ALIGN.get( align ) );
      }
      JsonNode width = f.path( "width" );
      if ( !width.isMissingNode() && !width.isNull() ) {
        if ( !width.isNumber() || width.asDouble() <= 0 || width.asDouble() > 100 ) {
          throw new Refused( "The width of " + field + " is a percentage from 1 to 100" );
        }
        d.setWidth( new Length( LengthUnit.PERCENTAGE, width.asDouble() ) );
      }
      if ( f.path( "onlyChanging" ).asBoolean( false ) ) {
        d.setOnlyShowChangingValues( Boolean.TRUE );
      }
      ds.add( d );
    }
    DefaultWizardSpecification spec = new DefaultWizardSpecification();
    spec.setGroupDefinitions( gs.toArray( new GroupDefinition[ 0 ] ) );
    spec.setDetailFieldDefinitions( ds.toArray( new DetailFieldDefinition[ 0 ] ) );
    return spec;
  }

  private static String field( JsonNode n, Map<String, JsonNode> fields ) {
    String field = n.path( "field" ).asText( "" );
    if ( !fields.containsKey( field ) ) {
      throw new Refused( field.isEmpty() ? "A group or field has no field" : "The query has no field " + field );
    }
    return field;
  }

  private static String labelOf( JsonNode f ) {
    return f.hasNonNull( "label" ) ? f.get( "label" ).asText() : null;
  }

  private static String text( JsonNode n, String name, String otherwise ) {
    JsonNode v = n.path( name );
    if ( v.isMissingNode() || v.isNull() ) {
      return otherwise;
    }
    if ( !v.isTextual() || v.asText().length() > MAX_TEXT ) {
      throw new Refused( name + " is a text of at most " + MAX_TEXT + " characters" );
    }
    return v.asText().isEmpty() ? otherwise : v.asText();
  }
}
