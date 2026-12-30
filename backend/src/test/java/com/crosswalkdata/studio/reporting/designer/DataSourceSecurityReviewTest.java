/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DefaultCubeFileProvider;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.JndiDataSourceProvider;

import java.io.File;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.6 (CWBA-250): the refusals the data source security review found untested (docs/security/rd3-data-sources.md
 * lists every row of the matrix and the tests that cover it).
 */
class DataSourceSecurityReviewTest {
  static byte[] pie;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    pie = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Charts/Pie.prpt" ).toPath() );
  }

  /** Secrets: Oracle URLs carry user/password@host; the password is masked like other URL secrets. */
  @Test
  void oracleUrlPasswordsAreMasked() {
    assertEquals( "jdbc:oracle:thin:scott/" + SqlSources.HIDDEN + "@db:1521/orcl", SqlSources.redact( "jdbc:oracle:thin:scott/tiger@db:1521/orcl" ) );
    assertEquals( "jdbc:oracle:oci:app/" + SqlSources.HIDDEN + "@prod", SqlSources.redact( "jdbc:oracle:oci:app/s3cr/et@prod" ) );
    assertEquals( "jdbc:oracle:thin:@db:1521/orcl", SqlSources.redact( "jdbc:oracle:thin:@db:1521/orcl" ), "no credentials: unchanged" );
  }

  /** Secrets: a Mondrian source's JDBC password never reaches the document. */
  @Test
  void mondrianJdbcPasswordsStayOnTheServer() {
    MasterReport r = new MasterReport();
    BandedMDXDataFactory df = new BandedMDXDataFactory();
    df.setDataSourceProvider( new JndiDataSourceProvider( "SampleData" ) );
    df.setCubeFileProvider( new DefaultCubeFileProvider( null, "SteelWheels" ) );
    df.setJdbcUser( "olap" );
    df.setJdbcPassword( "olapsecret" );
    df.setQuery( "q", "SELECT {} ON COLUMNS FROM [SteelWheelsSales]", null, null );
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( df );
    r.setDataFactory( c );
    String doc = DocumentReader.read( r, java.util.Locale.US ).toString();
    assertFalse( doc.contains( "olapsecret" ), doc );
  }

  /** Bounds (review of #60): a table holds at most 2 million characters in all. */
  @Test
  void aTableHasACharacterBudget() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( pie );
    ObjectNode t = (ObjectNode) doc.at( "/report/dataSources/0/table/tables/Query 1" );
    ArrayNode cols = t.putArray( "columns" );
    cols.addObject().put( "name", "Text" ).put( "type", "java.lang.String" );
    ArrayNode rows = t.putArray( "rows" );
    String big = "x".repeat( TableSources.MAX_CELL );
    for ( int i = 0; i <= TableSources.MAX_CHARS / TableSources.MAX_CELL; i++ ) {
      rows.addArray().add( big );
    }
    String why = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( pie, doc ) ).getMessage();
    assertTrue( why.contains( "characters in all" ), why );
  }

  /**
   * Scripting stays read-only: a scripting data source can't be added from the web while scripting is off (RD-13.4). A PDI source (RD-13.1)
   * only by an administrator, under the transformation policy (KettleSourcesTest).
   */
  @Test
  void scriptingAndPdiSourcesCantBeAdded() throws Exception {
    ConnectionRules.admin = () -> false;
    for ( String cls : new String[] { "org.pentaho.reporting.engine.classic.extensions.datasources.scriptable.ScriptableDataFactory",
      "org.pentaho.reporting.engine.classic.extensions.datasources.kettle.KettleDataFactory",
      "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.NamedStaticDataFactory" } ) {
      ObjectNode doc = DocumentSaveTest.doc( pie );
      ObjectNode n = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject();
      n.put( "id", "new:x" ).put( "class", cls ).putArray( "queries" ).add( "q" );
      String why = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( pie, doc ) ).getMessage();
      assertTrue( why.contains( cls.endsWith( "KettleDataFactory" ) ? KettleSources.ADMINS : cls.endsWith( "ScriptableDataFactory" ) ? ScriptSources.OFF : "can't be added" ), cls + ": " + why );
    }
  }
}
