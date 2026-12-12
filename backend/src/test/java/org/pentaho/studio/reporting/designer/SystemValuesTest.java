/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RD-4.3: system values (env::) in formulas evaluated in the editor. */
class SystemValuesTest {
  private final Function<String, Object> real = SystemValues.lookup;

  @AfterEach
  void restore() {
    SystemValues.lookup = real;
  }

  @Test
  void theCallersValuesAreAddedExceptTheServersPathAndLists() {
    Map<String, Object> env = Map.of( "username", "suzy", "roles", "Power User,Report Author", "roles-array", new Object[] { "Power User" },
      "solutionRoot", "/opt/pentaho/pentaho-solutions", "serverBaseURL", "http://localhost:8090/pentaho/" );
    SystemValues.lookup = env::get;
    ObjectNode v = SystemValues.addTo( JsonNodeFactory.instance.objectNode().put( "AMOUNT", 3 ) );
    assertEquals( "suzy", v.get( "env::username" ).asText() );
    assertEquals( "Power User,Report Author", v.get( "env::roles" ).asText() );
    assertEquals( "http://localhost:8090/pentaho/", v.get( "env::serverBaseURL" ).asText() );
    assertFalse( v.has( "env::solutionRoot" ), "the server's file-system path isn't shown" );
    assertFalse( v.has( "env::roles-array" ) );
    assertFalse( v.has( "env::locale" ), "no value, no field" );
    assertEquals( 3, v.get( "AMOUNT" ).asInt() );

    ObjectNode r = DesignerFormulas.evaluate( "=IF(FIND(\"Report Author\"; [env::roles]) > 0; \"Hello \" & [env::username]; \"no\")", v );
    assertTrue( r.get( "ok" ).asBoolean(), r.toString() );
    assertEquals( "Hello suzy", r.get( "value" ).asText() );
  }

  @Test
  void givenValuesWinAndOutsideAServerThereAreNone() {
    SystemValues.lookup = n -> {
      throw new NoClassDefFoundError( "org/pentaho/platform/engine/core/system/PentahoSessionHolder" );
    };
    ObjectNode v = SystemValues.addTo( JsonNodeFactory.instance.objectNode().put( "env::username", "joe" ) );
    assertEquals( "joe", v.get( "env::username" ).asText() );
    assertEquals( 1, v.size() );
  }
}
