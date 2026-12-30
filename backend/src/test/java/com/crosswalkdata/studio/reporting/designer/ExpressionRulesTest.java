/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.plugin.jfreereport.reportcharts.PieChartExpression;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-263: an allowed expression type can still hold values with rules of their own. Chart types are the case: their
 * post-processing script, background image and formulas.
 */
class ExpressionRulesTest {
  static final String PIE = "org.pentaho.plugin.jfreereport.reportcharts.PieChartExpression";
  static final String THERMOMETER = "org.pentaho.plugin.jfreereport.reportcharts.ThermometerChartExpression";
  static final String SCRIPT = "return chart;";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void hosts() {
    ImageValues.resolver = h -> new InetAddress[] { ReportPreviewTest.address( h.equals( "cdn.example.com" ) ? "93.184.216.34" : "10.0.0.5" ) };
  }

  @AfterEach
  void reset() {
    ImageValues.resolver = PreviewImagesTest.RESOLVER;
  }

  /** As a new function, as a change to one the report has, and as a formula on an attribute. */
  static void refusedEverywhere( String why, String cls, String property, String value ) throws Exception {
    byte[] stored = DocumentWriter.write( ReportPreviewTest.report( 1 ) );
    ObjectNode add = DocumentSaveTest.doc( stored );
    ( (ArrayNode) add.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "chart", cls, "dataSource", "data", property, value ) );
    refused( why, stored, add );

