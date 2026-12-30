/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** RD-0.4 (CWBA-226): a new report opens in the designer with Report Designer's standard bands. */
class BlankReportTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @Test
  void aNewReportOpensWithItsBands() throws Exception {
    ObjectNode doc = DocumentReader.read( DocumentIO.parse( BlankReport.create( "Sales by region" ) ), Locale.US );
    assertEquals( "master-report", doc.at( "/report/type" ).asText() );
    assertEquals( "Sales by region", doc.at( "/report/name" ).asText() );
    java.util.Set<String> types = new java.util.HashSet<>();
    doc.at( "/report/children" ).forEach( c -> types.add( c.get( "type" ).asText() ) );
    assertTrue( types.containsAll( java.util.Set.of( "page-header", "report-header", "relational-group", "report-footer", "page-footer" ) ), types.toString() );
  }

  @Test
  void reservedCharactersInANewNameAreFoundUpFront() {
    java.util.List<Character> reserved = java.util.List.of( '/', '\\', ':', '[', ']', '*', '\'', '"', '|', '\t', '\r', '\n' );
    assertNull( DesignerResource.reserved( "Sales by region.prpt", reserved ) );
    assertEquals( "\":*\"", DesignerResource.reserved( "a:b*c:.prpt", reserved ) );
    assertNotNull( DesignerResource.reserved( "tab\there.prpt", reserved ) );
  }
}
