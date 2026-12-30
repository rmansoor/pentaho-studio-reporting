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
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.file.Files;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** RD-11.1 (CWBA-270): Inventory's table of contents and index edit and render; new ones can be added. */
class TocIndexTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;
  /**
   * Inventory with a table for its database, without its drill-down links (they need the platform) and without the
   * formulas that hide its table of contents and index in HTML, which the preview is.
   */
  static byte[] inventory;
  static byte[] blank;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    blank = BlankReport.create( "Contents" );
    PaletteInsertTest.boot(); // the palette's defaults, for new elements
    MasterReport r = DocumentIO.parse( Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Inventory.prpt" ).toPath() ) );
    DefaultTableModel rows = new DefaultTableModel( new Object[] { "PRODUCTLINE", "PRODUCTCODE", "PRODUCTNAME", "PRODUCTSCALE",
      "PRODUCTVENDOR", "QUANTITYINSTOCK", "BUYPRICE", "MSRP" }, 0 );
    rows.addRow( new Object[] { "Classic Cars", "S10_1949", "1952 Alpine Renault 1300", "1:10", "Classic Metal", 7305, 98.58, 214.3 } );
    rows.addRow( new Object[] { "Motorcycles", "S10_1678", "1969 Harley Davidson Ultimate Chopper", "1:10", "Min Lin", 7933, 48.81, 95.7 } );
    r.setDataFactory( new TableDataFactory( r.getQuery(), rows ) );
    plain( r );
    inventory = DocumentWriter.write( r );
  }

  private static void plain( Element e ) {
    e.setStyleExpression( ElementStyleKeys.HREF_TARGET, null );
    e.setStyleExpression( ElementStyleKeys.VISIBLE, null );
    if ( e instanceof Section ) {
      for ( int i = 0; i < ( (Section) e ).getElementCount(); i++ ) {
        plain( ( (Section) e ).getElement( i ) );
      }
    }
    if ( e instanceof RootLevelBand ) {
      for ( SubReport s : ( (RootLevelBand) e ).getSubReports() ) {
        plain( s );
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

  private static String text( byte[] prpt ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "toc", 0, ReportPreviewTest.PLENTY ) ) {
      StringBuilder all = new StringBuilder();
      ObjectNode first = ReportPreview.render( prpt, null, 0, run, Locale.US );
      all.append( ReportPreviewTest.text( first ) );
      for ( int p = 1; p < first.path( "pages" ).asInt( 1 ); p++ ) {
        all.append( ' ' ).append( ReportPreviewTest.text( ReportPreview.render( prpt, null, p, run, Locale.US ) ) );
      }
      return all.toString();
    }
  }

  static ObjectNode of( JsonNode doc, String type ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> type.equals( n.path( "type" ).asText() ) );
  }

  private static ObjectNode core( ObjectNode n ) {
    ObjectNode a = n.with( "attributes" );
    return a.has( CORE ) ? (ObjectNode) a.get( CORE ) : a.putObject( CORE );
  }

  @Test
  void inventorysTableOfContentsAndIndexAreEditable() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    ObjectNode toc = of( doc, "toc" );
    ObjectNode index = of( doc, "index" );
    assertNotNull( toc );
    assertNotNull( index );
    assertFalse( toc.has( "readOnly" ), toc.path( "readOnly" ).asText() );
    assertFalse( index.has( "readOnly" ) );
    assertEquals( "PRODUCTLINE", core( toc ).path( "group-fields" ).asText(), "a list of fields, as the engine writes it" );
    assertEquals( "PRODUCTNAME", core( index ).path( "data-field" ).asText() );
    assertFalse( toc.at( "/dataSources/0/editable" ).asBoolean(), "its data is shown, not edited" );
    assertEquals( TocIndex.DATA, index.at( "/dataSources/0/readOnly" ).asText() );
    assertNull( DocumentSave.save( inventory, doc ), "read and sent back, nothing changes" );
  }

  @Test
  void theirTabsListTheFieldsTheEngineFillsThemWith() throws Exception {
    MasterReport r = DocumentIO.parse( inventory );
    for ( String[] t : new String[][] { { "toc", "item-title", "item-page", "group-value-0" }, { "index", "item-key", "item-pages" } } ) {
      SubReport sub = find( r, t[ 0 ] );
      assertNotNull( sub, t[ 0 ] );
      String fields = DesignerFields.fields( SubReports.asReport( sub, r ), 1000, null ).toString();
      for ( int i = 1; i < t.length; i++ ) {
        assertTrue( fields.contains( "\"" + t[ i ] + "\"" ), t[ 0 ] + " lists " + t[ i ] + ": " + fields );
      }
    }
  }

  private static SubReport find( Element e, String type ) {
    if ( e instanceof SubReport && type.equals( e.getElementTypeName() ) ) {
      return (SubReport) e;
    }
    java.util.List<Element> kids = new java.util.ArrayList<>();
    if ( e instanceof Section ) {
      for ( int i = 0; i < ( (Section) e ).getElementCount(); i++ ) {
        kids.add( ( (Section) e ).getElement( i ) );
      }
    }
    if ( e instanceof RootLevelBand ) {
      kids.addAll( java.util.Arrays.asList( ( (RootLevelBand) e ).getSubReports() ) );
    }
    for ( Element k : kids ) {
      SubReport f = find( k, type );
      if ( f != null ) {
        return f;
      }
    }
    return null;
  }

  @Test
  void inventorysTableOfContentsAndIndexEditAndRender() throws Exception {
    String before = text( inventory );
    assertTrue( before.contains( "TABLE OF CONTENTS" ) && before.contains( "Classic Cars" ), before );
    assertTrue( before.contains( "INDEX" ) && before.contains( "1952 Alpine Renault 1300" ), before );

    ObjectNode doc = DocumentSaveTest.doc( inventory );
    // the table of contents titles its entries by a formula and shows the title; the index lists product codes, its
    // pages joined by " / "
    ObjectNode toc = of( doc, "toc" );
    core( toc ).put( "title-formula", "=UPPER([PRODUCTLINE])" );
    core( DocumentSaveTest.find( toc, n -> "group-value-0".equals( n.at( "/attributes" ).path( CORE ).path( "field" ).asText() ) ) ).put( "field", "item-title" );
    ObjectNode index = core( of( doc, "index" ) );
    index.put( "data-field", "PRODUCTCODE" );
    index.put( "index-separator", " / " );
    byte[] saved = DocumentSave.save( inventory, doc );
    String after = text( saved );
    assertTrue( after.contains( "CLASSIC CARS" ) && after.contains( "MOTORCYCLES" ), after );
    assertTrue( after.contains( "S10_1949" ) && after.contains( "S10_1678" ), after );
    assertEquals( " / ", core( of( DocumentSaveTest.doc( saved ), "index" ) ).path( "index-separator" ).asText() );

    // levels: a second one
    ObjectNode again = DocumentSaveTest.doc( saved );
    core( of( again, "toc" ) ).put( "group-fields", "PRODUCTLINE, PRODUCTVENDOR" );
    byte[] two = DocumentSave.save( saved, again );
    assertEquals( "PRODUCTLINE,PRODUCTVENDOR", core( of( DocumentSaveTest.doc( two ), "toc" ) ).path( "group-fields" ).asText() );
    String levels = text( two );
    assertTrue( levels.contains( "Classic Metal" ) && levels.contains( "Min Lin" ), "the second level's values are listed: " + levels );
  }

  @Test
  void levelsAndFormulasAreChecked() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( inventory );
    core( of( doc, "toc" ) ).put( "group-fields", "A,B,C,D,E,F,G,H,I,J,K" );
    assertTrue( refused( doc ).contains( "at most 10" ), refused( doc ) );

    doc = DocumentSaveTest.doc( inventory );
    core( of( doc, "toc" ) ).put( "group-fields", "PRODUCTLINE, ," );
    assertTrue( refused( doc ).contains( "field name" ), refused( doc ) );

    doc = DocumentSaveTest.doc( inventory );
    core( of( doc, "toc" ) ).put( "title-formula", "=SINGLEVALUEQUERY(\"q\")" );
    assertTrue( refused( doc ).contains( "not allowed" ), refused( doc ) );

    doc = DocumentSaveTest.doc( inventory );
    core( of( doc, "index" ) ).put( "data-formula", "=NOSUCHFUNCTION([PRODUCTNAME])" );
    assertTrue( refused( doc ).contains( "can't be used" ), refused( doc ) );

    // their data is the engine's
    doc = DocumentSaveTest.doc( inventory );
    of( doc, "toc" ).put( "query", "other" );
    assertTrue( refused( doc ).contains( "can't be changed" ), refused( doc ) );
    doc = DocumentSaveTest.doc( inventory );
    ( (ObjectNode) of( doc, "index" ).at( "/dataSources/0/table/tables/design-time-data" ) ).withArray( "rows" ).addArray().add( "x" ).add( "1" ).add( "" ).add( "k" );
    assertTrue( refused( doc ).contains( "can't be changed" ), refused( doc ) );
  }

  @Test
  void aNewTableOfContentsAndIndexAreAdded() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode toc = SubReportInsertTest.skeleton( "Contents" ).put( "type", "toc" );
    core( toc ).put( "group-fields", "PRODUCTLINE" );
    toc.put( "query", "design-time-data" );
    ObjectNode index = SubReportInsertTest.skeleton( "Index" ).put( "type", "index" );
    core( index ).put( "data-field", "PRODUCTLINE" );
    index.put( "query", "design-time-data" );
    SubReportInsertTest.band( doc, "report-header" ).withArray( "children" ).add( toc );
    SubReportInsertTest.band( doc, "report-footer" ).withArray( "subreports" ).add( index );
    byte[] saved = DocumentSave.save( blank, doc );

    ObjectNode again = DocumentSaveTest.doc( saved );
    ObjectNode t = of( again, "toc" );
    assertEquals( "Contents", t.path( "name" ).asText() );
    assertEquals( "PRODUCTLINE", core( t ).path( "group-fields" ).asText() );
    assertEquals( "design-time-data", t.path( "query" ).asText(), "it keeps the data the engine fills it from" );
    assertNotNull( of( again, "index" ) );
    // a copy of a saved one (its data, its part of the file) is refused; a new one is made from the palette menu
    ObjectNode copy = of( again, "toc" ).deepCopy();
    renumber( copy );
    SubReportInsertTest.band( again, "report-footer" ).withArray( "children" ).add( copy );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( saved, again ) );
    String page = text( saved );
    assertTrue( page.contains( "Sub-report Contents" ) && page.contains( "Sub-report Index" ), page );
  }

  private static void renumber( JsonNode n ) {
    if ( n.has( "id" ) ) {
      ( (ObjectNode) n ).put( "id", "new:c-" + n.get( "id" ).asText() );
    }
    for ( String l : new String[] { "children", "subreports" } ) {
      n.path( l ).forEach( TocIndexTest::renumber );
    }
  }

  private static String refused( ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( inventory, doc ) ).getMessage();
  }
}
