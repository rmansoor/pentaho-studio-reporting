/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-2.1 (CWBA-239): every visible style key and attribute of the palette's elements can be set from the property
 * sheet and comes back the same after a save; values go through the converters of their declared types.
 */
class PropertyRoundTripTest {
  static ObjectNode md;
  static Map<String, JsonNode> styles = new HashMap<>();

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    md = DesignerMetadata.get( Locale.US );
    md.get( "styles" ).forEach( s -> styles.put( s.get( "name" ).asText(), s ) );
  }

  static boolean visible( JsonNode n ) {
    return !n.path( "hidden" ).asBoolean() && !n.path( "deprecated" ).asBoolean();
  }

  /** A value of a type, as the property sheet sends it; null for a type it shows read-only. */
  static String sample( JsonNode n, String name ) {
    if ( n.has( "values" ) ) {
      JsonNode v = n.get( "values" );
      return v.get( v.size() - 1 ).asText();
    }
    if ( n.has( "suggestions" ) && n.get( "suggestions" ).size() > 0 ) {
      return n.get( "suggestions" ).get( 0 ).asText();
    }
    String type = n.path( "type" ).asText();
    switch ( type ) {
      case "java.lang.Boolean": return "true";
      case "java.lang.Float":
      case "java.lang.Double": return n.path( "wholeNumbers" ).asBoolean() ? "12" : "12.5";
      case "java.lang.Integer":
      case "java.lang.Short":
      case "java.lang.Number":
      case "java.lang.Long": return "11";
      case "java.awt.Color": return "#123456";
      case "java.lang.String": return name.contains( "font" ) ? "Serif" : "text " + name;
      default: return null;
    }
  }

  static JsonNode element( String type ) {
    for ( JsonNode e : md.get( "elements" ) ) {
      if ( e.get( "name" ).asText().equals( type ) ) {
        return e;
      }
    }
    throw new IllegalStateException( type );
  }

  @Test
  void everyVisibleStyleAndAttributeOfThePaletteRoundTrips() throws Exception {
    int checked = 0;
    List<String> skipped = new ArrayList<>();
    for ( String type : WebEditable.PALETTE ) {
      JsonNode meta = element( type );
      byte[] blank = BlankReport.create( "Props" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), type, 0 );
      ObjectNode st = (ObjectNode) el.get( "styles" );
      Map<String, String> wantStyles = new HashMap<>();
      for ( JsonNode s : meta.get( "styles" ) ) {
        JsonNode sm = styles.get( s.asText() );
        if ( sm == null || !visible( sm ) || sm.has( "notSaved" ) ) {
          continue;
        }
        String v = sample( sm, s.asText() );
        if ( v == null ) {
          skipped.add( type + " style " + s.asText() + " (" + sm.path( "type" ).asText() + ")" );
          continue;
        }
        st.put( s.asText(), v );
        wantStyles.put( s.asText(), v );
      }
      ObjectNode attrs = (ObjectNode) el.get( "attributes" );
      Map<String, String> wantAttrs = new HashMap<>();
      for ( JsonNode a : meta.get( "attributes" ) ) {
        String ns = a.get( "namespace" ).asText();
        String name = a.get( "name" ).asText();
        if ( !visible( a ) || a.path( "restricted" ).asBoolean() || a.path( "computed" ).asBoolean() || ns.endsWith( "/internal" )
          || "name".equals( name ) || "Resource".equals( a.path( "role" ).asText() ) ) {
          continue;
        }
        String v = sample( a, name );
        if ( v == null ) {
          skipped.add( type + " attribute " + name + " (" + a.path( "type" ).asText() + ")" );
          continue;
        }
        ( attrs.has( ns ) ? (ObjectNode) attrs.get( ns ) : attrs.putObject( ns ) ).put( name, v );
        wantAttrs.put( ns + "|" + name, v );
      }
      ObjectNode reopened = DocumentSaveTest.doc( DocumentSave.save( blank, doc ) );
      JsonNode got = PaletteInsertTest.details( reopened ).get( "children" ).get( 0 );
      for ( Map.Entry<String, String> w : wantStyles.entrySet() ) {
        assertEquals( norm( w.getValue() ), norm( got.get( "styles" ).path( w.getKey() ).asText( null ) ), type + " style " + w.getKey() );
        checked++;
      }
      for ( Map.Entry<String, String> w : wantAttrs.entrySet() ) {
        String[] k = w.getKey().split( "\\|" );
        assertEquals( norm( w.getValue() ), norm( got.get( "attributes" ).path( k[ 0 ] ).path( k[ 1 ] ).asText( null ) ), type + " attribute " + k[ 1 ] );
        checked++;
      }
    }
    System.out.println( "property round trip: " + checked + " values checked; shown read-only: " + skipped );
    assertTrue( checked > 500, "checked " + checked );
  }

  /** Numbers as the engine writes them (12.5, 11 or 11.0) and colours in either case compare equal. */
  static String norm( String v ) {
    if ( v == null ) {
      return null;
    }
    try {
      return String.valueOf( Double.parseDouble( v ) );
    } catch ( NumberFormatException e ) {
      return v.toLowerCase( Locale.ROOT );
    }
  }

  @Test
  void enumStylesListTheirChoices() {
    assertTrue( styles.get( "alignment" ).has( "values" ), "h-align has its choices" );
    List<String> v = new ArrayList<>();
    styles.get( "alignment" ).get( "values" ).forEach( x -> v.add( x.asText() ) );
    assertTrue( v.contains( "left" ) && v.contains( "center" ) && v.contains( "right" ), v.toString() );
    assertTrue( styles.get( "border-top-style" ).has( "values" ) );
  }

  @Test
  void rawHtmlAndScriptAttributesAreReadOnly() throws Exception {
    JsonNode label = element( "label" );
    int restricted = 0;
    for ( JsonNode a : label.get( "attributes" ) ) {
      if ( a.path( "restricted" ).asBoolean() ) {
        restricted++;
        assertFalse( WebEditable.HTML_EDITABLE.contains( a.get( "name" ).asText() ), a.toString() );
      }
    }
    assertTrue( restricted >= 10, "the html event handlers and raw content: " + restricted );
    for ( String name : new String[] { "onclick", "extra-raw-content" } ) {
      byte[] blank = BlankReport.create( "Props" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
      ( (ObjectNode) el.get( "attributes" ) ).putObject( "http://reporting.pentaho.org/namespaces/engine/attributes/html" ).put( name, "<script>alert(1)</script>" );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), name );
    }
  }

  @Test
  void valuesThatAreNotOfTheirTypeAreRefused() throws Exception {
    for ( String[] bad : new String[][] { { "font-size", "big" }, { "paint", "not a colour" }, { "min-width", "12px" }, { "font-bold", "maybe" }, { "alignment", "sideways" } } ) {
      byte[] blank = BlankReport.create( "Props" );
      ObjectNode doc = DocumentSaveTest.doc( blank );
      ObjectNode el = PaletteInsertTest.insert( (ArrayNode) PaletteInsertTest.details( doc ).withArray( "children" ), "label", 0 );
      ( (ObjectNode) el.get( "styles" ) ).put( bad[ 0 ], bad[ 1 ] );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( blank, doc ), bad[ 0 ] + "=" + bad[ 1 ] );
    }
  }
}
