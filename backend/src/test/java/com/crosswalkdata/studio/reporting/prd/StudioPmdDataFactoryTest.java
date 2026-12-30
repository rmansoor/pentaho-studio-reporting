/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.LogicalTable;
import org.pentaho.metadata.model.SqlDataSource;
import org.pentaho.metadata.model.SqlPhysicalColumn;
import org.pentaho.metadata.model.SqlPhysicalModel;
import org.pentaho.metadata.model.SqlPhysicalTable;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.model.concept.types.DataType;
import org.pentaho.metadata.model.concept.types.LocalizedString;
import org.pentaho.metadata.model.concept.types.TargetColumnType;
import org.pentaho.metadata.query.model.Order;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.Selection;
import org.pentaho.metadata.query.model.util.QueryXmlHelper;
import org.pentaho.metadata.repository.InMemoryMetadataDomainRepository;
import org.pentaho.metadata.util.XmiParser;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.studio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CWBA-714: an export reads the report's query back with the aggregations it asks for, as the browser runs it, and a
 * .prpt copy's metadata lists them so the stock data source keeps them too.
 */
class StudioPmdDataFactoryTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** One table: COUNTRY lists no aggregations; MRR sums by default and lists SUM and AVERAGE. */
  private static Domain domain() {
    SqlDataSource ds = new SqlDataSource();
    ds.setType( SqlDataSource.DataSourceType.JNDI );
    ds.setDatabaseName( "SaaS" );
    ds.setDialectType( "GENERIC" );
    SqlPhysicalModel pm = new SqlPhysicalModel();
    pm.setId( "PM" );
    pm.setDatasource( ds );
    SqlPhysicalTable pt = new SqlPhysicalTable( pm );
    pt.setId( "PT_ACCOUNT" );
    pt.setTargetTable( "ACCOUNT" );
    pm.getPhysicalTables().add( pt );

    LogicalModel model = new LogicalModel();
    model.setId( "BV_ACCOUNTS" );
    model.setName( new LocalizedString( "en_US", "Accounts" ) );
    model.setPhysicalModel( pm );
    LogicalTable lt = new LogicalTable( model, pt );
    lt.setId( "BT_ACCOUNT" );
    model.addLogicalTable( lt );
    Category cat = new Category( model );
    cat.setId( "BC_ACCOUNT" );
    cat.setName( new LocalizedString( "en_US", "Account" ) );
    model.addCategory( cat );
    cat.addLogicalColumn( column( pt, lt, "COUNTRY", DataType.STRING, null, null ) );
    cat.addLogicalColumn( column( pt, lt, "MRR", DataType.NUMERIC, AggregationType.SUM,
      List.of( AggregationType.SUM, AggregationType.AVERAGE ) ) );

    Domain d = new Domain();
    d.setId( "saas.xmi" );
    d.addPhysicalModel( pm );
    d.addLogicalModel( model );
    d.setLocales( List.of( new org.pentaho.metadata.model.concept.types.LocaleType( "en_US", "English" ) ) );
    return d;
  }

  private static LogicalColumn column( SqlPhysicalTable pt, LogicalTable lt, String id, DataType type,
                                       AggregationType agg, List<AggregationType> list ) {
    SqlPhysicalColumn pc = new SqlPhysicalColumn( pt );
    pc.setId( "PC_" + id );
    pc.setTargetColumn( id );
    pc.setTargetColumnType( TargetColumnType.COLUMN_NAME );
    pc.setDataType( type );
    pt.getPhysicalColumns().add( pc );
    LogicalColumn c = new LogicalColumn();
    c.setId( id );
    c.setName( new LocalizedString( "en_US", id ) );
    c.setLogicalTable( lt );
    c.setPhysicalColumn( pc );
    c.setDataType( type );
    if ( agg != null ) {
      c.setAggregationType( agg );
    }
    if ( list != null ) {
      c.setAggregationList( list );
    }
    lt.addLogicalColumn( c );
    return c;
  }

  /** COUNT_DISTINCT of COUNTRY, NONE of MRR (rows, not its default sum), sorted by AVERAGE of MRR. */
  private static String mql( Domain d ) {
    LogicalModel m = d.getLogicalModels().get( 0 );
    Category cat = m.getCategories().get( 0 );
    Query q = new Query( d, m );
    q.getSelections().add( new Selection( cat, cat.findLogicalColumn( "COUNTRY" ), AggregationType.COUNT_DISTINCT ) );
    q.getSelections().add( new Selection( cat, cat.findLogicalColumn( "MRR" ), AggregationType.NONE ) );
    q.getOrders().add( new Order( new Selection( cat, cat.findLogicalColumn( "COUNTRY" ), AggregationType.COUNT_DISTINCT ),
      Order.Type.DESC ) );
    return new QueryXmlHelper().toXML( q );
  }

  private static InMemoryMetadataDomainRepository repo( Domain d ) throws Exception {
    InMemoryMetadataDomainRepository r = new InMemoryMetadataDomainRepository();
    r.storeDomain( d, true );
    return r;
  }

  @Test
  void theStockReaderDropsUnlistedAggregationsAndOursKeepsThem() throws Exception {
    Domain d = domain();
    String mql = mql( d );
    Query stock = new QueryXmlHelper().fromXML( repo( d ), mql );
    // the bug: a bare COUNTRY, and MRR summed by default
    assertEquals( AggregationType.NONE, stock.getSelections().get( 0 ).getActiveAggregationType() );
    assertEquals( AggregationType.SUM, stock.getSelections().get( 1 ).getActiveAggregationType() );
    assertEquals( AggregationType.NONE, stock.getOrders().get( 0 ).getSelection().getActiveAggregationType() );

    Query kept = new StudioPmdDataFactory.KeepingXmlHelper().fromXML( repo( d ), mql );
    assertEquals( AggregationType.COUNT_DISTINCT, kept.getSelections().get( 0 ).getActiveAggregationType() );
    assertEquals( AggregationType.NONE, kept.getSelections().get( 1 ).getActiveAggregationType() );
    assertEquals( AggregationType.COUNT_DISTINCT, kept.getOrders().get( 0 ).getSelection().getActiveAggregationType() );
    assertEquals( Order.Type.DESC, kept.getOrders().get( 0 ).getType() );
  }

  @Test
  void aCopysMetadataListsWhatTheReportUsesSoTheStockReaderKeepsIt() throws Exception {
    Domain d = domain();
    PmdDataFactory df = new StudioPmdDataFactory();
    df.setQuery( "q", mql( d ), null, null );
    List<String[]> used = StudioPmdDataFactory.aggregations( df );
    assertEquals( 2, used.size() ); // the sort repeats the first selection
    assertArrayEquals( new String[] { "BC_ACCOUNT", "COUNTRY", "COUNT_DISTINCT" }, used.get( 0 ) );
    assertArrayEquals( new String[] { "BC_ACCOUNT", "MRR", "NONE" }, used.get( 1 ) );

    String xmi = new XmiParser().generateXmi( d );
    String listed = StudioPmdDataFactory.withAggregations( xmi, "BV_ACCOUNTS", used );
    Domain copy = new XmiParser().parseXmi( new ByteArrayInputStream( listed.getBytes( StandardCharsets.UTF_8 ) ) );
    copy.setId( d.getId() ); // the platform names a domain on import; the XMI doesn't carry it
    Query read = new QueryXmlHelper().fromXML( repo( copy ), mql( d ) );
    assertEquals( AggregationType.COUNT_DISTINCT, read.getSelections().get( 0 ).getActiveAggregationType() );
    assertEquals( AggregationType.NONE, read.getSelections().get( 1 ).getActiveAggregationType() );
    // MRR keeps its default and its own list, plus NONE
    LogicalColumn mrr = copy.findLogicalModel( "BV_ACCOUNTS" ).findLogicalColumnInCategories( "MRR" );
    assertEquals( AggregationType.SUM, mrr.getAggregationType() );
    assertTrue( mrr.getAggregationList().containsAll( List.of( AggregationType.SUM, AggregationType.AVERAGE, AggregationType.NONE ) ) );
    // the server's domain object is untouched
    assertNull( d.findLogicalModel( "BV_ACCOUNTS" ).findLogicalColumnInCategories( "COUNTRY" ).getAggregationList() );
    // nothing to add: the XMI stays as it was
    assertNull( StudioPmdDataFactory.withAggregations( listed, "BV_ACCOUNTS", used ) );
  }

  @Test
  void theEngineFindsItsDescription() {
    // report processing looks the data source up by class name; unknown names fail the run
    assertEquals( PmdDataFactory.class.getName(), new StudioPmdDataFactory().getMetaData().getName() );
  }

  @Test
  void aCopyNamesTheStockDataSourceWithTheSameQueries() {
    MasterReport r = new MasterReport();
    StudioPmdDataFactory df = new StudioPmdDataFactory();
    df.setDomainId( "saas.xmi" );
    df.setXmiFile( "metadata/saas.xmi" );
    df.setQuery( "main", "<mql/>", null, null );
    df.setQuery( "studio-total|report|C|AVERAGE", "<mql2/>", null, null );
    r.setDataFactory( df );
    StudioPmdDataFactory.forBundle( r );
    PmdDataFactory out = (PmdDataFactory) r.getDataFactory();
    assertSame( PmdDataFactory.class, out.getClass() );
    assertEquals( "saas.xmi", out.getDomainId() );
    assertEquals( "metadata/saas.xmi", out.getXmiFile() );
    assertEquals( java.util.Set.of( "main", "studio-total|report|C|AVERAGE" ), java.util.Set.of( out.getQueryNames() ) );
    assertEquals( "<mql2/>", out.getQuery( "studio-total|report|C|AVERAGE" ) );
  }

  @Test
  void theNoteBeforeSavingNamesTheColumnsACopyWontAddUp() {
    Domain d = domain();
    JsonNode file = Json.parse( "{\"columns\":[{\"column\":\"COUNTRY\",\"caption\":\"Countries\"},"
      + "{\"column\":\"MRR\",\"caption\":\"MRR\"}],\"exec\":{\"query\":{\"model\":\"BV_ACCOUNTS\","
      + "\"columns\":[{\"column\":\"COUNTRY\",\"aggregation\":\"COUNT_DISTINCT\"},{\"column\":\"MRR\",\"aggregation\":\"AVERAGE\"}],"
      + "\"sorts\":[{\"column\":\"COUNTRY\",\"aggregation\":\"COUNT_DISTINCT\",\"dir\":\"DESC\"}]}}}" );
    // MRR lists AVERAGE, so only the countries
    List<String> cols = PrptExporter.unlisted( d, file );
    assertEquals( List.of( "Countries (distinct count)" ), cols );
    String note = PrptExporter.unlistedNote( cols, true );
    assertTrue( note.contains( "Countries (distinct count)" ) && note.contains( "Report Designer" ), note );
    assertFalse( PrptExporter.unlistedNote( cols, false ).contains( "Report Designer" ) );
    assertNull( PrptExporter.unlistedNote( List.of(), true ) );
    assertFalse( StudioPmdDataFactory.listed( d.findLogicalModel( "BV_ACCOUNTS" ).findLogicalColumnInCategories( "COUNTRY" ),
      AggregationType.SUM ) );
  }
}
