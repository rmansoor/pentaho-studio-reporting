/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-10.3 (CWBA-269): a report's texts per language are edited with the report and previewed in a language. */
class BundleTextsTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;
  /** Inventory without its database: its header, with the resource labels, still prints. */
  static byte[] inventory;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Inventory.prpt" ).toPath() ) );
    r.setDataFactory( new TableDataFactory( r.getQuery(), new DefaultTableModel( new Object[] { "PRODUCTLINE" }, 0 ) ) );
    noLinks( r ); // its drill-down links need the platform

    inventory = DocumentWriter.write( r );
  }

  private static void noLinks( Element e ) {
    e.setStyleExpression( ElementStyleKeys.HREF_TARGET, null );
    if ( e instanceof Section ) {
      for ( int i = 0; i < ( (Section) e ).getElementCount(); i++ ) {
        noLinks( ( (Section) e ).getElement( i ) );
      }
    }
    if ( e instanceof RootLevelBand ) {
      for ( SubReport s : ( (RootLevelBand) e ).getSubReports() ) {
        noLinks( s );
      }
    }
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
  }

  @AfterEach
  void ended() {
    assertEquals( 0, PreviewRun.running(), "every run is ended" );
  }

  private static ArrayNode files( JsonNode doc ) {
    return (ArrayNode) doc.get( BundleResources.FIELD );
  }

  private static JsonNode file( JsonNode doc, String path ) {
    for ( JsonNode f : files( doc ) ) {
      if ( path.equals( f.path( "path" ).asText() ) ) {
        return f;
      }
    }
    return null;
  }

  private static String text( byte[] prpt, Locale locale ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "texts", 0, ReportPreviewTest.PLENTY ) ) {
      // the page writes letters beyond ASCII as entities
      return ReportPreviewTest.text( ReportPreview.render( prpt, null, 0, run, locale ) )
        .replace( "&uuml;", "\u00fc" ).replace( "&Egrave;", "\u00c8" ).replace( "&#39;", "'" ).replace( "&apos;", "'" );
    }
  }

  @Test
  void inventorysTextsAreListedAsTheEngineReadsThem() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    JsonNode en = file( doc, "InventoryList.properties" ).get( BundleTexts.FIELD );
    // in the file's order; "Test" is a line of its own there: a key with an empty text
    assertEquals( List.of( "EntityTitle", "Test", "reportTitle", "dateTitle" ), List.copyOf( iterable( en ) ), en.toString() );
    assertEquals( "Detail Inventory Report", en.get( "reportTitle" ).asText() );
    // not UTF-8, so read as ISO-8859-1, as the engine reads it: the sample's byte 0xC8 is an È there
    assertEquals( "Rapport d'Inventaire de D\u00c8tail", file( doc, "InventoryList_fr.properties" ).get( BundleTexts.FIELD ).get( "reportTitle" ).asText() );
    assertNull( DocumentSave.save( inventory, doc ), "texts sent back as they are change nothing: the files keep their comments" );
  }

  private static List<String> iterable( JsonNode o ) {
    List<String> out = new java.util.ArrayList<>();
    o.fieldNames().forEachRemaining( out::add );
    return out;
  }

  @Test
  void inventorysResourceLabelsEditAndPreviewInGermanShowsTheGermanTexts() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    // a new key in the default file, and a German file with the report's keys
    ( (ObjectNode) file( doc, "InventoryList.properties" ).get( BundleTexts.FIELD ) ).put( "warehouse", "Main warehouse" );
    ObjectNode de = files( doc ).addObject().put( "path", "InventoryList_de.properties" );
    de.putObject( BundleTexts.FIELD ).put( "EntityTitle", "Zentraleinkauf" ).put( "reportTitle", "Detaillierter Bestandsbericht" )
      .put( "warehouse", "Hauptlager M\u00fcnchen" );
    // the label that showed EntityTitle now shows the new key
    ObjectNode label = DocumentSaveTest.find( doc.get( "report" ), n -> "resource-label".equals( n.path( "type" ).asText() )
      && "EntityTitle".equals( n.at( "/attributes" ).path( CORE ).path( "value" ).asText() ) );
    ( (ObjectNode) label.get( "attributes" ).get( CORE ) ).put( "value", "warehouse" );

    byte[] saved = DocumentSave.save( inventory, doc );
    Map<String, byte[]> zip = BundleResourcesTest.zip( saved );
    String written = new String( zip.get( "InventoryList_de.properties" ), StandardCharsets.US_ASCII );
    assertTrue( written.contains( "warehouse=Hauptlager M\\u00FCnchen" ), written );
    assertNotNull( zip.get( "InventoryList_fr.properties" ), "the other files are kept" );
    ObjectNode again = DocumentSaveTest.doc( saved );
    assertEquals( "Hauptlager M\u00fcnchen", file( again, "InventoryList_de.properties" ).get( BundleTexts.FIELD ).get( "warehouse" ).asText() );

    String german = text( saved, Locale.GERMAN );
    assertTrue( german.contains( "Detaillierter Bestandsbericht" ) && german.contains( "Hauptlager M\u00fcnchen" ), german );
    assertFalse( german.contains( "Detail Inventory Report" ), german );
    String french = text( saved, Locale.FRENCH );
    assertTrue( french.contains( "Rapport d'Inventaire de D\u00c8tail" ), french );
    assertTrue( french.contains( "Main warehouse" ), "a key the French file lacks comes from the default file: " + french );
    assertFalse( text( inventory, Locale.GERMAN ).contains( "Detaillierter" ), "before the save there are no German texts" );
  }

  @Test
  void textsAreCheckedAndWrittenSoTheyReadBackTheSame() {
    Map<String, String> t = new LinkedHashMap<>();
    t.put( "a key", " leading space" );
    t.put( "x=y", "#not a comment" );
    t.put( "lines", "one\ntwo\\three" );
    t.put( "umlaut", "\u00fc \u20ac" );
    t.put( "empty", "" );
    byte[] b = BundleTexts.write( t );
    assertEquals( t, BundleTexts.parse( b ) );
    for ( byte x : b ) {
      assertTrue( x > 0 && x < 0x7f, "plain ASCII" );
    }

    ObjectNode doc;
    try {
      doc = DocumentSaveTest.doc( inventory );
    } catch ( Exception e ) {
      throw new AssertionError( e );
    }
    for ( String[] bad : new String[][] { { "a\nb", "x" }, { " lead", "x" }, { "", "x" } } ) {
      ObjectNode d = doc.deepCopy();
      ( (ObjectNode) file( d, "InventoryList.properties" ).get( BundleTexts.FIELD ) ).put( bad[ 0 ], bad[ 1 ] );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, d ), bad[ 0 ] );
    }
    ObjectNode notText = doc.deepCopy();
    ( (ObjectNode) file( notText, "InventoryList.properties" ).get( BundleTexts.FIELD ) ).put( "n", 1 );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, notText ) );
    ObjectNode badName = doc.deepCopy();
    files( badName ).addObject().put( "path", "../x.properties" ).putObject( BundleTexts.FIELD ).put( "k", "v" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, badName ) );
    ObjectNode notABundle = doc.deepCopy();
    files( notABundle ).addObject().put( "path", "images/x.png" ).putObject( BundleTexts.FIELD ).put( "k", "v" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, notABundle ), "texts make only resource bundles" );
  }

  @Test
  void aPreviewLanguageIsALanguageCode() {
    assertNull( ReportPreview.locale( "" ) );
    assertEquals( Locale.GERMAN, ReportPreview.locale( "de" ) );
    assertEquals( new Locale( "de", "AT" ), ReportPreview.locale( "de_AT" ) );
    for ( String bad : new String[] { "de-AT", "../x", "DE", "de_at", "deutsch" } ) {
      assertThrows( Json.BadRequest.class, () -> ReportPreview.locale( bad ), bad );
    }
  }
}
