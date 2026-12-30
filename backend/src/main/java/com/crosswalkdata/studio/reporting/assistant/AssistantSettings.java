/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.studio.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Supplier;

/**
 * The report assistant's on/off switch (CWBA-1007), off until an administrator turns it on. It sits with the other
 * Studio Reporting settings, outside the plugin folder, so a new plugin version keeps it. The AI provider itself is the
 * one shared by all assistants (CWBA-964); nothing about it is stored here.
 */
public class AssistantSettings {
  public static final String PATH = "system/studio-reporting-settings/assistant.json";

  /** What was saved: on or off, by whom and when. */
  public record State( boolean enabled, String updatedBy, long updatedAt ) {
    static final State OFF = new State( false, null, 0 );
  }

  private final Supplier<Path> file;

  public AssistantSettings() {
    this( () -> Path.of( PentahoSystem.getApplicationContext().getSolutionPath( PATH ) ) );
  }

  public AssistantSettings( Supplier<Path> file ) {
    this.file = file;
  }

  /** Off when nothing was saved or the file can't be read. */
  public State read() {
    Path f = file.get();
    try {
      if ( !Files.exists( f ) ) {
        return State.OFF;
      }
      JsonNode n = Json.parse( Files.readString( f, StandardCharsets.UTF_8 ) );
      return new State( n.path( "enabled" ).asBoolean( false ), Json.text( n, "updatedBy", null ), n.path( "updatedAt" ).asLong( 0 ) );
    } catch ( IOException | RuntimeException e ) {
      return State.OFF;
    }
  }

  /** Saves the switch (the caller has checked the user is an administrator). */
  public State write( boolean enabled, String user, long at ) throws IOException {
    Path f = file.get();
    Files.createDirectories( f.getParent() );
    ObjectNode n = Json.MAPPER.createObjectNode();
    n.put( "enabled", enabled ).put( "updatedBy", user ).put( "updatedAt", at );
    Path tmp = Files.createTempFile( f.getParent(), "assistant", ".tmp" );
    Files.writeString( tmp, n.toString(), StandardCharsets.UTF_8 );
    Files.move( tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
    return new State( enabled, user, at );
  }
}
