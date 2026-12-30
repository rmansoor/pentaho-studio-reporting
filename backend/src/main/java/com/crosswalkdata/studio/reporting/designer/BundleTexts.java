/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * The texts of a resource bundle (RD-10.3, CWBA-269): the keys and texts of one {@code .properties} file, in the order
 * the file has them, as the document lists them ({@code "texts": {key: text}}) and as a save writes them back.
 * <p>
 * A file reads as the engine reads it ({@link java.util.PropertyResourceBundle}: UTF-8, or ISO-8859-1 when it isn't
 * UTF-8). A save writes plain ASCII with {@code \}{@code uXXXX} for every other character, which both read the same.
 */
final class BundleTexts {
  static final String FIELD = "texts";
  static final int MAX_KEY = 200;
  static final int MAX_TEXT = 10_000;
  /** What a language part of a file name or a preview's language looks like: de, de_AT, pt_BR. */
  static final Pattern LOCALE = Pattern.compile( "[a-z]{2,3}(_[A-Z]{2})?" );
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private BundleTexts() {
  }

  /** The keys and texts of a file, in its order; null when it isn't a resource bundle. */
  static Map<String, String> parse( byte[] bytes ) {
    String text;
    try {
      text = StandardCharsets.UTF_8.newDecoder().onMalformedInput( CodingErrorAction.REPORT )
        .onUnmappableCharacter( CodingErrorAction.REPORT ).decode( ByteBuffer.wrap( bytes ) ).toString();
    } catch ( CharacterCodingException e ) {
      text = new String( bytes, StandardCharsets.ISO_8859_1 );
    }
    Map<String, String> out = new LinkedHashMap<>();
    Properties ordered = new Properties() {
      private static final long serialVersionUID = 1L;

      @Override
      public synchronized Object put( Object key, Object value ) {
        out.remove( key ); // a key given twice counts where it is last, as its text does
        out.put( (String) key, (String) value );
        return super.put( key, value );
      }
    };
    try {
      ordered.load( new StringReader( text ) );
    } catch ( IOException | IllegalArgumentException e ) {
      return null;
    }
    return out;
  }

  static ObjectNode json( Map<String, String> texts ) {
    ObjectNode o = F.objectNode();
    texts.forEach( o::put );
    return o;
  }

  /** The texts a save sends, checked: an object of non-empty keys and plain texts. */
  static Map<String, String> fromJson( JsonNode texts, String where ) {
    if ( !texts.isObject() ) {
      throw new Refused( where + ": the texts must be an object of keys and texts" );
    }
    Map<String, String> out = new LinkedHashMap<>();
    for ( Iterator<Map.Entry<String, JsonNode>> it = texts.fields(); it.hasNext(); ) {
      Map.Entry<String, JsonNode> e = it.next();
      String key = e.getKey();
      if ( key.isBlank() || key.length() > MAX_KEY || !key.equals( key.strip() ) || hasControl( key ) ) {
        throw new Refused( where + ": a key must be 1 to " + MAX_KEY + " characters, without spaces at either end or line breaks" );
      }
      if ( !e.getValue().isTextual() ) {
        throw new Refused( where + ": the text of " + key + " must be a string" );
      }
      String value = e.getValue().asText();
      if ( value.length() > MAX_TEXT || value.indexOf( '\0' ) >= 0 ) {
        throw new Refused( where + ": the text of " + key + " is too long or has binary content" );
      }
      out.put( key, value );
    }
    return out;
  }

  private static boolean hasControl( String s ) {
    return s.chars().anyMatch( c -> c < 0x20 || c == 0x7f );
  }

  /** The file for the texts, in their order. */
  static byte[] write( Map<String, String> texts ) {
    StringBuilder b = new StringBuilder();
    texts.forEach( ( k, v ) -> {
      escape( b, k, true );
      b.append( '=' );
      escape( b, v, false );
      b.append( '\n' );
    } );
    return b.toString().getBytes( StandardCharsets.US_ASCII );
  }

  private static void escape( StringBuilder b, String s, boolean key ) {
    for ( int i = 0; i < s.length(); i++ ) {
      char c = s.charAt( i );
      switch ( c ) {
        case '\\':
          b.append( "\\\\" );
          break;
        case '\n':
          b.append( "\\n" );
          break;
        case '\r':
          b.append( "\\r" );
          break;
        case '\t':
          b.append( "\\t" );
          break;
        case '\f':
          b.append( "\\f" );
          break;
        case ' ':
          b.append( key || i == 0 ? "\\ " : " " );
          break;
        case '=':
        case ':':
        case '#':
        case '!':
          if ( key || i == 0 ) {
            b.append( '\\' );
          }
          b.append( c );
          break;
        default:
          if ( c < 0x20 || c > 0x7e ) {
            b.append( String.format( "\\u%04X", (int) c ) );
          } else {
            b.append( c );
          }
      }
    }
  }
}
