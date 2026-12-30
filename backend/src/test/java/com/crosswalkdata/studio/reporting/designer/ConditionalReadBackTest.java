/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * CWBA-431: the formulas each kind of rule compiles to, kept in the web designer's sources, where conditional.test.ts
 * reads them back to the same rules; and the rules the designer keeps beside them survive a save. When the compiler changes on purpose, run with -Dupdate.fixtures=true and commit.
 */
class ConditionalReadBackTest {
  static final Path FIXTURE = Path.of( "../frontend/src/designer/conditional.compiled.json" );

  static ObjectNode request( String rules, String group, String... groupFields ) {
    ObjectNode req = Json.MAPPER.createObjectNode().put( "field", "AMOUNT" ).put( "format", "#,##0" );
    req.set( "rules", Json.parse( rules ) );
    if ( group != null ) {
      req.put( "group", group );
      ArrayNode g = req.putArray( "groupFields" );
      for ( String f : groupFields ) {
        g.add( f );
      }
    }
    return req;
  }

  static final String RULES_NS = "http://studio.pentaho.org/namespaces/conditional-formatting/1.0";

  @Test
  void theRulesKeptBesideTheFormulasSurviveASaveAndAreReadAgain() throws Exception {
    ConditionalDesignerTest.boot();
    byte[] stored = ConditionalDesignerTest.report();
    String rules = "{\"v\":1,\"rules\":[{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":3,\"percent\":false},\"style\":{\"bold\":true}}],"
      + "\"group\":null,\"formulas\":[\"font-bold\"],\"stamp\":\"0\"}";
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode el = (ObjectNode) PaletteInsertTest.details( doc ).get( "children" ).get( 0 );
    ( (ObjectNode) el.get( "attributes" ) ).putObject( RULES_NS ).put( "rules", rules );
    byte[] saved = DocumentSave.save( stored, doc );
    assertEquals( rules, DocumentIO.parse( saved ).getItemBand().getElement( 0 ).getAttribute( RULES_NS, "rules" ) );
    JsonNode again = PaletteInsertTest.details( DocumentSaveTest.doc( saved ) ).get( "children" ).get( 0 );
    assertEquals( rules, again.at( "/attributes" ).path( RULES_NS ).path( "rules" ).asText() );
  }

  @Test
  void eachKindOfRuleCompilesToTheFormulasTheDesignerReadsBack() throws Exception {
    ConditionalDesignerTest.boot();
    ObjectNode[] cases = {
      request( "[{\"kind\":\"value\",\"op\":\"LT\",\"values\":[0],\"style\":{\"color\":\"#c62828\"}},"
        + "{\"kind\":\"value\",\"op\":\"BETWEEN\",\"values\":[1,5],\"style\":{\"italic\":true}},"
        + "{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":1,\"percent\":false},\"style\":{\"bold\":true,\"background\":\"#fff3cd\"}},"
        + "{\"kind\":\"scale\",\"scale\":{\"low\":\"#fde0dc\",\"high\":\"#c8e6c9\"}},{\"kind\":\"icons\",\"icons\":\"arrows\"}]", null ),
      // the dialog's first rule kept, and Top 3 rows in bold on green
      request( "[{\"kind\":\"value\",\"op\":\"GT\",\"values\":[0],\"style\":{\"color\":\"#2e7d32\"}},"
        + "{\"kind\":\"rank\",\"rank\":{\"dir\":\"top\",\"n\":3,\"percent\":false},\"style\":{\"bold\":true,\"background\":\"#c8e6c9\"}}]", null ),
      // per group, with a quote in the group's name; bottom 25%, and a value rule on the same style after it
      request( "[{\"kind\":\"rank\",\"rank\":{\"dir\":\"bottom\",\"n\":25,\"percent\":true},\"style\":{\"italic\":true,\"color\":\"#1565c0\"}},"
        + "{\"kind\":\"value\",\"op\":\"GTE\",\"values\":[10],\"style\":{\"color\":\"#c62828\"}}]", "by \"name\"", "NAME" ),
    };
    ArrayNode out = Json.MAPPER.createArrayNode();
    byte[] report = ConditionalDesignerTest.report();
    for ( ObjectNode req : cases ) {
      ObjectNode c = out.addObject();
      c.set( "request", req );
      JsonNode compiled = DesignerConditional.compile( req, DocumentIO.parse( report ) );
      ( (ObjectNode) compiled ).remove( "note" );
      c.set( "compiled", compiled );
    }
    String text = Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString( out ) + "\n";
    if ( Boolean.getBoolean( "update.fixtures" ) ) {
      Files.writeString( FIXTURE, text, StandardCharsets.UTF_8 );
    }
    assertEquals( Files.readString( FIXTURE, StandardCharsets.UTF_8 ), text, "the compiler changed: update the fixture and check conditional.test.ts" );
  }
}
