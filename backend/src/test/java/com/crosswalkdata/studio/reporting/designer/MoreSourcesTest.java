/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.ExternalDataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.NumberSequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.PrinterNamesSequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory;
import org.pentaho.reporting.engine.classic.core.util.TypedTableModel;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryBackend;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.CdaQueryEntry;
import org.pentaho.reporting.engine.classic.extensions.datasources.cda.HttpQueryBackend;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-13.3 (CWBA-276): sequence, CDA, external and new olap4j data sources. */
class MoreSourcesTest {
  /** What the stand-in CDA backend was last asked. */
  static String lastPath;
  static String lastId;

  /** A stand-in for the server's own CDA backend: no parameters, one row naming the query it was asked. */
  public static class LocalCda extends CdaQueryBackend {
    @Override
    public TypedTableModel fetchData( DataRow row, String method, Map<String, String> extra ) {
      if ( METHOD_LIST_PARAMETERS.equals( method ) ) {
        return new TypedTableModel( new String[] { PARAM_NAME, PARAM_TYPE, PARAM_DEFAULT_VALUE, PARAM_PATTERN } );
      }
      lastPath = getPath();
      lastId = extra.get( DATA_ACCESS_ID );
      TypedTableModel t = new TypedTableModel( new String[] { "region" }, new Class[] { String.class } );
      t.addRow( "EMEA" );
      return t;
    }
  }

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    CdaSources.localBackend = () -> LocalCda.class;
    MdxSources.approvedCatalogs = () -> List.of( "SteelWheels" );
    MdxSources.catalogJndi = name -> name.equals( "SteelWheels" ) ? "SampleData" : null;
    lastPath = null;
    lastId = null;
  }

  @AfterEach
  void ended() {
    CdaSources.localBackend = () -> null;
  }

  /** A blank report with one new source added through the document, saved. */
  private static byte[] withSource( String cls, String part, ObjectNode body, String... queries ) throws Exception {
    byte[] blank = BlankReport.create( "More" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode s = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject().put( "id", "new:x" ).put( "class", cls ).put( "label", "x" );
    ArrayNode qs = s.putArray( "queries" );
    for ( String q : queries ) {
      qs.add( q );
    }
    if ( part != null ) {
      s.set( part, body );
    }
    if ( queries.length > 0 ) {
      doc.with( "report" ).put( "query", queries[ 0 ] );
    }
    return DocumentSave.save( blank, doc );
  }

  private static DataFactory last( MasterReport r ) {
    List<DataFactory> all = ReportData.sources( r.getDataFactory() );
    return all.get( all.size() - 1 );
  }

  private static ObjectNode lastDoc( byte[] prpt ) throws Exception {
    ArrayNode a = (ArrayNode) DocumentSaveTest.doc( prpt ).at( "/report/dataSources" );
    return (ObjectNode) a.get( a.size() - 1 );
  }

  private static ObjectNode numbers( int limit ) {
    ObjectNode b = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    b.putObject( "queries" ).putObject( "Numbers" ).put( "kind", "number" ).put( "start", "5" ).put( "step", "5" ).put( "limit", limit ).put( "ascending", true );
    return b;
  }

  @Test
  void aNumberSequenceIsMadeAndRuns() throws Exception {
    byte[] saved = withSource( SequenceSources.TYPE, "sequence", numbers( 3 ), "Numbers" );
    ObjectNode s = lastDoc( saved );
    assertTrue( s.get( "editable" ).asBoolean() );
    assertEquals( "number", s.at( "/sequence/queries/Numbers/kind" ).asText() );
    assertEquals( 3, s.at( "/sequence/queries/Numbers/limit" ).asInt() );
    String rows = DesignerFields.preview( DocumentIO.parse( saved ), "Numbers", 10 ).toString();
    assertTrue( rows.contains( "15" ) && rows.contains( "5" ), rows );
  }

  @Test
  void sequencesAreBounded() throws Exception {
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> withSource( SequenceSources.TYPE, "sequence", numbers( SequenceSources.MAX_ROWS + 1 ), "Numbers" ) )
      .getMessage().contains( "rows" ) );
    ObjectNode other = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    other.putObject( "queries" ).putObject( "P" ).put( "kind", "printers" );
    assertThrows( DocumentApplier.Refused.class, () -> withSource( SequenceSources.TYPE, "sequence", other, "P" ) );

    // a stored source of another kind, or a longer sequence: not run, and read-only
    SequenceDataFactory df = new SequenceDataFactory();
    NumberSequence big = new NumberSequence();
    big.setParameter( "limit", 5_000_000 );
    df.addSequence( "Big", big );
    df.addSequence( "Printers", new PrinterNamesSequence() );
    DataFactory run = DesignerFields.flatten( df ).get( 0 );
    assertInstanceOf( SequenceSources.Checked.class, run );
    assertTrue( assertThrows( ReportDataFactoryException.class, () -> run.queryData( "Big", null ) ).getMessage().contains( "at most" ) );
    assertThrows( ReportDataFactoryException.class, () -> run.queryData( "Printers", null ) );
    assertFalse( ReportData.editable( df ) );
  }

  private static ObjectNode cda( String path ) {
    ObjectNode b = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    b.put( "path", path );
    ObjectNode q = b.putObject( "queries" ).putObject( "Regions" ).put( "id", "regions" );
    q.putArray( "parameters" ).addObject().put( "field", "REGION" ).put( "name", "region" );
    return b;
  }

  @Test
  void aCdaSourceRunsOnTheServersOwnCdaPlugin() throws Exception {
    byte[] saved = withSource( CdaSources.TYPE, "cda", cda( "/public/sales/orders.cda" ), "Regions" );
    ObjectNode s = lastDoc( saved );
    assertTrue( s.get( "editable" ).asBoolean() );
    assertFalse( s.at( "/cda/remote" ).asBoolean() );
    assertEquals( "region", s.at( "/cda/queries/Regions/parameters/0/name" ).asText() );
    MasterReport r = DocumentIO.parse( saved );
    CdaDataFactory stored = (CdaDataFactory) last( r );
    assertTrue( stored.isUseLocalCall() );
    assertNull( stored.getBaseUrl() );
    String rows = DesignerFields.preview( r, "Regions", 10 ).toString();
    assertTrue( rows.contains( "EMEA" ), rows );
    assertEquals( "/public/sales/orders.cda", lastPath );
    assertEquals( "regions", lastId );
  }

  @Test
  void cdaNeverCallsAnotherServer() throws Exception {
    for ( String bad : new String[] { "http://elsewhere/x.cda", "sales.cda", "/public/../etc/x.cda", "/public/x.xml", "//host/x.cda" } ) {
      assertThrows( DocumentApplier.Refused.class, () -> withSource( CdaSources.TYPE, "cda", cda( bad ), "Regions" ), bad );
    }
    ObjectNode remote = cda( "/public/sales/orders.cda" ).put( "remote", true );
    assertThrows( DocumentApplier.Refused.class, () -> withSource( CdaSources.TYPE, "cda", remote, "Regions" ) );

    // a stored source that names another server: read-only and not run
    CdaDataFactory df = new CdaDataFactory();
    df.setSugarMode( true );
    df.setPath( "/public/sales/orders.cda" );
    df.setBaseUrl( "http://elsewhere:8080/pentaho" );
    df.setQueryEntry( "Regions", new CdaQueryEntry( "Regions", "regions" ) );
    assertFalse( ReportData.editable( df ) );
    DataFactory run = DesignerFields.flatten( df ).get( 0 );
    assertInstanceOf( CdaSources.Checked.class, run );
    assertThrows( ReportDataFactoryException.class, () -> run.initialize( null ) );
    assertThrows( ReportDataFactoryException.class, () -> run.queryData( "Regions", null ) );
    assertNull( lastId, "the backend was never asked" );

    // without the server's own backend (or with the HTTP one), nothing runs
    df.setBaseUrl( null );
    CdaSources.localBackend = () -> null;
    assertThrows( ReportDataFactoryException.class, () -> DesignerFields.flatten( df ).get( 0 ).initialize( null ) );
    CdaSources.localBackend = () -> HttpQueryBackend.class;
    assertThrows( ReportDataFactoryException.class, () -> DesignerFields.flatten( df ).get( 0 ).initialize( null ) );
  }

  @Test
  void anExternalSourceHasNoQueries() throws Exception {
    byte[] saved = withSource( ReportData.EXTERNAL, null, null );
    assertInstanceOf( ExternalDataFactory.class, last( DocumentIO.parse( saved ) ) );
    assertTrue( lastDoc( saved ).get( "external" ).asBoolean() );
    assertThrows( DocumentApplier.Refused.class, () -> withSource( ReportData.EXTERNAL, null, null, "Q" ) );
  }

  private static ObjectNode olap( String catalog ) {
    ObjectNode b = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    b.put( "family", "olap4j" ).put( "mode", "banded" ).put( "catalog", catalog );
    b.putObject( "texts" ).put( "Sales", "SELECT {[Measures].[Sales]} ON COLUMNS FROM [SteelWheelsSales]" );
    return b;
  }

  @Test
  void anOlap4jSourceGetsTheServersConnection() throws Exception {
    byte[] saved = withSource( MdxSources.OLAP4J.get( "banded" ), "mdx", olap( "SteelWheels" ), "Sales" );
    DataFactory df = last( DocumentIO.parse( saved ) );
    Object[] c = ConnectionRules.embedded( df );
    assertEquals( MdxSources.OLAP4J_DRIVER, c[ 0 ] );
    assertEquals( "jdbc:mondrian:DataSource=SampleData;Catalog=mondrian:/SteelWheels", c[ 1 ] );
    assertEquals( "SteelWheels", MdxSources.olap4jCatalog( df ) );
    assertNull( ConnectionRules.runReason( df ) );
    ObjectNode s = lastDoc( saved );
    assertEquals( "SteelWheels", s.at( "/mdx/catalog" ).asText() );
    assertTrue( s.at( "/mdx/texts/Sales" ).asText().contains( "SteelWheelsSales" ) );
  }

  @Test
  void anOlap4jConnectionIsNeverTypedIn() throws Exception {
    assertThrows( DocumentApplier.Refused.class, () -> withSource( MdxSources.OLAP4J.get( "banded" ), "mdx", olap( "Other" ), "Sales" ) );
    for ( String typed : new String[] { "url", "driver", "server" } ) {
      ObjectNode b = olap( "SteelWheels" ).put( typed, "jdbc:xmla:Server=http://elsewhere/xmla" );
      assertThrows( DocumentApplier.Refused.class, () -> withSource( MdxSources.OLAP4J.get( "banded" ), "mdx", b, "Sales" ), typed );
    }
    // a catalog without a usable JNDI data source
    MdxSources.catalogJndi = name -> "Sample;Jdbc=jdbc:h2:mem:x";
    assertThrows( DocumentApplier.Refused.class, () -> withSource( MdxSources.OLAP4J.get( "banded" ), "mdx", olap( "SteelWheels" ), "Sales" ) );

    // saved on an approved catalog; once it isn't approved (or the URL is changed elsewhere), it isn't run
    MdxSources.catalogJndi = name -> "SampleData";
    DataFactory df = last( DocumentIO.parse( withSource( MdxSources.OLAP4J.get( "banded" ), "mdx", olap( "SteelWheels" ), "Sales" ) ) );
    MdxSources.approvedCatalogs = List::of;
    assertNotNull( ConnectionRules.runReason( df ) );
    MdxSources.approvedCatalogs = () -> List.of( "SteelWheels" );
    MdxSources.catalogJndi = name -> "OtherData";
    assertNotNull( ConnectionRules.runReason( df ), "the catalog's data source changed" );
  }
}
