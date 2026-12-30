/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** RD-13.4 (CWBA-277): scriptable data sources: off by default, administrators only when allowed, never run here. */
class ScriptSourcesTest {
  static byte[] sample;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    sample = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Advanced/ScriptDataSource.prpt" ).toPath() );
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> true;
    ScriptSources.enabled = () -> false;
  }

  @AfterEach
  void ended() {
    ScriptSources.enabled = ScriptSources::fromFile;
    ConnectionRules.admin = () -> false;
  }

  private static ObjectNode scriptSource( ObjectNode doc ) {
    for ( var s : doc.at( "/report/dataSources" ) ) {
      if ( ScriptSources.TYPE.equals( s.path( "class" ).asText() ) ) {
        return (ObjectNode) s;
      }
    }
    return null;
  }

  private static ScriptableDataFactory stored( byte[] prpt ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    for ( DataFactory d : ReportData.sources( r.getDataFactory() ) ) {
      if ( d instanceof ScriptableDataFactory ) {
        return (ScriptableDataFactory) d;
      }
    }
    return null;
  }

  @Test
  void offByDefaultTheSourceIsReadOnlyAndKept() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ObjectNode s = scriptSource( doc );
    assertFalse( s.get( "editable" ).asBoolean() );
    assertEquals( ScriptSources.OFF, s.get( "readOnly" ).asText() );
    assertEquals( "beanshell", s.at( "/script/language" ).asText() );
    assertTrue( s.at( "/script/queries/Query1" ).asText().contains( "TypedTableModel" ) );

    // an edit to the script is refused, even for an administrator
    ( (ObjectNode) s.at( "/script/queries" ) ).put( "Query1", "return null;" );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, doc ) ).getMessage().contains( ScriptSources.OFF ) );
    // so is adding one, deleting it or renaming its query
    ObjectNode added = DocumentSaveTest.doc( sample );
    ObjectNode n = ( (ArrayNode) added.at( "/report/dataSources" ) ).addObject().put( "id", "new:s" ).put( "class", ScriptSources.TYPE );
    n.putArray( "queries" ).add( "Q" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, added ) );
    ObjectNode renamed = DocumentSaveTest.doc( sample );
    ( (ArrayNode) scriptSource( renamed ).get( "queries" ) ).set( 0, "Other" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, renamed ) );

    // another change saves, and the scriptable source is exactly as it was
    ObjectNode other = DocumentSaveTest.doc( sample );
    ObjectNode label = firstLabel( other.get( "report" ) );
    assertNotNull( label, "the sample has a label" );
    label.with( "attributes" ).with( DocumentSaveTest.CORE ).put( "value", "Changed elsewhere" );
    byte[] saved = DocumentSave.save( sample, other );
    assertNotNull( saved );
    assertArrayEquals( entry( sample, "datasources/scriptable-ds.xml" ), entry( saved, "datasources/scriptable-ds.xml" ) );
    ScriptableDataFactory a = stored( sample );
    ScriptableDataFactory b = stored( saved );
    assertEquals( a.getLanguage(), b.getLanguage() );
    assertEquals( a.getScript(), b.getScript() );
    assertEquals( a.getQuery( "Query1" ), b.getQuery( "Query1" ) );
  }

  private static ObjectNode firstLabel( com.fasterxml.jackson.databind.JsonNode n ) {
    if ( n == null ) {
      return null;
    }
    if ( "label".equals( n.path( "type" ).asText() ) && n.isObject() ) {
      return (ObjectNode) n;
    }
    for ( com.fasterxml.jackson.databind.JsonNode c : n.path( "children" ) ) {
      ObjectNode f = firstLabel( c );
      if ( f != null ) {
        return f;
      }
    }
    for ( String band : new String[] { "reportHeader", "pageHeader", "details", "itemBand", "groups", "reportFooter" } ) {
      ObjectNode f = firstLabel( n.get( band ) );
      if ( f != null ) {
        return f;
      }
    }
    return null;
  }

  private static byte[] entry( byte[] zip, String name ) throws Exception {
    try ( var in = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( zip ) ) ) {
      for ( var e = in.getNextEntry(); e != null; e = in.getNextEntry() ) {
        if ( e.getName().equals( name ) ) {
          return in.readAllBytes();
        }
      }
    }
    return null;
  }

  @Test
  void whenAllowedAdministratorsEditAndOthersDont() throws Exception {
    ScriptSources.enabled = () -> true;
    ObjectNode doc = DocumentSaveTest.doc( sample );
    ObjectNode s = scriptSource( doc );
    assertTrue( s.get( "editable" ).asBoolean() );
    ( (ObjectNode) s.get( "script" ) ).put( "language", "groovy" );
    ( (ObjectNode) s.at( "/script/queries" ) ).put( "Query1", "return null" );
    byte[] saved = DocumentSave.save( sample, doc );
    assertEquals( "groovy", stored( saved ).getLanguage() );
    assertEquals( "return null", stored( saved ).getQuery( "Query1" ) );

    // only JavaScript or Groovy, and administrators only
    ObjectNode bad = DocumentSaveTest.doc( sample );
    ( (ObjectNode) scriptSource( bad ).get( "script" ) ).put( "language", "python" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, bad ) );
    ConnectionRules.admin = () -> false;
    ObjectNode notAdmin = DocumentSaveTest.doc( sample );
    assertFalse( scriptSource( notAdmin ).get( "editable" ).asBoolean() );
    ( (ObjectNode) scriptSource( notAdmin ).at( "/script/queries" ) ).put( "Query1", "return null" );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( sample, notAdmin ) ).getMessage().contains( ScriptSources.ADMINS ) );
  }

  @Test
  void theDesignerNeverRunsAScript() throws Exception {
    ScriptSources.enabled = () -> true;
    MasterReport r = DocumentIO.parse( sample );
    String rows = DesignerFields.preview( r, "Query1", 10 ).toString();
    assertFalse( rows.contains( "East" ), rows );
    assertFalse( DesignerFields.QUERYABLE.contains( ScriptSources.TYPE ) );
  }

  @Test
  void theSettingIsReadFromTheServersFilesOnly( @TempDir Path dir ) throws Exception {
    Path f = dir.resolve( "scripting.json" );
    ScriptSources.file = () -> f;
    try {
      assertFalse( ScriptSources.fromFile(), "no file: off" );
      for ( String off : List.of( "{\"enabled\": \"true\"}", "{\"enabled\": 1}", "not json", "{}", "{\"enabled\": false}" ) ) {
        Files.writeString( f, off, StandardCharsets.UTF_8 );
        assertFalse( ScriptSources.fromFile(), off );
      }
      Files.writeString( f, "{\"enabled\": true}", StandardCharsets.UTF_8 );
      assertTrue( ScriptSources.fromFile() );
    } finally {
      ScriptSources.file = () -> org.pentaho.studio.common.ApprovedSources.file().resolveSibling( "scripting.json" );
    }
  }
}
