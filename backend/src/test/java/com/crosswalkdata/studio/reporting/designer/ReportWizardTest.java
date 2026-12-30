/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.ElementAlignment;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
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
import org.pentaho.studio.util.Json;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** RD-12.2 (CWBA-272): the wizard makes the report Report Designer's wizard makes from the same answers. */
class ReportWizardTest {
  static byte[] sales;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    MasterReport r = DocumentIO.parse( BlankReport.create( "Sales" ) );
    r.setDataFactory( data() );
    r.setQuery( "sales" );
    sales = DocumentWriter.write( r );
  }

  private static TableDataFactory data() {
    TypedTableModel t = new TypedTableModel( new String[] { "REGION", "PRODUCT", "AMOUNT" }, new Class<?>[] { String.class, String.class, BigDecimal.class } );
    t.addRow( "East", "Boots", new BigDecimal( "120.50" ) );
    t.addRow( "East", "Tents", new BigDecimal( "880.00" ) );
    t.addRow( "West", "Boots", new BigDecimal( "99.95" ) );
    TableDataFactory f = new TableDataFactory( "sales", t );
    f.addTable( "other", new TypedTableModel( new String[] { "X" }, new Class<?>[] { String.class } ) );
    return f;
  }

  /** Region groups; product, and amount summed, formatted, right-aligned at 30%. */
  private static ObjectNode answers() {
    ObjectNode a = Json.MAPPER.createObjectNode().put( "query", "sales" );
    a.putArray( "groups" ).addObject().put( "field", "REGION" ).put( "totalsLabel", "Region total" );
    ArrayNode f = a.putArray( "fields" );
    f.addObject().put( "field", "PRODUCT" ).put( "label", "Product" );
    f.addObject().put( "field", "AMOUNT" ).put( "label", "Amount" ).put( "format", "#,##0.00" ).put( "alignment", "right" )
      .put( "width", 30 ).put( "aggregation", ItemSumFunction.class.getName() );
    return a;
  }

  /** What Report Designer's wizard does with those answers (EmbeddedWizard, and LookAndFeelStep for a template). */
  private static byte[] likeReportDesigner( byte[] template, String templateId ) throws Exception {
    MasterReport original = DocumentIO.parse( sales );
    MasterReport report = original;
    if ( template != null ) {
      report = DocumentIO.parse( template );
      report.setAttribute( AttributeNames.Wizard.NAMESPACE, "template", templateId );
      report.setDataFactory( original.getDataFactory().derive() );
      report.setName( original.getName() );
    }
    report.setQuery( "sales" );
    DefaultGroupDefinition g = new DefaultGroupDefinition( GroupType.RELATIONAL, "REGION" );
    g.setGroupTotalsLabel( "Region total" );
    DefaultDetailFieldDefinition product = new DefaultDetailFieldDefinition( "PRODUCT" );
    product.setDisplayName( "Product" );
    DefaultDetailFieldDefinition amount = new DefaultDetailFieldDefinition( "AMOUNT" );
    amount.setDisplayName( "Amount" );
    amount.setDataFormat( "#,##0.00" );
    amount.setHorizontalAlignment( ElementAlignment.RIGHT );
    amount.setWidth( new Length( LengthUnit.PERCENTAGE, 30 ) );
    amount.setAggregationFunction( ItemSumFunction.class );
    DefaultWizardSpecification spec = new DefaultWizardSpecification();
    spec.setGroupDefinitions( new GroupDefinition[] { g } );
    spec.setDetailFieldDefinitions( new DetailFieldDefinition[] { product, amount } );
    WizardProcessorUtil.applyWizardSpec( report, spec );
    WizardProcessorUtil.ensureWizardProcessorIsAdded( report, null );
    MasterReport made = WizardProcessorUtil.materialize( report, new WizardProcessor() );
    // the one difference: the web wizard keeps the report's name, which a template's report comes out without
    made.setName( original.getName() );
    return DocumentWriter.write( made );
  }

  private static byte[] wizard( byte[] template, String id, Consumer<ObjectNode> change ) throws Exception {
    ObjectNode a = answers();
    change.accept( a );
    return ReportWizard.run( sales, template, id, a, ReportWizard.FIELD_LIST );
  }

  @Test
  void theWizardMakesTheReportReportDesignersWizardMakes() throws Exception {
    byte[] made = wizard( null, null, a -> { } );
    assertEquals( List.of(), DocumentSaveTest.diff( DocumentSaveTest.doc( likeReportDesigner( null, null ) ), DocumentSaveTest.doc( made ) ) );
    // and it is a report: grouped by region, with the amounts summed
    String page = ReportPreviewTest.text( ReportPreviewTest.render( made, null, 0 ) );
    assertTrue( page.contains( "East" ) && page.contains( "West" ) && page.contains( "Tents" ) && page.contains( "Product" ), page );
    assertTrue( page.contains( "1,000.50" ) || page.contains( "1000.5" ), "East's total: " + page );
  }

  @Test
  void withATemplateItMakesTheReportReportDesignerMakesWithIt() throws Exception {
    for ( String id : ReportTemplates.SHIPPED ) {
      String templateId = ReportTemplates.SHIPPED_PREFIX + id;
      byte[] template = ReportTemplates.bytes( null, templateId );
      byte[] made = wizard( template, templateId, a -> { } );
      assertEquals( List.of(), DocumentSaveTest.diff( DocumentSaveTest.doc( likeReportDesigner( template, templateId ) ), DocumentSaveTest.doc( made ) ), id );
      MasterReport r = DocumentIO.parse( made );
      assertEquals( DocumentIO.parse( sales ).getName(), r.getName(), "the report keeps its name: " + id );
      assertEquals( List.of( "other", "sales" ), List.copyOf( new java.util.TreeSet<>( ReportData.queryNames( r ) ) ), "the report keeps its data: " + id );
    }
  }

  @Test
  void answersAreCheckedAgainstTheQuerysFields() {
    List<Consumer<ObjectNode>> bad = List.of(
      a -> a.put( "query", "nope" ),
      a -> a.put( "query", "" ),
      a -> ( (ObjectNode) a.get( "fields" ).get( 0 ) ).put( "field", "SECRET" ),
      a -> ( (ObjectNode) a.get( "groups" ).get( 0 ) ).put( "field", "X" ),
      a -> ( (ObjectNode) a.get( "fields" ).get( 1 ) ).put( "aggregation", "java.lang.Runtime" ),
      a -> ( (ObjectNode) a.get( "fields" ).get( 1 ) ).put( "alignment", "middle" ),
      a -> ( (ObjectNode) a.get( "fields" ).get( 1 ) ).put( "width", 500 ),
      a -> ( (ObjectNode) a.get( "fields" ).get( 1 ) ).put( "label", "x".repeat( 501 ) ),
      a -> ( (ArrayNode) a.get( "groups" ) ).addObject().put( "field", "REGION" ),
      a -> ( (ArrayNode) a.get( "fields" ) ).removeAll() );
    for ( int i = 0; i < bad.size(); i++ ) {
      Consumer<ObjectNode> c = bad.get( i );
      assertThrows( DocumentApplier.Refused.class, () -> wizard( null, null, c ), "answer " + i );
    }
  }

  @Test
  void aQueryWhoseFieldsCantBeReadMakesNoReport() {
    DocumentApplier.Refused r = assertThrows( DocumentApplier.Refused.class, () -> ReportWizard.run( sales, null, null, answers(),
      ( report, q ) -> Json.MAPPER.createObjectNode().put( "error", "The report's query took too long" ) ) );
    assertEquals( "The report's query took too long", r.getMessage() );
  }

  @Test
  void theTotalsAreReportDesignersAggregations() {
    JsonNode o = ReportWizard.options();
    assertTrue( o.get( "aggregations" ).size() > 5 );
    assertTrue( ReportWizard.aggregations().containsKey( ItemSumFunction.class.getName() ) );
  }
}
