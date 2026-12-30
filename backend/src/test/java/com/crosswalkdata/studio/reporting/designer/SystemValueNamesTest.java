/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.util.ArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Names of system values (env::…) can't be given to a report's own parameters, functions or passed-on fields. */
class SystemValueNamesTest {
  static final String NAME = "env::username";

  @BeforeAll
  static void boot() throws Exception {
    ReportPreviewTest.boot();
    FunctionEditorTest.boot();
  }

  static void refused( org.junit.jupiter.api.function.Executable run ) {
    String why = assertThrows( DocumentApplier.Refused.class, run ).getMessage();
    assertTrue( why.contains( NAME ) && why.contains( "system value" ), why );
  }

  static PlainParameter parameter() {
    PlainParameter p = new PlainParameter( NAME, String.class );
    p.setDefaultValue( "admin" );
    return p;
  }

  static void declare( MasterReport r ) {
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    def.addParameterDefinition( parameter() );
    r.setParameterDefinition( def );
  }

  static FormulaExpression function() {
    FormulaExpression f = new FormulaExpression();
    f.setName( NAME );
    f.setFormula( "=\"admin\"" );
    return f;
  }

  @Test
  void aNewParameterIsRefusedAtSave() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( FunctionEditorTest.withFunctions );
    ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", NAME ).put( "class", PlainParameter.class.getName() ).put( "valueType", "java.lang.String" );
    refused( () -> DocumentSave.save( FunctionEditorTest.withFunctions, doc ) );
  }

  @Test
  void aNewOrRenamedFunctionIsRefusedAtSave() throws Exception {
    ObjectNode added = DocumentSaveTest.doc( FunctionEditorTest.withFunctions );
    ArrayNode functions = added.get( "report" ).withArray( "expressions" );
    functions.add( FunctionEditorTest.fn( NAME, FunctionEditorTest.FORMULA, "formula", "=1" ) );
    refused( () -> DocumentSave.save( FunctionEditorTest.withFunctions, added ) );
    ObjectNode renamed = DocumentSaveTest.doc( FunctionEditorTest.withFunctions );
    FunctionEditorTest.named( renamed, "Double" ).put( "name", NAME );
    refused( () -> DocumentSave.save( FunctionEditorTest.withFunctions, renamed ) );
  }

  /** A report made elsewhere stays editable: what it has is kept, as everything the designer doesn't change. */
  @Test
  void whatAFileAlreadyHasIsKeptAtSave() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    declare( r );
    r.addExpression( function() );
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ( (ObjectNode) doc.get( "report" ) ).put( "name", "changed" );
    MasterReport saved = DocumentIO.parse( DocumentSave.save( stored, doc ) );
    assertEquals( NAME, saved.getParameterDefinition().getParameterDefinition( 0 ).getName() );
    assertEquals( NAME, saved.getExpressions().getExpression( 0 ).getName() );
  }

  @Test
  void suchAReportIsNeitherPreviewedNorExported() throws Exception {
    java.util.List<Consumer<MasterReport>> ways = new ArrayList<>();
    ways.add( SystemValueNamesTest::declare );
    ways.add( r -> r.addExpression( function() ) );
    ways.add( r -> sub( r, s -> s.addInputParameter( "NAME", NAME ) ) );
    ways.add( r -> sub( r, s -> s.addExportParameter( NAME, "NAME" ) ) );
    ways.add( r -> sub( r, s -> s.addExpression( function() ) ) );
    for ( Consumer<MasterReport> way : ways ) {
      MasterReport r = ReportPreviewTest.report( 1 );
      way.accept( r );
      byte[] prpt = DocumentWriter.write( r );
      refused( () -> ReportPreviewTest.render( prpt, null, 0 ) );
      refused( () -> {
        try ( PreviewRun run = PreviewRun.start( "suzy", "names", 0, ReportPreviewTest.PLENTY ) ) {
          ReportExport.export( prpt, null, ReportExport.Format.CSV, run );
        }
      } );
    }
  }

  private static void sub( MasterReport r, Consumer<SubReport> change ) {
    SubReport s = new SubReport();
    change.accept( s );
    r.getReportFooter().addSubReport( s );
  }

  /** It opens, says what's wrong, and runs again once the parameter and the function have names of their own. */
  @Test
  void suchAReportCanBeRepaired() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    assertFalse( DocumentSaveTest.doc( DocumentWriter.write( r ) ).has( "problems" ) );
    declare( r );
    r.addExpression( function() );
    byte[] stored = DocumentWriter.write( r );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    assertEquals( 2, doc.get( "problems" ).size() );
    doc.get( "problems" ).forEach( p -> assertTrue( p.asText().contains( NAME ), p.asText() ) );
    ( (ObjectNode) doc.get( "parameters" ).get( 0 ) ).put( "name", "WHO" );
    FunctionEditorTest.named( doc, NAME ).put( "name", "who" );
    byte[] repaired = DocumentSave.save( stored, doc );
    assertFalse( DocumentSaveTest.doc( repaired ).has( "problems" ) );
    assertTrue( ReportPreviewTest.render( repaired, null, 0 ).has( "html" ) );
  }

  /** The parameter panel and the field list run queries with the parameters' values alone. */
  @Test
  void itsValueReachesNoQueryOfTheDesigner() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    declare( r );
    refused( () -> ParameterPreview.panel( r, null, null ) );
    assertNull( ParameterDefaults.row( r, new ArrayList<>() ).get( NAME ) );
  }

  /** Reading a system value, also into a sub-report under another name, goes on working. */
  @Test
  void readingOneIsFine() throws Exception {
    MasterReport r = ReportPreviewTest.report( 1 );
    sub( r, s -> s.addInputParameter( NAME, "WHO" ) );
    sub( r, s -> s.addInputParameter( "*", "*" ) );
    assertTrue( ReportPreviewTest.render( r ).has( "html" ) );
  }
}
