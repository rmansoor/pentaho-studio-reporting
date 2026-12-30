/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** RD-2.2 (CWBA-240): the formula editor's functions, checks and evaluation, and its refusals. */
class FormulaEditorTest {
  static final JsonNodeFactory F = JsonNodeFactory.instance;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
  }

  @Test
  void theFunctionsByCategoryWithTheirParameters() {
    ObjectNode c = DesignerFormulas.functions( Locale.US );
    assertTrue( c.get( "count" ).asInt() >= 124, "LibFormula's functions: " + c.get( "count" ) );
    JsonNode sum = null;
    JsonNode query = null;
    JsonNode env = null;
    for ( JsonNode cat : c.get( "categories" ) ) {
      for ( JsonNode f : cat.get( "functions" ) ) {
        switch ( f.get( "name" ).asText() ) {
          case "SUM": sum = f; break;
          case "SINGLEVALUEQUERY": query = f; break;
          case "ENV": env = f; break;
          default:
        }
      }
    }
    assertFalse( sum.get( "description" ).asText().isBlank() );
    assertTrue( sum.get( "repeats" ).asBoolean() );
    assertTrue( query.has( "restricted" ), "functions that run queries are refused" );
    assertTrue( env.has( "note" ), "functions that reach outside the report are flagged" );
  }

  @Test
  void checkingSaysWhereAFormulaFailsAndWhatItUses() {
    ObjectNode ok = DesignerFormulas.check( "=IF([AMOUNT] > 0; SUM([A]; [B]); \"none\")" );
    assertTrue( ok.get( "ok" ).asBoolean() );
    List<String> fns = new ArrayList<>();
    ok.get( "functions" ).forEach( f -> fns.add( f.asText() ) );
    List<String> refs = new ArrayList<>();
    ok.get( "references" ).forEach( r -> refs.add( r.asText() ) );
    assertEquals( List.of( "IF", "SUM" ), fns );
    assertEquals( List.of( "AMOUNT", "A", "B" ), refs );

    ObjectNode bad = DesignerFormulas.check( "=1 + * 2" );
    assertFalse( bad.get( "ok" ).asBoolean() );
    assertEquals( 5, bad.at( "/error/start" ).asInt(), "the error is at the bad token: " + bad );
    assertFalse( DesignerFormulas.check( "=SUM([A]; 2" ).get( "ok" ).asBoolean(), "an unclosed call" );
    ObjectNode unknown = DesignerFormulas.check( "=1 + NOSUCHFN(2)" );
    assertFalse( unknown.get( "ok" ).asBoolean() );
    assertEquals( 5, unknown.at( "/error/start" ).asInt(), unknown.toString() );
    assertFalse( DesignerFormulas.check( "" ).get( "ok" ).asBoolean() );
    assertFalse( DesignerFormulas.check( "=" + "1+".repeat( 6000 ) + "1" ).get( "ok" ).asBoolean(), "too long" );
  }

  @Test
  void functionsThatRunQueriesAreRefusedAndOthersFlagged() {
    for ( String f : new String[] { "=SINGLEVALUEQUERY(\"q\")", "=multivaluequery(\"q\"; \"col\")", "=IF(TRUE(); SINGLEVALUEQUERY(\"q\"); 0)" } ) {
      ObjectNode c = DesignerFormulas.check( f );
      assertFalse( c.get( "ok" ).asBoolean(), f );
      assertTrue( c.at( "/error/message" ).asText().contains( "not allowed" ), c.toString() );
    }
    ObjectNode env = DesignerFormulas.check( "=ENV(\"serverBaseURL\")" );
    assertTrue( env.get( "ok" ).asBoolean() );
    assertTrue( env.get( "notes" ).get( 0 ).asText().startsWith( "ENV" ) );
  }

  @Test
  void evaluatingAgainstValues() {
    ObjectNode v = F.objectNode().put( "AMOUNT", 21 ).put( "NAME", "Acme" ).put( "TEXTNUM", "12.5" );
    assertEquals( "42", DesignerFormulas.evaluate( "=[AMOUNT] * 2", v ).get( "value" ).asText() );
    assertEquals( "ACME", DesignerFormulas.evaluate( "=UPPER([NAME])", v ).get( "value" ).asText() );
    assertEquals( "big", DesignerFormulas.evaluate( "=IF([AMOUNT] > 20; \"big\"; \"small\")", v ).get( "value" ).asText() );
    assertEquals( "25", DesignerFormulas.evaluate( "=[TEXTNUM] * 2", v ).get( "value" ).asText() );
    ObjectNode err = DesignerFormulas.evaluate( "=1/0", v );
    assertFalse( err.get( "ok" ).asBoolean() );
    ObjectNode rept = DesignerFormulas.evaluate( "=REPT(\"x\"; 1000000000)", v );
    assertFalse( rept.get( "ok" ).asBoolean() );
    assertTrue( rept.get( "error" ).asText().contains( "isn't evaluated" ), rept.toString() );
    // a function that needs a running report answers with an error, never an exception
    ObjectNode running = DesignerFormulas.evaluate( "=ISEXPORTTYPE(\"pdf\")", v );
    assertNotNull( running.get( "ok" ) );
    ObjectNode longText = DesignerFormulas.evaluate( "=REPLACE(\"" + "a".repeat( 1500 ) + "\"; 1; 1; \"b\")", v );
    assertTrue( longText.get( "value" ).asText().length() <= DesignerFormulas.MAX_RESULT + 1, "results are cut" );
  }

  /** Acceptance: Income Statement's style formulas each open, check and evaluate. */
  @Test
  void incomeStatementsStyleFormulasCheckAndEvaluate() throws Exception {
    byte[] income = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Financial Reports/Income Statement.prpt" ).toPath() );
    ObjectNode doc = DocumentSaveTest.doc( income );
    List<String> formulas = new ArrayList<>();
    collect( doc.get( "report" ), formulas );
    assertEquals( 22, formulas.size(), "Income Statement's style formulas: " + formulas.size() );
    int evaluated = 0;
    List<String> failures = new ArrayList<>();
    for ( String f : formulas ) {
      ObjectNode c = DesignerFormulas.check( f );
      assertTrue( c.get( "ok" ).asBoolean(), f + " -> " + c );
      ObjectNode values = F.objectNode();
      c.get( "references" ).forEach( r -> values.put( r.asText(), 1 ) );
      ObjectNode e = DesignerFormulas.evaluate( f, values );
      if ( e.get( "ok" ).asBoolean() ) {
        evaluated++;
      } else {
        failures.add( f + " -> " + e.get( "error" ).asText() );
      }
    }
    System.out.println( "income statement: " + formulas.size() + " formulas, " + evaluated + " evaluated; others: " + failures );
    assertEquals( formulas.size(), evaluated, failures.toString() );
  }

  static void collect( JsonNode n, List<String> out ) {
    n.path( "styleExpressions" ).forEach( x -> {
      String f = x.at( "/properties/formula" ).asText( null );
      if ( f != null ) {
        out.add( f );
      }
    } );
    for ( String list : new String[] { "children", "subreports" } ) {
      n.path( list ).forEach( c -> collect( c, out ) );
    }
  }

  @Test
  void aSavedFormulaThatRunsAQueryIsRefused() throws Exception {
    byte[] blank = BlankReport.create( "Formula" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
    ObjectNode x = ( (ObjectNode) el.get( "styleExpressions" ) ).putObject( "visible" );
    x.put( "class", "org.pentaho.reporting.engine.classic.core.function.FormulaExpression" );
    x.putObject( "properties" ).put( "formula", "=SINGLEVALUEQUERY(\"secret\") > 0" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ) );
    ( (ObjectNode) x.get( "properties" ) ).put( "formula", "=[AMOUNT] > 0" );
    assertNotNull( DocumentSave.save( blank, doc ) );
  }

  /** Review of #50: formulas whose text can grow without limit, deep nesting, oversized values and a full pool. */
  @Test
  void growingTextFunctionsInsideEachOtherAreNotEvaluated() {
    ObjectNode v = F.objectNode().put( "T", "a".repeat( 1000 ) );
    for ( String f : new String[] {
      "=SUBSTITUTE(SUBSTITUTE(SUBSTITUTE([T]; \"a\"; [T]); \"a\"; [T]); \"a\"; [T])",
      "=CONCATENATE(SUBSTITUTE([T]; \"a\"; \"bb\"); \"x\")", "=REPLACE([T]; 1; 1; SUBSTITUTE([T]; \"a\"; [T]))",
      "=UPPER(SUBSTITUTE(LOWER(SUBSTITUTE([T]; \"a\"; [T])); \"a\"; [T]))" } ) {
      ObjectNode r = DesignerFormulas.evaluate( f, v );
      assertFalse( r.get( "ok" ).asBoolean(), f );
      assertTrue( r.get( "error" ).asText().contains( "grow without limit" ), r.toString() );
    }
    // one growing function on its own is evaluated
    assertTrue( DesignerFormulas.evaluate( "=SUBSTITUTE([T]; \"a\"; \"b\")", v ).get( "ok" ).asBoolean() );
    String deep = "=" + "ABS(".repeat( 40 ) + "1" + ")".repeat( 40 );
    ObjectNode d = DesignerFormulas.evaluate( deep, v );
    assertFalse( d.get( "ok" ).asBoolean() );
    assertTrue( d.get( "error" ).asText().contains( "nested" ), d.toString() );
  }

  @Test
  void oversizedValuesAreRefused() {
    ObjectNode many = F.objectNode();
    for ( int i = 0; i <= DesignerFormulas.MAX_VALUES; i++ ) {
      many.put( "F" + i, i );
    }
    assertTrue( DesignerFormulas.evaluate( "=1", many ).get( "error" ).asText().contains( "At most" ) );
    ObjectNode longValue = F.objectNode().put( "T", "x".repeat( DesignerFormulas.MAX_VALUE_LENGTH + 1 ) );
    assertTrue( DesignerFormulas.evaluate( "=LEN([T])", longValue ).get( "error" ).asText().contains( "characters" ) );
    ObjectNode nested = F.objectNode();
    nested.putObject( "T" ).put( "a", 1 );
    assertFalse( DesignerFormulas.evaluate( "=1", nested ).get( "ok" ).asBoolean() );
  }

  @Test
  void aFullPoolAnswersBusy() throws Exception {
    java.util.concurrent.CountDownLatch hold = new java.util.concurrent.CountDownLatch( 1 );
    java.util.List<java.util.concurrent.Future<?>> busy = new ArrayList<>();
    try {
      for ( int i = 0; i < DesignerFormulas.EVAL.getMaximumPoolSize(); i++ ) {
        busy.add( DesignerFormulas.EVAL.submit( () -> {
          hold.await();
          return null;
        } ) );
      }
      ObjectNode r = DesignerFormulas.evaluate( "=1+1", F.objectNode() );
      assertFalse( r.get( "ok" ).asBoolean() );
      assertTrue( r.path( "busy" ).asBoolean(), r.toString() );
    } finally {
      hold.countDown();
      for ( java.util.concurrent.Future<?> f : busy ) {
        f.get();
      }
    }
    assertEquals( "2", DesignerFormulas.evaluate( "=1+1", F.objectNode() ).get( "value" ).asText(), "and evaluates again once it has room" );
  }

  /** Review of #50: a single growing function on long texts is estimated and skipped above a million characters. */
  @Test
  void aSingleSubstituteOnLongTextsIsNotEvaluated() {
    String lit = "a".repeat( 4_000 );
    ObjectNode r = DesignerFormulas.evaluate( "=SUBSTITUTE(\"" + lit + "\"; \"a\"; \"" + lit + "\")", F.objectNode() );
    assertFalse( r.get( "ok" ).asBoolean() );
    assertTrue( r.get( "error" ).asText().contains( "could build more than" ), r.toString() );
    // fields at their values' lengths: 1,000 x 1,000 fits
    ObjectNode v = F.objectNode().put( "A", "a".repeat( 1_000 ) ).put( "B", "b".repeat( 1_000 ) );
    ObjectNode ok = DesignerFormulas.evaluate( "=LEN(SUBSTITUTE([A]; \"a\"; [B]))", v );
    assertEquals( "1000000", ok.get( "value" ).asText(), ok.toString() );
    assertEquals( 1_000, DesignerFormulas.MAX_VALUE_LENGTH );
    assertTrue( DesignerFormulas.evaluate( "=LEN([A])", F.objectNode().put( "A", "x".repeat( 1_001 ) ) ).get( "error" ).asText().contains( "characters" ) );
  }

  /** RD-12.3: a report's formulas are checked in one request, in order; the list is bounded. */
  @Test
  void formulasAreCheckedTogether() {
    ArrayNode list = F.arrayNode().add( "=[A] + 1" ).add( "=NOSUCH([A])" ).add( "=SINGLEVALUEQUERY(\"q\")" ).add( "=(" ).add( 3 );
    JsonNode r = DesignerFormulas.checkAll( list ).get( "results" );
    assertEquals( 5, r.size() );
    assertTrue( r.get( 0 ).get( "ok" ).asBoolean() );
    assertEquals( "A", r.get( 0 ).at( "/references/0" ).asText() );
    assertTrue( r.get( 1 ).at( "/error/message" ).asText().contains( "isn't a formula function" ) );
    assertTrue( r.get( 2 ).at( "/error/message" ).asText().contains( "not allowed" ) );
    assertFalse( r.get( 3 ).get( "ok" ).asBoolean() );
    assertFalse( r.get( 4 ).get( "ok" ).asBoolean(), "a value that isn't text is no formula" );

    ArrayNode many = F.arrayNode();
    for ( int i = 0; i <= DesignerFormulas.MAX_BATCH; i++ ) {
      many.add( "=1" );
    }
    assertThrows( IllegalArgumentException.class, () -> DesignerFormulas.checkAll( many ) );
    assertThrows( IllegalArgumentException.class, () -> DesignerFormulas.checkAll( F.objectNode() ) );
    assertThrows( IllegalArgumentException.class, () -> DesignerFormulas.checkAll( null ) );
  }
}