    ObjectNode plain = DocumentSaveTest.doc( stored );
    ( (ArrayNode) plain.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "chart", cls, "dataSource", "data" ) );
    byte[] withChart = DocumentSave.save( stored, plain );
    ObjectNode edit = DocumentSaveTest.doc( withChart );
    ( (ObjectNode) FunctionEditorTest.named( edit, "chart" ).get( "properties" ) ).put( property, value );
    refused( why, withChart, edit );

    ObjectNode attribute = DocumentSaveTest.doc( stored );
    ObjectNode label = DocumentSaveTest.find( attribute.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
    ( (ObjectNode) label.get( "attributeExpressions" ) ).putObject( DocumentSaveTest.CORE ).set( "value", FunctionEditorTest.fn( null, cls, property, value ) );
    refused( why, stored, attribute );
  }

  static void refused( String why, byte[] stored, ObjectNode doc ) {
    String message = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ) ).getMessage();
    assertTrue( message.contains( why ), message );
  }

  @Test
  void scriptsCantBeSet() throws Exception {
    refusedEverywhere( "can't be set or changed on the web", PIE, "postProcessingScript", SCRIPT );
    refusedEverywhere( "can't be set or changed on the web", PIE, "postProcessingLanguage", "beanshell" );
  }

  @Test
  void backgroundImagesFollowTheImageRules() throws Exception {
    refusedEverywhere( "private network", PIE, "backgroundImage", "http://intranet/x.png" );
    refusedEverywhere( "an image is a web address", PIE, "backgroundImage", "/etc/secret.png" );
    refusedEverywhere( "an image is a web address", PIE, "backgroundImage", "file:///etc/secret.png" );
  }

  /** The thermometer's metadata doesn't list its formulas, so a rule by role alone misses them. */
  @Test
  void formulasAreCheckedWhateverTheMetadataSays() throws Exception {
    for ( String cls : new String[] { PIE, THERMOMETER } ) {
      refusedEverywhere( "not allowed on the web", cls, "tooltipFormula", "=SINGLEVALUEQUERY(\"q\")" );
      refusedEverywhere( "must start with fixed text", cls, "urlFormula", "=[NAME]" );
    }
  }

  /** CWBA-435: such a formula stops every preview and run of the report, so it isn't saved; the message names the function and the place. */
  @Test
  void aFormulaTheEngineCantRunIsRefused() throws Exception {
    String formula = FormulaExpression.class.getName();
    refusedEverywhere( "NOSUCHFN isn't a formula function", PIE, "tooltipFormula", "=NOSUCHFN([NAME])" );
    byte[] stored = DocumentWriter.write( ReportPreviewTest.report( 1 ) );
    ObjectNode doc;
    for ( String bad : new String[] { "=IF([ID] > 1; NOSUCHFN([ID]); 0)", "report:NOSUCHFN(1)", "=SUM([ID]; 2" } ) {
      doc = DocumentSaveTest.doc( stored );
      ( (ArrayNode) doc.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "Margin", formula, "formula", bad ) );
      refused( "function Margin", stored, doc );
      refused( bad.contains( "NOSUCHFN" ) ? "NOSUCHFN isn't a formula function" : "the formula can't be used", stored, doc );
    }
    // a right one, an empty one, and a wrong one that the report already had, are saved
    doc = DocumentSaveTest.doc( stored );
    ( (ArrayNode) doc.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "good", formula, "formula", "=if([ID] > 1; \"a\"; \"b\")" ) );
    ( (ArrayNode) doc.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "empty", formula, "formula", "" ) );
    DocumentSave.save( stored, doc );
    MasterReport r = ReportPreviewTest.report( 1 );
    FormulaExpression old = new FormulaExpression();
    old.setName( "old" );
    old.setFormula( "=NOSUCHFN(1)" );
    r.addExpression( old );
    byte[] had = DocumentWriter.write( r );
    doc = DocumentSaveTest.doc( had );
    ( (ObjectNode) doc.get( "report" ) ).put( "name", "renamed" );
    DocumentSave.save( had, doc );
  }

  @Test
  void ordinaryValuesAreSaved() throws Exception {
    byte[] stored = DocumentWriter.write( ReportPreviewTest.report( 1 ) );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ( (ArrayNode) doc.at( "/report/expressions" ) ).add( FunctionEditorTest.fn( "chart", PIE, "titleText", "Sales", "backgroundImage", "https://cdn.example.com/x.png",
      "urlFormula", "=\"https://example.com/?id=\" & [NAME]", "tooltipFormula", "=[NAME]" ) );
    ObjectNode p = (ObjectNode) FunctionEditorTest.named( DocumentSaveTest.doc( DocumentSave.save( stored, doc ) ), "chart" ).get( "properties" );
    assertEquals( "Sales", p.get( "titleText" ).asText() );
    assertEquals( "https://cdn.example.com/x.png", p.get( "backgroundImage" ).asText() );
  }

  /** A chart made in Report Designer keeps its script when something else in it changes; the script can be removed. */
  @Test
  void aStoredScriptStaysAsItIsOrIsRemoved() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    PieChartExpression pie = new PieChartExpression();
    pie.setName( "chart" );
    pie.setPostProcessingLanguage( "beanshell" );
    pie.setPostProcessingScript( SCRIPT );
    r.addExpression( pie );
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode p = (ObjectNode) FunctionEditorTest.named( doc, "chart" ).get( "properties" );
    p.put( "titleText", "New title" );
    ObjectNode saved = (ObjectNode) FunctionEditorTest.named( DocumentSaveTest.doc( DocumentSave.save( stored, doc ) ), "chart" ).get( "properties" );
    assertEquals( SCRIPT, saved.get( "postProcessingScript" ).asText() );
    assertEquals( "New title", saved.get( "titleText" ).asText() );
    p.remove( "postProcessingScript" );
    assertFalse( FunctionEditorTest.named( DocumentSaveTest.doc( DocumentSave.save( stored, doc ) ), "chart" ).get( "properties" ).has( "postProcessingScript" ) );
  }

  /** A chart's properties can be worked out by formulas; the script mustn't be. */
  @Test
  void thePreviewRefusesAScriptFromAFormula() {
    MasterReport r = ReportPreviewTest.report( 1 );
    PieChartExpression pie = new PieChartExpression();
    pie.setName( "chart" );
    FormulaExpression f = new FormulaExpression();
    f.setFormula( "=[NAME]" );
    pie.addExpression( "postProcessingScript", f );
    r.addExpression( pie );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> PreviewRules.check( r ) ).getMessage().contains( "script" ) );
  }
}
