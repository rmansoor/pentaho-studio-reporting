/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Found by the live check on :8090 (Inventory List's report header holds a table of contents, which is a sub-report):
 * a band's contents can change around a sub-report that stays in it; adding or moving one is still refused.
 */
class BandWithSubReportTest {
  static byte[] withSub;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    MasterReport r = DocumentIO.parse( BlankReport.create( "Sub" ) );
    SubReport sub = new SubReport();
    sub.setName( "inline" );
    r.getReportHeader().addElement( sub );
    withSub = DocumentWriter.write( r );
  }

  static ObjectNode header( ObjectNode doc ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> "report-header".equals( n.path( "type" ).asText() ) );
  }

  @Test
  void insertingNextToASubReportSaves() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( withSub );
    ArrayNode kids = (ArrayNode) header( doc ).get( "children" );
    assertEquals( "sub-report", kids.get( 0 ).get( "type" ).asText() );
    PaletteInsertTest.insert( kids, "label", 0 ).put( "id", "new:next-to-sub" );
    MasterReport saved = DocumentIO.parse( DocumentSave.save( withSub, doc ) );
    assertEquals( 2, saved.getReportHeader().getElementCount() );
    assertTrue( saved.getReportHeader().getElement( 0 ) instanceof SubReport, "the sub-report stays where it was" );
    assertEquals( "label", saved.getReportHeader().getElement( 1 ).getElementTypeName() );
  }

  @Test
  void movingASubReportToAnotherBandIsStillRefused() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( withSub );
    ArrayNode kids = (ArrayNode) header( doc ).get( "children" );
    ObjectNode sub = (ObjectNode) kids.remove( 0 );
    ( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ) ).add( sub );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( withSub, doc ) );
  }
}
