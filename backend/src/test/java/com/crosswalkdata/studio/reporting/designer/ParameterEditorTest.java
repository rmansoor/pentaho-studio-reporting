/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultListParameter;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterDefinitionEntry;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-4.1 (CWBA-251): the parameter editor. Every parameter in the samples edits and round-trips; values are
 * converted to their declared type; script-bearing attributes, refused formula functions and unknown types are refused.
 */
class ParameterEditorTest {
  static final String CORE = ParameterSources.CORE;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  static ObjectNode param( ObjectNode doc, String name ) {
    for ( JsonNode p : doc.get( "parameters" ) ) {
      if ( p.get( "name" ).asText().equals( name ) ) {
        return (ObjectNode) p;
      }
    }
    throw new IllegalArgumentException( name );
  }

  static String refusal( byte[] prpt, ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( prpt, doc ) ).getMessage();
  }

  /** Acceptance: every parameter in the samples edits (its label) and round-trips back to what it was. */
  @Test
  void everySampleParameterEditsAndRoundTrips() throws Exception {
    int checked = 0;
    List<String> problems = new ArrayList<>();
    for ( File f : DocumentReaderTest.corpus() ) {
      if ( f.getName().equals( "Order Status.prpt" ) ) {
        continue; // its PMD module needs the platform
      }
      byte[] prpt = Files.readAllBytes( f.toPath() );
      ObjectNode original = DocumentSaveTest.doc( prpt );
      for ( JsonNode p : original.get( "parameters" ) ) {
        String name = p.get( "name" ).asText();
        ObjectNode doc = DocumentSaveTest.doc( prpt );
        ( (ObjectNode) param( doc, name ).with( "attributes" ).with( CORE ) ).put( "label", "Edited " + name );
        try {
          byte[] edited = DocumentSave.save( prpt, doc );
          ObjectNode back = DocumentSaveTest.doc( edited );
          if ( !( "Edited " + name ).equals( param( back, name ).at( "/attributes/" + CORE.replace( "/", "~1" ) + "/label" ).asText() ) ) {
            problems.add( f.getName() + " " + name + ": the label didn't save" );
            continue;
          }
          // and back: the parameter is as it was, every other field included
          ObjectNode restore = DocumentSaveTest.doc( edited );
          ArrayNode ps = (ArrayNode) restore.get( "parameters" );
          for ( int i = 0; i < ps.size(); i++ ) {
            if ( ps.get( i ).get( "name" ).asText().equals( name ) ) {
              ps.set( i, p.deepCopy() );
            }
          }
          byte[] restored = DocumentSave.save( edited, restore );
          JsonNode again = param( DocumentSaveTest.doc( restored ), name );
          if ( !again.equals( p ) ) {
            problems.add( f.getName() + " " + name + ": " + p + " came back as " + again );
          }
          checked++;
        } catch ( Exception e ) {
          problems.add( f.getName() + " " + name + ": " + e );
        }
      }
    }
    assertEquals( List.of(), problems );
    assertEquals( 27, checked, "every master-report parameter in the samples (Order Status aside)" );
  }

  @Test
  void plainAndListParametersAreAddedChangedAndDeleted() throws Exception {
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ArrayNode ps = (ArrayNode) doc.get( "parameters" );
    ObjectNode plain = ps.addObject().put( "name", "MinSales" ).put( "class", PlainParameter.class.getName() ).put( "valueType", "java.math.BigDecimal" )
      .put( "mandatory", true ).put( "defaultValue", "1000.50" );
    plain.putObject( "attributes" ).putObject( CORE ).put( "label", "Minimum sales" ).put( "parameter-render-type", "textbox" );
    ObjectNode list = ps.addObject().put( "name", "Regions" ).put( "class", DefaultListParameter.class.getName() ).put( "valueType", "[Ljava.lang.String;" )
      .put( "query", "TerritoryList" ).put( "keyColumn", "TERRITORY_NAME" ).put( "textColumn", "TERRITORY_NAME" ).put( "multiSelect", true ).put( "strict", true )
      .put( "mandatory", false );
    list.putObject( "defaultValue" ).putArray( "$array" ).add( "EMEA" ).add( "APAC" );
    list.putObject( "attributes" ).putObject( CORE ).put( "parameter-render-type", "list" ).put( "parameter-visible-items", "5" )
      .put( "default-value-formula", "=IF(1=1;\"EMEA\";\"NA\")" );
    MasterReport r = DocumentIO.parse( DocumentSave.save( prpt, doc ) );
    ParameterDefinitionEntry[] defs = r.getParameterDefinition().getParameterDefinitions();
    PlainParameter p = (PlainParameter) defs[ defs.length - 2 ];
    assertEquals( new java.math.BigDecimal( "1000.50" ), p.getDefaultValue() );
    assertTrue( p.isMandatory() );
    DefaultListParameter l = (DefaultListParameter) defs[ defs.length - 1 ];
    assertArrayEquals( new String[] { "EMEA", "APAC" }, (Object[]) l.getDefaultValue() );
    assertTrue( l.isAllowMultiSelection() );
    assertEquals( "5", l.getParameterAttribute( CORE, "parameter-visible-items", null ) );
    // deleting and reordering
    ObjectNode again = DocumentSaveTest.doc( DocumentSave.save( prpt, doc ) );
    ArrayNode ps2 = (ArrayNode) again.get( "parameters" );
    ps2.remove( ps2.size() - 1 );
    JsonNode first = ps2.remove( 0 );
    ps2.add( first );
    MasterReport r2 = DocumentIO.parse( DocumentSave.save( DocumentSave.save( prpt, doc ), again ) );
    ParameterDefinitionEntry[] d2 = r2.getParameterDefinition().getParameterDefinitions();
    assertEquals( first.get( "name" ).asText(), d2[ d2.length - 1 ].getName() );
    assertEquals( defs.length - 1, d2.length );
  }

  private static byte[] withDefaults( byte[] prpt, String type, Object... values ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ObjectNode list = ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", "Several" ).put( "class", DefaultListParameter.class.getName() ).put( "valueType", type )
      .put( "query", "TerritoryList" ).put( "keyColumn", "TERRITORY_NAME" ).put( "textColumn", "TERRITORY_NAME" ).put( "multiSelect", true ).put( "strict", true )
      .put( "mandatory", false );
    ArrayNode a = list.putObject( "defaultValue" ).putArray( "$array" );
    for ( Object v : values ) {
      a.add( (String) v );
    }
    list.putObject( "attributes" );
    return DocumentSave.save( prpt, doc );
  }

  private static Object[] defaults( byte[] prpt ) throws Exception {
    for ( ParameterDefinitionEntry p : DocumentIO.parse( prpt ).getParameterDefinition().getParameterDefinitions() ) {
      if ( "Several".equals( p.getName() ) ) {
        return (Object[]) ( (DefaultListParameter) p ).getDefaultValue();
      }
    }
    return null;
  }

  /** CWBA-455: a reopened report gives several default values one by one, so that editing one leaves the others alone. */
  @Test
  void severalDefaultValuesStaySeparateWhenReopened() throws Exception {
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    String[] values = { "Glucose, fasting", "Hemoglobin A1c", "a \"quoted\" one", "two\nlines", "x;y|z", "Lactate" };
    byte[] saved = withDefaults( prpt, "[Ljava.lang.String;", (Object[]) values );
    ObjectNode doc = DocumentSaveTest.doc( saved );
    List<String> read = new ArrayList<>();
    param( doc, "Several" ).at( "/defaultValue/$array" ).forEach( v -> read.add( v.asText() ) );
    assertEquals( List.of( values ), read );

    // opened and saved without a change: nothing is written; with another change only: the values stay
    assertNull( DocumentSave.save( saved, doc ) );
    ObjectNode other = DocumentSaveTest.doc( saved );
    ( (ObjectNode) param( other, "Several" ).with( "attributes" ).with( CORE ) ).put( "label", "Tests" );
    assertArrayEquals( values, defaults( DocumentSave.save( saved, other ) ) );

    // one more
    ObjectNode more = DocumentSaveTest.doc( saved );
    ( (ArrayNode) param( more, "Several" ).at( "/defaultValue/$array" ) ).add( "Bilirubin, total" );
    List<String> added = new ArrayList<>( List.of( values ) );
    added.add( "Bilirubin, total" );
    assertArrayEquals( added.toArray(), defaults( DocumentSave.save( saved, more ) ) );

    // one less
    ObjectNode less = DocumentSaveTest.doc( saved );
    ( (ArrayNode) param( less, "Several" ).at( "/defaultValue/$array" ) ).remove( 0 );
    assertArrayEquals( List.of( values ).subList( 1, values.length ).toArray(), defaults( DocumentSave.save( saved, less ) ) );
  }

  /** CWBA-455: numbers and dates too. */
  @Test
  void severalDefaultsOfOtherTypesStaySeparate() throws Exception {
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    for ( String[] t : new String[][] { { "[Ljava.lang.Integer;", "1", "20", "300" }, { "[Ljava.util.Date;", "2026-10-01", "2026-10-31", "2026-11-30" } } ) {
      byte[] saved = withDefaults( prpt, t[ 0 ], t[ 1 ], t[ 2 ] );
      Object[] before = defaults( saved );
      ObjectNode doc = DocumentSaveTest.doc( saved );
      ArrayNode a = (ArrayNode) param( doc, "Several" ).at( "/defaultValue/$array" );
      assertEquals( 2, a.size(), t[ 0 ] );
      a.add( t[ 3 ] );
      Object[] after = defaults( DocumentSave.save( saved, doc ) );
      assertEquals( 3, after.length, t[ 0 ] );
      assertArrayEquals( before, java.util.Arrays.copyOf( after, 2 ), t[ 0 ] );
    }
  }

  @Test
  void valuesAreConvertedToTheirDeclaredType() throws Exception {
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    Object[][] bad = { { "java.lang.Integer", "12.5" }, { "java.lang.Integer", "twelve" }, { "java.util.Date", "yesterday" }, { "java.lang.Boolean", "yes" } };
    for ( Object[] b : bad ) {
      ObjectNode doc = DocumentSaveTest.doc( prpt );
      ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", "X" ).put( "class", PlainParameter.class.getName() ).put( "valueType", (String) b[ 0 ] )
        .put( "defaultValue", (String) b[ 1 ] );
      assertTrue( refusal( prpt, doc ).contains( "isn't a" ), b[ 0 ] + " " + b[ 1 ] );
    }
    for ( String type : new String[] { "java.lang.Runtime", "java.io.File", "[Ljava.lang.Runtime;", "org.example.Evil" } ) {
      ObjectNode doc = DocumentSaveTest.doc( prpt );
      ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", "X" ).put( "class", PlainParameter.class.getName() ).put( "valueType", type );
      assertTrue( refusal( prpt, doc ).contains( "value type" ), type );
    }
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", "X" ).put( "class", DefaultListParameter.class.getName() ).put( "valueType", "java.lang.String" )
      .put( "query", "TerritoryList" ).put( "keyColumn", "TERRITORY_NAME" ).put( "multiSelect", true );
    assertTrue( refusal( prpt, doc ).contains( "array" ), "multi-value needs an array type" );
  }

  @Test
  void scriptsFormulasAndOtherKindsAreRefused() throws Exception {
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Sales Summary.prpt" ).toPath() );
    String name = DocumentSaveTest.doc( prpt ).get( "parameters" ).get( 0 ).get( "name" ).asText();
    String html = "http://reporting.pentaho.org/namespaces/engine/parameter-attributes/html";
    String[][] attrs = { { html, "onclick", "alert(1)" }, { html, "extra-raw-content", "<script>alert(1)</script>" },
      { CORE, "label-formula", "=\"x\"" }, { CORE, "deprecated", "true" }, { "urn:other", "x", "y" } };
    for ( String[] a : attrs ) {
      ObjectNode doc = DocumentSaveTest.doc( prpt );
      ( (ObjectNode) param( doc, name ).with( "attributes" ).with( a[ 0 ] ) ).put( a[ 1 ], a[ 2 ] );
      assertTrue( refusal( prpt, doc ).contains( "can't be changed on the web" ), a[ 1 ] );
    }
    String[][] values = { { "default-value-formula", "=SINGLEVALUEQUERY(\"q\";\"x\")" }, { "post-processor-formula", "=MULTIVALUEQUERY(\"q\";\"x\")" },
      { "parameter-render-type", "rich-html" }, { "hidden", "maybe" }, { "parameter-visible-items", "0" }, { "timezone", "Mars/Olympus" }, { "label", "a\nb" } };
    for ( String[] v : values ) {
      ObjectNode doc = DocumentSaveTest.doc( prpt );
      ( (ObjectNode) param( doc, name ).with( "attributes" ).with( CORE ) ).put( v[ 0 ], v[ 1 ] );
      assertNotNull( refusal( prpt, doc ), v[ 0 ] + "=" + v[ 1 ] );
    }
    // the list's query must be the report's; names unique; kinds the editor doesn't make
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    param( doc, name ).put( "query", "NoSuchQuery" );
    assertTrue( refusal( prpt, doc ).contains( "isn't one" ) );
    doc = DocumentSaveTest.doc( prpt );
    ( (ArrayNode) doc.get( "parameters" ) ).add( param( doc, name ).deepCopy() );
    assertTrue( refusal( prpt, doc ).contains( "two parameters" ) );
    doc = DocumentSaveTest.doc( prpt );
    ( (ArrayNode) doc.get( "parameters" ) ).addObject().put( "name", "S" ).put( "class", "org.pentaho.reporting.engine.classic.core.parameters.StaticListParameter" );
    assertTrue( refusal( prpt, doc ).contains( "plain and list" ) );
  }
}
