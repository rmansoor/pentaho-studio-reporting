/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.plugin.jfreereport.reportcharts.AbstractChartExpression;
import org.pentaho.plugin.jfreereport.reportcharts.PieChartExpression;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.TotalItemCountFunction;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-8.4 (CWBA-415): a chart's properties worked out by formulas are added, changed and removed on the web, under the web's formula rules. */
class ChartFormulaTest {
  static final String F = ChartSources.FORMULA;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    ChartEditTest.boot();
  }

  static ObjectNode formula( ObjectNode doc, String property, String text ) {
    ObjectNode props = ChartEditTest.props( ChartEditTest.chart( doc ) );
    ObjectNode map = props.has( "expressionMap" ) ? (ObjectNode) props.get( "expressionMap" ) : props.putObject( "expressionMap" ).put( "class", "java.util.LinkedHashMap" );
    ObjectNode entries = map.has( "$map" ) ? (ObjectNode) map.get( "$map" ) : map.putObject( "$map" );
    if ( text == null ) {
      entries.remove( property );
    } else {
      // as the document gives it: the formula, and the engine's own values
      entries.putObject( property ).putObject( "$expression" ).put( "class", F ).putObject( "properties" )
        .put( "active", "true" ).put( "dependencyLevel", "0" ).put( "formula", text ).put( "preserve", "false" );
    }
    return doc;
  }

  static Map<String, org.pentaho.reporting.engine.classic.core.function.Expression> stored( byte[] prpt ) throws Exception {
    AbstractChartExpression[] found = new AbstractChartExpression[ 1 ];
    PreviewRules.walk( DocumentIO.parse( prpt ), e -> {
      Object v = e.getAttributeExpression( org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE, "value" );
      if ( v instanceof AbstractChartExpression ) {
        found[ 0 ] = (AbstractChartExpression) v;
      }
    } );
    return found[ 0 ].getExpressionMap();
  }

  /** Acceptance: a title worked out from a field shows in the preview and after saving and reopening; then it is changed and removed. */
  @Test
  void aTitleFormulaIsSavedPreviewedChangedAndRemoved() throws Exception {
    byte[] saved = ChartEditTest.save( ChartEditTest.pie, d -> formula( d, "titleText", "=\"Top: \" & [Product]" ) );
    assertEquals( "=\"Top: \" & [Product]", ( (FormulaExpression) stored( saved ).get( "titleText" ) ).getFormula() );
    // reopened, the document gives it as it was saved
    assertEquals( "=\"Top: \" & [Product]", ChartEditTest.props( ChartEditTest.chart( DocumentSaveTest.doc( saved ) ) )
      .at( "/expressionMap/$map/titleText/$expression/properties/formula" ).asText() );
    // the preview draws what the formula works out: the same as the title written out, and not the stored one
    byte[] constant = ChartEditTest.save( ChartEditTest.pie, d -> formula( d, "titleText", "=\"Worked out\"" ) );
    byte[] written = ChartEditTest.save( ChartEditTest.pie, d -> ChartEditTest.title( d, "Worked out" ) );
    assertEquals( ChartEditTest.image( written ), ChartEditTest.image( constant ) );
    assertNotEquals( ChartEditTest.image( ChartEditTest.pie ), ChartEditTest.image( saved ), "the field's title is drawn" );
    // changed, then removed
    byte[] changed = ChartEditTest.save( saved, d -> formula( d, "titleText", "=[Product]" ) );
    assertEquals( "=[Product]", ( (FormulaExpression) stored( changed ).get( "titleText" ) ).getFormula() );
    byte[] removed = ChartEditTest.save( changed, d -> formula( d, "titleText", null ) );
    assertTrue( stored( removed ).isEmpty() );
  }

  /** Acceptance: a formula the rules refuse is refused with a readable message, on save and in the preview. */
  @Test
  void refusedFormulasAreRefusedOnSaveAndInThePreview() throws Exception {
    String[][] cases = {
      { "titleText", "=SINGLEVALUEQUERY(\"q\")", "not allowed" }, // a function that runs a query
      { "titleText", "=NOSUCHFUNCTION(1)", "titleText" }, // one the engine can't run
      { "postProcessingScript", "=\"return chart;\"", "script" },
      { "backgroundImage", "=\"file:///etc/passwd\"", "backgroundImage" },
      { "expressionMap", "=1", "expressionMap" },
      { "noSuchProperty", "=1", "no property" },
    };
    for ( String[] c : cases ) {
      ObjectNode doc = formula( DocumentSaveTest.doc( ChartEditTest.pie ), c[ 0 ], c[ 1 ] );
      String onSave = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( ChartEditTest.pie, doc ), c[ 1 ] ).getMessage();
      assertTrue( onSave.contains( c[ 2 ] ), onSave );
      String inPreview = assertThrows( DocumentApplier.Refused.class, () -> ReportPreview.edited( ChartEditTest.pie, doc ), c[ 1 ] ).getMessage();
      assertTrue( inPreview.contains( c[ 2 ] ), inPreview );
    }
    // only a formula expression, holding only its formula
    ObjectNode other = formula( DocumentSaveTest.doc( ChartEditTest.pie ), "titleText", "=1" );
    ( (ObjectNode) ChartEditTest.props( ChartEditTest.chart( other ) ).at( "/expressionMap/$map/titleText/$expression" ) ).put( "class", TotalItemCountFunction.class.getName() );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( ChartEditTest.pie, other ) ).getMessage().contains( "formula expression only" ) );
    ObjectNode inactive = formula( DocumentSaveTest.doc( ChartEditTest.pie ), "titleText", "=1" );
    ( (ObjectNode) ChartEditTest.props( ChartEditTest.chart( inactive ) ).at( "/expressionMap/$map/titleText/$expression/properties" ) ).put( "dependencyLevel", "5" );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( ChartEditTest.pie, inactive ) ).getMessage().contains( "only its formula" ) );
  }

  /**
   * A report made in Report Designer keeps its formulas when saved on the web without touching them; the preview still
   * refuses what the server mustn't run, whoever made the report.
   */
  @Test
  void aReportDesignerFormulaIsKeptAndThePreviewStillChecksIt() throws Exception {
    MasterReport r = DocumentIO.parse( ChartEditTest.pie );
    FormulaExpression f = new FormulaExpression();
    f.setFormula( "=[Product]" );
    FormulaExpression image = new FormulaExpression();
    image.setFormula( "=\"http://127.0.0.1/x.png\"" );
    PreviewRules.walk( r, e -> {
      Object v = e.getAttributeExpression( org.pentaho.reporting.engine.classic.core.AttributeNames.Core.NAMESPACE, "value" );
      if ( v instanceof PieChartExpression ) {
        ( (PieChartExpression) v ).addExpression( "titleText", f );
        ( (PieChartExpression) v ).addExpression( "backgroundImage", image );
      }
    } );
    byte[] made = DocumentWriter.write( r );
    byte[] saved = ChartEditTest.save( made, d -> ChartEditTest.props( ChartEditTest.collector( d, "primary" ) ).put( "resetGroup", "Edited" ) );
    assertEquals( stored( made ).keySet(), stored( saved ).keySet() );
    assertEquals( "=\"http://127.0.0.1/x.png\"", ( (FormulaExpression) stored( saved ).get( "backgroundImage" ) ).getFormula() );
    String why = assertThrows( DocumentApplier.Refused.class, () -> PreviewRules.check( DocumentIO.parse( saved ) ) ).getMessage();
    assertTrue( why.contains( "backgroundImage" ), why );
  }

  @Test
  void onlyPlainValuesCanBeWorkedOut() {
    PieChartExpression pie = new PieChartExpression();
    assertNull( ChartSources.formulaTargetReason( pie, "titleText" ) );
    assertNull( ChartSources.formulaTargetReason( pie, "showLegend" ) );
    for ( String p : new String[] { "postProcessingScript", "postProcessingLanguage", "backgroundImage", "expressionMap", "dataSource", "name", "noSuch" } ) {
      assertNotNull( ChartSources.formulaTargetReason( pie, p ), p );
    }
  }
}
