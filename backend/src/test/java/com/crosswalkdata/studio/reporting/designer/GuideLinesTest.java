/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.5 (CWBA-234): guide lines are saved in the report where Report Designer keeps them, in its format. */
class GuideLinesTest {
  static final String NS = "http://reporting.pentaho.org/namespaces/report-designer/2.0";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @Test
  void guidesOnTheReportAndOnABandSaveAndReadBack() throws Exception {
    byte[] blank = BlankReport.create( "Guides" );
    ObjectNode edited = DocumentSaveTest.doc( blank );
    ObjectNode report = (ObjectNode) edited.get( "report" );
    ObjectNode details = PaletteInsertTest.details( edited );
    ( (ObjectNode) report.get( "attributes" ) ).putObject( NS ).put( "HorizontalGuideLines", "(true,72.0) (false,144.5)" );
    ( (ObjectNode) details.get( "attributes" ) ).putObject( NS ).put( "VerticalGuideLines", "(true,12.0)" );

    byte[] saved = DocumentSave.save( blank, edited );
    MasterReport m = DocumentIO.parse( saved );
    assertEquals( "(true,72.0) (false,144.5)", m.getAttribute( NS, "HorizontalGuideLines" ), "Report Designer reads it here" );
    assertEquals( "(true,12.0)", m.getItemBand().getAttribute( NS, "VerticalGuideLines" ) );
    ObjectNode reopened = DocumentSaveTest.doc( saved );
    assertEquals( "(true,72.0) (false,144.5)", reopened.at( "/report/attributes" ).get( NS ).get( "HorizontalGuideLines" ).asText() );
    assertNull( DocumentSave.save( saved, reopened ), "nothing else changed" );
  }
}
