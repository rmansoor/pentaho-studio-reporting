/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.BandedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.DenormalizedMDXDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.JndiDataSourceProvider;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.4 (CWBA-248): the Mondrian (MDX) editor. Top N Analysis's query edits and saves; the catalog is chosen from
 * the approved ones (its JNDI data source comes with it); the mode switches between banded, denormalized and legacy
 * keeping the connection and queries; writing MDX needs the permission, an approved catalog and the guard.
 */
class MdxEditorTest {
  static byte[] topN;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    topN = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Top N Analysis.prpt" ).toPath() );
  }

  @BeforeEach
  void author() {
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    MdxSources.approvedCatalogs = () -> List.of( "SteelWheels", "SampleData" );
    MdxSources.catalogJndi = name -> name.equals( "SampleData" ) ? "SampleDataJNDI" : "SampleData";
  }

  @AfterEach
  void reset() {
    author();
  }

  static ObjectNode mdx( ObjectNode doc ) {
    return (ObjectNode) doc.at( "/report/dataSources/0/mdx" );
  }

  static DataFactory sourceOf( byte[] prpt ) throws Exception {
    return ReportData.sources( DocumentIO.parse( prpt ).getDataFactory() ).get( 0 );
  }

  static String refusal( ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( topN, doc ) ).getMessage();
  }

  static String text( ObjectNode doc ) {
    return mdx( doc ).at( "/texts/TopNMDX" ).asText();
  }

  @Test
  void topNOpens() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    JsonNode src = doc.at( "/report/dataSources/0" );
    assertEquals( BandedMDXDataFactory.class.getName(), src.get( "class" ).asText() );
    JsonNode m = src.get( "mdx" );
    assertEquals( "mondrian", m.get( "family" ).asText() );
    assertEquals( "banded", m.get( "mode" ).asText() );
    assertEquals( "steelwheels", m.get( "catalog" ).asText(), "the design-time file's name stands for the catalog" );
    assertEquals( "../steelwheels.mondrian.xml", m.get( "cubeFile" ).asText() );
    assertEquals( "SampleData", m.get( "jndi" ).asText() );
    assertTrue( m.at( "/texts/TopNMDX" ).asText().contains( "Parameter(\"TopCount\", NUMERIC, 10" ) );
    assertEquals( "SteelWheels", MdxSources.approved( "steelwheels" ) );
  }

  @Test
  void topNsQueryEditsAndSaves() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    String edited = text( doc ).replace( "Parameter(\"TopCount\", NUMERIC, 10", "Parameter(\"TopCount\", NUMERIC, 5" );
    ( (ObjectNode) mdx( doc ).get( "texts" ) ).put( "TopNMDX", edited );
    byte[] saved = DocumentSave.save( topN, doc );
    AbstractMDXDataFactory df = (AbstractMDXDataFactory) sourceOf( saved );
    assertEquals( edited, ( (BandedMDXDataFactory) df ).getQuery( "TopNMDX" ) );
    assertEquals( "../steelwheels.mondrian.xml", df.getCubeFileProvider().getDesignTimeFile(), "the connection is kept" );
  }

  @Test
  void writingMdxNeedsThePermissionAnApprovedCatalogAndTheGuard() throws Exception {
    String base = text( DocumentSaveTest.doc( topN ) );
    ConnectionRules.mayWriteQueries = () -> false;
    ObjectNode doc = DocumentSaveTest.doc( topN );
    ( (ObjectNode) mdx( doc ).get( "texts" ) ).put( "TopNMDX", base + " " );
    assertTrue( refusal( doc ).contains( "Write Report Queries" ) );
    ConnectionRules.mayWriteQueries = () -> true;
    MdxSources.approvedCatalogs = List::of;
    assertTrue( refusal( doc ).contains( "isn't approved" ) );
    MdxSources.approvedCatalogs = () -> List.of( "SteelWheels" );
    for ( String bad : new String[] { "DRILLTHROUGH SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales]",
      "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE Parameter(\"Undeclared\", STRING, \"x\")",
      "SELECT ${sLine} ON COLUMNS FROM [SteelWheelsSales]" } ) {
      ObjectNode d = DocumentSaveTest.doc( topN );
      ( (ObjectNode) mdx( d ).get( "texts" ) ).put( "TopNMDX", bad );
      assertNotNull( refusal( d ), bad );
    }
    // administrators aren't held to the guard
    ConnectionRules.admin = () -> true;
    ObjectNode d = DocumentSaveTest.doc( topN );
    ( (ObjectNode) mdx( d ).get( "texts" ) ).put( "TopNMDX", "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales] WHERE Parameter(\"Other\", STRING, \"x\")" );
    assertNotNull( DocumentSave.save( topN, d ) );
  }

  @Test
  void theModeSwitchesKeepingTheConnectionAndQueries() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    ObjectNode src = (ObjectNode) doc.at( "/report/dataSources/0" );
    src.put( "class", DenormalizedMDXDataFactory.class.getName() );
    mdx( doc ).put( "mode", "denormalized" );
    byte[] saved = DocumentSave.save( topN, doc );
    DataFactory df = sourceOf( saved );
    assertEquals( DenormalizedMDXDataFactory.class, df.getClass() );
    assertEquals( text( DocumentSaveTest.doc( topN ) ), ( (DenormalizedMDXDataFactory) df ).getQuery( "TopNMDX" ) );
    assertEquals( "../steelwheels.mondrian.xml", ( (AbstractMDXDataFactory) df ).getCubeFileProvider().getDesignTimeFile() );
    assertEquals( "SampleData", MdxSources.jndiOf( ( (AbstractMDXDataFactory) df ).getDataSourceProvider() ) );
    assertEquals( "denormalized", mdx( DocumentSaveTest.doc( saved ) ).get( "mode" ).asText() );
    // not to another type
    doc = DocumentSaveTest.doc( topN );
    ( (ObjectNode) doc.at( "/report/dataSources/0" ) ).put( "class", org.pentaho.reporting.engine.classic.core.TableDataFactory.class.getName() );
    assertTrue( refusal( doc ).contains( "type" ) );
  }

  @Test
  void theCatalogIsAnApprovedOneWithItsDataSource() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    mdx( doc ).put( "catalog", "SampleData" );
    AbstractMDXDataFactory df = (AbstractMDXDataFactory) sourceOf( DocumentSave.save( topN, doc ) );
    assertEquals( "SampleData", df.getCubeFileProvider().getCubeConnectionName() );
    assertEquals( "SampleDataJNDI", MdxSources.jndiOf( df.getDataSourceProvider() ) );
    doc = DocumentSaveTest.doc( topN );
    mdx( doc ).put( "catalog", "Finance" );
    assertTrue( refusal( doc ).contains( "isn't approved" ) );
    // the connection follows the catalog; it isn't set directly
    doc = DocumentSaveTest.doc( topN );
    mdx( doc ).put( "jndi", "Other" );
    assertTrue( refusal( doc ).contains( "catalog" ) );
    doc = DocumentSaveTest.doc( topN );
    mdx( doc ).put( "globalScript", "groovy" );
    assertTrue( refusal( doc ).contains( "scripts" ) );
  }

  /** CWBA-815: a catalog's DataSource is read as Mondrian reads its connect string. */
  @Test
  void theCatalogsDataSourceIsUnquoted() {
    assertEquals( "Healthcare", MdxSources.dataSourceOf( "Provider=mondrian;DataSource=\"Healthcare\"" ) );
    assertEquals( "SampleData", MdxSources.dataSourceOf( "Provider=mondrian; DataSource=SampleData;EnableXmla=false" ) );
    assertEquals( "a;b", MdxSources.dataSourceOf( "datasource=\"a;b\";Provider=mondrian" ) );
    assertEquals( "say \"hi\"", MdxSources.dataSourceOf( "DataSource=\"say \"\"hi\"\"\"" ) );
    assertNull( MdxSources.dataSourceOf( "Provider=mondrian" ) );
    assertNull( MdxSources.dataSourceOf( null ) );
  }

  /** CWBA-815: a source added in the browser is sent without the cubeFile and jndi the server reads back; that isn't a change. */
  @Test
  void aSourceSentWithoutItsConnectionKeepsIt() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    mdx( doc ).remove( "cubeFile" );
    mdx( doc ).remove( "jndi" );
    mdx( doc ).with( "texts" ).put( "TopNMDX", text( doc ) + " " );
    AbstractMDXDataFactory df = (AbstractMDXDataFactory) sourceOf( DocumentSave.save( topN, doc ) );
    assertEquals( text( doc ), ( (org.pentaho.reporting.engine.classic.extensions.datasources.mondrian.AbstractNamedMDXDataFactory) df ).getQuery( "TopNMDX" ) );
    assertEquals( MdxSources.jndiOf( ( (AbstractMDXDataFactory) sourceOf( topN ) ).getDataSourceProvider() ), MdxSources.jndiOf( df.getDataSourceProvider() ) );
  }

  /** CWBA-815: a report saved with the quoted name takes the plain one at its next save. */
  @Test
  void aQuotedDataSourceIsRepairedOnTheNextSave() throws Exception {
    MdxSources.catalogJndi = name -> name.equals( "SampleData" ) ? "\"SampleDataJNDI\"" : "SampleData"; // as before the fix
    ObjectNode doc = DocumentSaveTest.doc( topN );
    mdx( doc ).put( "catalog", "SampleData" );
    byte[] quoted = DocumentSave.save( topN, doc );
    assertEquals( "\"SampleDataJNDI\"", MdxSources.jndiOf( ( (AbstractMDXDataFactory) sourceOf( quoted ) ).getDataSourceProvider() ) );
    author();
    ObjectNode next = DocumentSaveTest.doc( quoted );
    mdx( next ).with( "texts" ).put( "TopNMDX", text( next ) + " " );
    AbstractMDXDataFactory df = (AbstractMDXDataFactory) sourceOf( DocumentSave.save( quoted, next ) );
    assertEquals( "SampleDataJNDI", MdxSources.jndiOf( df.getDataSourceProvider() ) );
  }

  @Test
  void newMdxSources() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( topN );
    ObjectNode n = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject();
    n.put( "id", "new:1" ).put( "class", BandedMDXDataFactory.class.getName() ).putArray( "queries" ).add( "Sales" );
    ObjectNode m = n.putObject( "mdx" ).put( "mode", "banded" ).put( "catalog", "SteelWheels" );
    m.putObject( "texts" ).put( "Sales", "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales]" );
    m.putObject( "scripts" );
    byte[] saved = DocumentSave.save( topN, doc );
    MasterReport r = DocumentIO.parse( saved );
    BandedMDXDataFactory added = (BandedMDXDataFactory) ReportData.sources( r.getDataFactory() ).get( 2 );
    assertEquals( "SteelWheels", added.getCubeFileProvider().getCubeConnectionName() );
    assertTrue( added.getQuery( "Sales" ).startsWith( "SELECT" ) );
    m.put( "catalog", "Finance" );
    assertTrue( refusal( doc ).contains( "approved catalog" ) );
  }

  @Test
  void theTestRunUsesTheRules() throws Exception {
    MasterReport r = DocumentIO.parse( topN );
    assertTrue( DesignerFields.test( r, "d0", "TopNMDX", "DRILLTHROUGH SELECT 1" ).get( "error" ).asText().contains( "SELECT" ) );
    MdxSources.approvedCatalogs = List::of;
    assertTrue( DesignerFields.test( r, "d0", "TopNMDX", "SELECT {} ON COLUMNS FROM [SteelWheelsSales]" ).get( "error" ).asText().contains( "isn't approved" ) );
    ConnectionRules.mayWriteQueries = () -> false;
    assertThrows( SecurityException.class, () -> DesignerFields.test( r, "d0", "TopNMDX", "SELECT 1" ) );
  }

  /** RD-3.4: olap4j's embedded connections follow the engine's olapReason (ported). */
  @Test
  void olap4jConnectionsFollowThePolicy() {
    ConnectionRules.policy = com.crosswalkdata.studio.reporting.sources.JdbcPolicy::defaults;
    com.crosswalkdata.studio.reporting.designer.olap4j.DriverConnectionProvider p =
      new com.crosswalkdata.studio.reporting.designer.olap4j.DriverConnectionProvider();
    p.setUrl( "jdbc:mondrian:Jdbc='jdbc:h2:mem:x;INIT=RUNSCRIPT FROM ''http://evil''';Catalog=mondrian:/SteelWheels" );
    com.crosswalkdata.studio.reporting.designer.olap4j.BandedMDXDataFactory df =
      new com.crosswalkdata.studio.reporting.designer.olap4j.BandedMDXDataFactory( p );
    assertNotNull( ConnectionRules.runReason( df ) );
    p.setUrl( "jdbc:mondrian:Jdbc=jdbc:postgresql://db/sales;Catalog=mondrian:/SteelWheels" );
    assertNull( ConnectionRules.runReason( df ) );
    p.setUrl( "jdbc:mondrian:Jdbc=jdbc:postgresql://db/sales;DynamicSchemaProcessor=com.evil.P" );
    assertNotNull( ConnectionRules.runReason( df ) );
  }

  /** CWBA-1346: a new MDX source, as the document sends it before Apply. */
  static ObjectNode unsavedMdx( String catalog ) {
    ObjectNode n = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
    n.put( "id", "new:1" ).put( "class", BandedMDXDataFactory.class.getName() ).putArray( "queries" ).add( "Sales" ).add( "Other" );
    ObjectNode m = n.putObject( "mdx" ).put( "mode", "banded" ).put( "catalog", catalog );
    m.putObject( "texts" ).put( "Sales", "" ).put( "Other", "this one isn't checked: only the query being run is" );
    m.putObject( "scripts" );
    return n;
  }

  /** The error of a test run that got as far as running its query (no catalog is set up here). */
  static boolean reachedTheRun( ObjectNode out ) {
    String e = out.path( "error" ).asText( "" );
    return !e.contains( "Save the report first" ) && !e.contains( "approved" ) && !e.contains( "SELECT" ) && !e.contains( "script" )
      && !e.contains( "rename one" );
  }

  @Test
  void aNewMdxSourceRunsBeforeSavingWithEveryCheckOfASavedOne() throws Exception {
    MasterReport r = DocumentIO.parse( topN );
    int before = ReportData.sources( r.getDataFactory() ).size();
    String mdx = "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales]";
    ObjectNode out = DesignerFields.test( r, "new:1", "Sales", mdx, null, null, unsavedMdx( "SteelWheels" ) );
    assertTrue( reachedTheRun( out ), out.toString() );
    assertEquals( before, ReportData.sources( r.getDataFactory() ).size() ); // nothing saved
    // the catalog must be approved now, on the server
    assertTrue( DesignerFields.test( r, "new:1", "Sales", mdx, null, null, unsavedMdx( "Finance" ) ).get( "error" ).asText().contains( "approved catalog" ) );
    // the query guard: one SELECT, no DRILLTHROUGH, for authors who aren't administrators
    for ( String bad : new String[] { "DRILLTHROUGH SELECT {} ON COLUMNS FROM [SteelWheelsSales]", "DROP CUBE [SteelWheelsSales]" } ) {
      String e = DesignerFields.test( r, "new:1", "Sales", bad, null, null, unsavedMdx( "SteelWheels" ) ).path( "error" ).asText( "" );
      assertTrue( e.contains( "SELECT" ), bad + ": " + e );
    }
    // no scripts from the web
    ObjectNode scripted = unsavedMdx( "SteelWheels" );
    scripted.with( "mdx" ).with( "scripts" ).put( "Sales", "return 1" );
    assertTrue( DesignerFields.test( r, "new:1", "Sales", mdx, null, null, scripted ).get( "error" ).asText().contains( "script" ) );
    // a name another source answers
    assertTrue( DesignerFields.test( r, "new:1", "TopNMDX", mdx, null, null, unsavedMdx( "SteelWheels" ) ).get( "error" ).asText().contains( "rename one" ) );
    // the permission
    ConnectionRules.mayWriteQueries = () -> false;
    assertThrows( SecurityException.class, () -> DesignerFields.test( r, "new:1", "Sales", mdx, null, null, unsavedMdx( "SteelWheels" ) ) );
  }
}
