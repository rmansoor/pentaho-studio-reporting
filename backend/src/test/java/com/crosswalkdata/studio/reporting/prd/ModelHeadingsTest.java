/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.LocalizedString;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.filter.types.MessageType;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-518: headings that are the model's names follow the reader's language; typed ones stay as typed. */
public class ModelHeadingsTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** CWBA-1413: what Quick shows a reader: the model's name in their language where the heading follows the model. */
  @Test
  void aReaderSeesTheModelsNamesInTheirLanguage() {
    JsonNode f = file( col( "a", "LC_CATEGORY", "Lab Category", "true" ) + "," + col( "b", "LC_RESULTS", "My results", "false" )
      + "," + col( "c", "LC_ABNORMAL", "Abnormal Results", "true" ) + "," + col( "d", "CALC_1", "Share", "true" ),
      col( "g", "LC_RESULTS", "Lab Results", "true" ) );
    for ( String reader : new String[] { "de_DE", "de" } ) {
      JsonNode seen = ModelHeadings.forReader( f, model(), reader );
      assertEquals( "Laborbereich", seen.at( "/columns/0/caption" ).asText(), reader );
      // typed by the author: as typed
      assertEquals( "My results", seen.at( "/columns/1/caption" ).asText(), reader );
      // no German name: the model's own
      assertEquals( "Abnormal Results", seen.at( "/columns/2/caption" ).asText(), reader );
      // not a field of the model: as stored
      assertEquals( "Share", seen.at( "/columns/3/caption" ).asText(), reader );
      assertEquals( "Laborwerte", seen.at( "/groups/0/caption" ).asText(), reader );
      // the mark stays, and the stored settings are untouched
      assertTrue( seen.at( "/columns/0/modelLabel" ).asBoolean() );
      assertEquals( "Lab Category", f.at( "/columns/0/caption" ).asText() );
    }
    // an English reader sees them as stored: the same settings
    assertSame( f, ModelHeadings.forReader( f, model(), "en_US" ) );
    assertSame( f, ModelHeadings.forReader( f, null, "de_DE" ) );
  }

  /** "Meridian Clinical" in short: two fields with English and German names, one with English only. */
  public static LogicalModel model() {
    LogicalModel m = new LogicalModel();
    m.setId( "MODEL_1" );
    Category cat = new Category();
    cat.setId( "LAB" );
    cat.addLogicalColumn( column( "LC_CATEGORY", "Lab Category", "Laborbereich" ) );
    cat.addLogicalColumn( column( "LC_RESULTS", "Lab Results", "Laborwerte" ) );
    cat.addLogicalColumn( column( "LC_ABNORMAL", "Abnormal Results", null ) );
    m.addCategory( cat );
    return m;
  }

  private static LogicalColumn column( String id, String en, String de ) {
    LogicalColumn c = new LogicalColumn();
    c.setId( id );
    LocalizedString names = new LocalizedString( "en_US", en );
    if ( de != null ) {
      names.setString( "de", de );
    }
    c.setName( names );
    return c;
  }

  private static JsonNode file( String columns, String groups ) {
    return Json.parse( "{\"kind\":\"report\",\"title\":\"Labs\",\"domain\":\"meridian.xmi\",\"model\":\"MODEL_1\","
      + "\"groups\":[" + groups + "],\"columns\":[" + columns + "],\"options\":{\"template\":\"clean\"}}" );
  }

  private static String col( String id, String column, String caption, String flag ) {
    return "{\"id\":\"" + id + "\",\"column\":\"" + column + "\",\"caption\":\"" + caption + "\",\"dataType\":\"STRING\","
      + "\"summary\":\"NONE\"" + ( flag == null ? "" : ",\"modelLabel\":" + flag ) + "}";
  }

  @Test
  void aReportSavedBeforeFollowsTheModelWhereItsHeadingIsOneOfTheModelsNames() {
    JsonNode f = file( col( "a", "LC_CATEGORY", "Lab Category", null ) + "," + col( "b", "LC_RESULTS", "Laborwerte", null )
      + "," + col( "c", "LC_ABNORMAL", "Out of range", null ), col( "g", "LC_CATEGORY", "Lab Category", null ) );
    JsonNode marked = ModelHeadings.mark( f, model() );
    // English (the default) or German (an author with a German browser): both are the model's
    assertTrue( marked.at( "/columns/0/modelLabel" ).asBoolean() );
    assertTrue( marked.at( "/columns/1/modelLabel" ).asBoolean() );
    assertTrue( marked.at( "/groups/0/modelLabel" ).asBoolean() );
    // typed by the author: kept, and the author is told
    assertFalse( marked.at( "/columns/2/modelLabel" ).asBoolean( true ) );
    List<ObjectNode> kept = ModelHeadings.kept( f, model() );
    assertEquals( 1, kept.size() );
    assertEquals( "{\"part\":\"columns\",\"id\":\"c\",\"column\":\"LC_ABNORMAL\",\"caption\":\"Out of range\"}", kept.get( 0 ).toString() );
    // the file given is never changed
    assertTrue( f.at( "/columns/0/modelLabel" ).isMissingNode() );
  }

  @Test
  void aMarkTheAuthorSavedIsKept() {
    JsonNode f = file( col( "a", "LC_CATEGORY", "Lab Category", "false" ) + "," + col( "b", "LC_RESULTS", "Results (all)", "true" ), "" );
    JsonNode marked = ModelHeadings.mark( f, model() );
    assertFalse( marked.at( "/columns/0/modelLabel" ).asBoolean( true ) );
    assertTrue( marked.at( "/columns/1/modelLabel" ).asBoolean() );
    assertTrue( ModelHeadings.kept( f, model() ).isEmpty(), "marked headings are the author's choice already" );
  }

  @Test
  void fieldsTheModelDoesntHaveNeverFollowIt() {
    // a calculated column, or a field the model no longer has
    JsonNode f = file( col( "u", "unit", "Unit price", "true" ) + "," + col( "x", "LC_GONE", "Gone", null ), "" );
    JsonNode marked = ModelHeadings.mark( f, model() );
    assertFalse( marked.at( "/columns/0/modelLabel" ).asBoolean( true ) );
    assertFalse( marked.at( "/columns/1/modelLabel" ).asBoolean( true ) );
    assertTrue( ModelHeadings.kept( f, model() ).isEmpty() );
  }

  @Test
  void theCompiledReportTakesTheHeadingFromTheDataInTheReadersLanguage() {
    JsonNode f = ModelHeadings.mark( file( col( "a", "LC_CATEGORY", "Lab Category", null ) + "," + col( "c", "LC_ABNORMAL", "Out of range", null ),
      col( "g", "LC_RESULTS", "Lab Results", null ) ), model() );
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, f );

    List<Element> heads = labels( r.getPageHeader() );
    Element following = heads.stream().filter( e -> "Lab Category".equals( value( e ) ) ).findFirst().orElseThrow();
    assertEquals( "LC_CATEGORY", following.getAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.LABEL_FOR ) );
    assertEquals( Boolean.TRUE, following.getAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.ALLOW_METADATA_ATTRIBUTES ) );
    Element typed = heads.stream().filter( e -> "Out of range".equals( value( e ) ) ).findFirst().orElseThrow();
    assertNull( typed.getAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.LABEL_FOR ) );

    // the group's name follows too: "<name>: <value>" as one line
    Element head = ( (RelationalGroup) r.getGroup( 0 ) ).getHeader().getElement( 0 );
    assertEquals( "studio-group-header-0", head.getName() );
    Band line = (Band) head;
    assertTrue( line.getElement( 0 ).getElementType() instanceof LabelType );
    assertEquals( "LC_RESULTS", line.getElement( 0 ).getAttribute( AttributeNames.Wizard.NAMESPACE, AttributeNames.Wizard.LABEL_FOR ) );
    assertTrue( line.getElement( 1 ).getElementType() instanceof MessageType );
    assertEquals( ": $(LC_RESULTS)", value( line.getElement( 1 ) ) );
  }

  @Test
  void whenTheReportRunsTheHeadingIsTheNameTheDataGivesForTheReadersLanguage() throws Exception {
    // the metadata data source gives each field its name in the reader's language (PmdDataFactory); here, German
    JsonNode f = ModelHeadings.mark( file( col( "a", "LC_CATEGORY", "Lab Category", null ) + "," + col( "c", "LC_ABNORMAL", "Out of range", null ),
      col( "g", "LC_RESULTS", "Lab Results", null ) ), model() );
    org.pentaho.reporting.engine.classic.core.util.TypedMetaTableModel data =
      new org.pentaho.reporting.engine.classic.core.util.TypedMetaTableModel( new String[] { "LC_RESULTS", "LC_CATEGORY", "LC_ABNORMAL" },
        new Class<?>[] { String.class, String.class, String.class } );
    String[] german = { "Laborwerte", "Laborbereich", "Auffällige Werte" };
    for ( int i = 0; i < german.length; i++ ) {
      data.setColumnAttribute( i, org.pentaho.reporting.engine.classic.core.MetaAttributeNames.Formatting.NAMESPACE,
        org.pentaho.reporting.engine.classic.core.MetaAttributeNames.Formatting.LABEL, german[ i ] );
    }
    data.addRow( "Chemie", "Blutbild", "2" );
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, f );
    r.setDataFactory( new org.pentaho.reporting.engine.classic.core.TableDataFactory( "default", data ) );
    r.setQuery( "default" );

    String csv = String.join( "\n", GroupLayoutTest.csv( r ) );
    assertTrue( csv.contains( "Laborbereich" ), csv );
    assertTrue( csv.contains( "Laborwerte: Chemie" ), csv );
    assertTrue( csv.contains( "Out of range" ), "a heading the author typed stays: " + csv );
    assertFalse( csv.contains( "Lab Category" ) || csv.contains( "Auffällige" ), csv );
  }

  @Test
  void aTypedGroupNameStaysOneMessage() {
    JsonNode f = ModelHeadings.mark( file( col( "a", "LC_CATEGORY", "Lab Category", null ), col( "g", "LC_RESULTS", "Panel", null ) ), model() );
    MasterReport r = new MasterReport();
    ReportCompiler.layout( r, f );
    Element head = ( (RelationalGroup) r.getGroup( 0 ) ).getHeader().getElement( 0 );
    assertTrue( head.getElementType() instanceof MessageType );
    assertEquals( "Panel: $(LC_RESULTS)", value( head ) );
  }

  private static Object value( Element e ) {
    return e.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.VALUE );
  }

  private static List<Element> labels( Band b ) {
    List<Element> out = new ArrayList<>();
    for ( Element e : b.getElementArray() ) {
      if ( e instanceof Band ) {
        out.addAll( labels( (Band) e ) );
      } else if ( e.getElementType() instanceof LabelType ) {
        out.add( e );
      }
    }
    return out;
  }
}
