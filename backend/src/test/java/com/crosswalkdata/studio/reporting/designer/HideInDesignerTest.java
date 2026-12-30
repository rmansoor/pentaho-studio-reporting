/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.8 (CWBA-237): hiding a band in the designer is saved as Report Designer saves it: a Boolean attribute. */
class HideInDesignerTest {
  static final String NS = DocumentApplier.DESIGNER_NS;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @Test
  void hidingAndShowingABand() throws Exception {
    byte[] blank = BlankReport.create( "Hide" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode details = PaletteInsertTest.details( doc );
    ( (ObjectNode) details.get( "attributes" ) ).putObject( NS ).put( "hideInLayoutGUI", "true" );
    byte[] hidden = DocumentSave.save( blank, doc );
    MasterReport r = DocumentIO.parse( hidden );
    assertEquals( Boolean.TRUE, r.getItemBand().getAttribute( NS, "hideInLayoutGUI" ), "a Boolean, as Report Designer reads it" );
    ObjectNode again = DocumentSaveTest.doc( hidden );
    assertEquals( "true", PaletteInsertTest.details( again ).at( "/attributes" ).get( NS ).get( "hideInLayoutGUI" ).asText() );
    assertNull( DocumentSave.save( hidden, again ) );

    ( (ObjectNode) PaletteInsertTest.details( again ).get( "attributes" ) ).remove( NS );
    MasterReport shown = DocumentIO.parse( DocumentSave.save( hidden, again ) );
    assertNull( shown.getItemBand().getAttribute( NS, "hideInLayoutGUI" ) );
  }
}
