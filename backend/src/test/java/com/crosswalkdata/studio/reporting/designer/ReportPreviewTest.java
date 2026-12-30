/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.ContentType;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.filter.types.TextFieldType;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JndiConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.ParameterAttributeNames;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import com.crosswalkdata.studio.reporting.sources.JdbcPolicy;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** RD-7.1 (CWBA-259): the preview shows the unsaved document, and runs only what a save and the designer's rules allow. */
class ReportPreviewTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
    ClassicEngineBoot.getInstance().getEditableConfig()
      .setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.JdbcPolicy.TrustEmbeddedDatabases", "true" );
  }

  @BeforeEach
  void author() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.approvedJndi = n -> n.equals( "SampleData" );
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    MdxSources.approvedCatalogs = List::of;
  }

  @AfterEach
  void ended() {
    author();
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
    assertEquals( 0, PreviewRun.running(), "every run is ended" );
  }

  static Element element( org.pentaho.reporting.engine.classic.core.metadata.ElementType type, String attribute, Object value ) {
    Element e = new Element();
    e.setElementType( type );
    e.setAttribute( CORE, attribute, value );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, 200f );
    e.getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 20f );
    return e;
  }

  /** The same, lower in its band: HTML output leaves out elements that overlap. */
  static Element below( Element e ) {
    e.getStyle().setStyleProperty( ElementStyleKeys.POS_Y, 40f );
    return e;
  }

  static TableDataFactory rows( String query, int n ) {
    DefaultTableModel t = new DefaultTableModel( new String[] { "NAME" }, 0 );
    for ( int i = 0; i < n; i++ ) {
      t.addRow( new Object[] { "row" + i + "." } );
    }
    return new TableDataFactory( query, t );
  }

  /** A title, and one line a row. */
  static MasterReport report( int rows ) {
    MasterReport r = new MasterReport();
    r.setDataFactory( rows( "q", rows ) );
    r.setQuery( "q" );
    r.getReportHeader().addElement( element( new LabelType(), "value", "Stored title" ) );
    r.getItemBand().addElement( element( new TextFieldType(), "field", "NAME" ) );
    return r;
  }

  /** Only against an endless run: the preview's own limit of 60 seconds can pass on a busy machine, or while it sleeps. */
  static final long PLENTY = 15 * 60_000L;

  static ObjectNode render( byte[] prpt, JsonNode values, int page ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "test", 0, PLENTY ) ) {
      return ReportPreview.render( prpt, values, page, run );
    }
  }

  static ObjectNode render( MasterReport r ) throws Exception {
    return render( DocumentWriter.write( r ), null, 0 );
  }

  static String refused( MasterReport r ) {
    return assertThrows( DocumentApplier.Refused.class, () -> render( r ) ).getMessage();
  }

  static String text( ObjectNode out ) {
    return out.path( "html" ).asText().replaceAll( "(?s)<title.*?</title>|<style.*?</style>|<[^>]+>", " " ).replace( "&nbsp;", " " ).replaceAll( "\\s+", " " ).trim();
  }

  @Test
  void showsUnsavedEditsPageByPage() throws Exception {
    byte[] stored = DocumentWriter.write( report( 200 ) );
    byte[] before = stored.clone();
    ObjectNode doc = DocumentSaveTest.doc( stored );
    ObjectNode label = DocumentSaveTest.find( doc.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
    ( (ObjectNode) label.get( "attributes" ).get( CORE ) ).put( "value", "Edited, not saved" );
    byte[] edited = ReportPreview.edited( stored, doc );

    ObjectNode first = render( edited, null, 0 );
    assertTrue( text( first ).contains( "Edited, not saved" ) && text( first ).contains( "row0." ), text( first ) );
    assertFalse( text( first ).contains( "Stored title" ) );
    int pages = first.get( "pages" ).asInt();
    assertTrue( pages > 2, "pages: " + pages );
    ObjectNode second = render( edited, null, 1 );
    assertEquals( 1, second.get( "page" ).asInt() );
    assertFalse( text( second ).contains( "row0." ), "one page at a time" );
    ObjectNode past = render( edited, null, 99 );
    assertEquals( pages - 1, past.get( "page" ).asInt(), "past the end: the last page" );
    assertTrue( text( past ).contains( "row199." ) );
    assertArrayEquals( before, stored );
    assertEquals( 0, first.get( "notes" ).size(), first.get( "notes" ).toString() );
  }

  @Test
  void aNewEmptyReportPreviews() throws Exception {
    ObjectNode out = render( BlankReport.create( "New" ), null, 0 );
    assertTrue( out.has( "html" ) && out.get( "pages" ).asInt() >= 0, out.toString() );
  }

  /** The preview goes through the save itself, so each edit a save refuses is refused with the same words. */
  @Test
  void refusesTheEditsASaveRefuses() throws Exception {
    MasterReport r = report( 2 );
    r.getReportHeader().addElement( element( new ContentType(), "value", null ) );
    SQLReportDataFactory sql = new SQLReportDataFactory( new JndiConnectionProvider( "SampleData", null, null ) );
    sql.setQuery( "s", "SELECT 1 AS A FROM T", null, null );
    var sources = new org.pentaho.reporting.engine.classic.core.CompoundDataFactory();
    sources.add( r.getDataFactory() );
    sources.add( sql );
    r.setDataFactory( sources );
    byte[] stored = DocumentWriter.write( r );
    ImageValues.resolver = h -> new java.net.InetAddress[] { address( "10.0.0.5" ) };
    Map<String, Consumer<ObjectNode>> edits = new TreeMap<>();
    BiConsumer<String, String> attributeExpression = ( name, json ) -> edits.put( name, d -> {
      ObjectNode l = DocumentSaveTest.find( d.get( "report" ), n -> "label".equals( n.path( "type" ).asText() ) );
      ( (ObjectNode) l.get( "attributeExpressions" ) ).putObject( CORE ).set( "value", Json.parse( json ) );
    } );
    attributeExpression.accept( "script", "{\"class\":\"org.pentaho.reporting.engine.classic.core.modules.misc.bsf.BSFExpression\",\"properties\":{\"expression\":\"1\"}}" );
    attributeExpression.accept( "any class", "{\"class\":\"java.io.File\",\"properties\":{}}" );
    attributeExpression.accept( "query formula",
      "{\"class\":\"org.pentaho.reporting.engine.classic.core.function.FormulaExpression\",\"properties\":{\"formula\":\"=SINGLEVALUEQUERY(\\\"q\\\")\"}}" );
    edits.put( "private image", d -> {
      ObjectNode i = DocumentSaveTest.find( d.get( "report" ), n -> "content".equals( n.path( "type" ).asText() ) );
      ( (ObjectNode) i.with( "attributes" ) ).with( CORE ).put( "value", "http://intranet/logo.png" );
    } );
    edits.put( "DELETE", d -> ( (ObjectNode) d.at( "/report/dataSources/1/sql/texts" ) ).put( "s", "DELETE FROM T" ) );
    edits.put( "file function", d -> ( (ObjectNode) d.at( "/report/dataSources/1/sql/texts" ) ).put( "s", "SELECT LOAD_FILE('/etc/passwd') AS A FROM T" ) );
    edits.put( "connection", d -> ( (ObjectNode) d.at( "/report/dataSources/1/sql/connection" ) ).put( "name", "Payroll" ) );
    try {
      for ( Map.Entry<String, Consumer<ObjectNode>> e : edits.entrySet() ) {
        ObjectNode doc = DocumentSaveTest.doc( stored );
        e.getValue().accept( doc );
        String save = assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ), e.getKey() ).getMessage();
        String preview = assertThrows( DocumentApplier.Refused.class, () -> ReportPreview.edited( stored, doc ), e.getKey() ).getMessage();
        assertEquals( save, preview );
      }
      // without the permission, changing a query's text is refused too
      ConnectionRules.mayWriteQueries = () -> false;
      ObjectNode doc = DocumentSaveTest.doc( stored );
      ( (ObjectNode) doc.at( "/report/dataSources/1/sql/texts" ) ).put( "s", "SELECT 2 AS A FROM T" );
      assertTrue( assertThrows( DocumentApplier.Refused.class, () -> ReportPreview.edited( stored, doc ) ).getMessage().contains( "permission" ) );
    } finally {
      ImageValues.resolver = PreviewImagesTest.RESOLVER;
    }
  }

  static java.net.InetAddress address( String ip ) {
    try {
      return java.net.InetAddress.getByName( ip );
    } catch ( java.net.UnknownHostException e ) {
      throw new IllegalArgumentException( e );
    }
  }

  /** What was in the file before: scripts, sources the designer doesn't run, queries its rules refuse. Never run. */
  @Test
  void refusesWhatTheFileAlreadyHolds() throws Exception {
    Map<String, String> why = new TreeMap<>();
    for ( String f : new String[] { "Advanced/ScriptDataSource", "Advanced/XML controls JDBC", "Advanced/LineChartwPostProcessor-Marker",
      "Advanced/Advanced JDBC Data Source" } ) {
      byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, f + ".prpt" ).toPath() );
      why.put( f, assertThrows( DocumentApplier.Refused.class, () -> render( prpt, null, 0 ), f ).getMessage() );
    }
    assertTrue( why.get( "Advanced/ScriptDataSource" ).contains( "doesn't run" ), why.toString() );
    assertTrue( why.get( "Advanced/LineChartwPostProcessor-Marker" ).contains( "script" ), why.toString() );

    assertTrue( why.get( "Advanced/Advanced JDBC Data Source" ).contains( "data source, which the web designer doesn't run" ), why.toString() );

    MasterReport formula = report( 1 );
    FormulaExpression x = new FormulaExpression();
    x.setName( "peek" );
    x.setFormula( "=SINGLEVALUEQUERY(\"q\")" );
    formula.addExpression( x );
    assertTrue( refused( formula ).contains( "not allowed on the web" ) );

    // an unapproved connection, a query the guard refuses, a scripted query; in the report or in a sub-report
    for ( Object[] c : new Object[][] { { "Payroll", "SELECT 1 AS A FROM T", null, "isn't approved" },
      { "SampleData", "DELETE FROM T", null, "SELECT" }, { "SampleData", "SELECT 1 AS A FROM T", "return query", "script" } } ) {
      SQLReportDataFactory sql = new SQLReportDataFactory( new JndiConnectionProvider( (String) c[ 0 ], null, null ) );
      sql.setQuery( "s", (String) c[ 1 ], c[ 2 ] == null ? null : "groovy", (String) c[ 2 ] );
      MasterReport main = report( 1 );
      main.setDataFactory( sql );
      main.setQuery( "s" );
      assertTrue( refused( main ).contains( (String) c[ 3 ] ), refused( main ) );
      MasterReport parent = report( 1 );
      SubReport sub = new SubReport();
      sub.setDataFactory( sql.derive() );
      sub.setQuery( "s" );
      parent.getReportFooter().addSubReport( sub );
      assertTrue( refused( parent ).contains( (String) c[ 3 ] ), refused( parent ) );
    }
  }

  /** Expressions that are attribute values, where a chart keeps its data collector: the engine runs those as well. */
  @Test
  void refusesScriptsInAttributeValues() {
    org.pentaho.reporting.engine.classic.core.modules.misc.bsf.BSFExpression script = new org.pentaho.reporting.engine.classic.core.modules.misc.bsf.BSFExpression();
    for ( Object value : new Object[] { script, new Object[] { script } } ) {
      MasterReport r = report( 1 );
      SubReport sub = new SubReport();
      sub.getReportHeader().addElement( element( new LabelType(), "value", "x" ) );
      sub.getReportHeader().getElement( 0 ).setAttribute( "http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0", "primary-dataset-expression", value );
      r.getReportFooter().addSubReport( sub );
      assertTrue( assertThrows( DocumentApplier.Refused.class, () -> PreviewRules.check( r ) ).getMessage().contains( "scripts" ) );
    }
  }

  /** The samples: which preview for an approved SampleData connection, and why the others don't. */
  @Test
  void everySampleIsCheckedWithoutSurprises() throws Exception {
    Map<String, String> refused = new TreeMap<>();
    MdxSources.approvedCatalogs = List::of;
    for ( File f : DocumentReaderTest.corpus() ) {
      if ( f.getName().equals( "Order Status.prpt" ) ) {
        continue; // needs the platform to open (Metadata)
      }
      try ( PreviewRun run = PreviewRun.start( "suzy", "corpus", 0 ) ) {
        MasterReport r = DocumentIO.parse( Files.readAllBytes( f.toPath() ) );
        PreviewRules.check( r );
        PreviewRules.confine( r, run, ReportPreview.MAX_ROWS, 30, new PreviewCrosstabs( false ) );
        assertTrue( r.getQueryLimit() > 0 && r.getQueryLimit() <= ReportPreview.MAX_ROWS && r.getQueryTimeout() > 0 && r.getQueryTimeout() <= 30 );
        for ( DataFactory df : DesignerFields.flatten( r.getDataFactory() ) ) {
          if ( df instanceof SQLReportDataFactory ) {
            assertInstanceOf( PreviewRules.Stoppable.class, ( (SQLReportDataFactory) df ).getConnectionProvider() );
          }
        }
      } catch ( DocumentApplier.Refused e ) {
        refused.put( f.getName().replace( ".prpt", "" ), e.getMessage() );
      }
    }
    // scripts (3), XPath, SQL as text (Advanced JDBC), and Mondrian catalogs nobody approved here
    assertEquals( java.util.Set.of( "LineChartwPostProcessor-Marker", "Report PreProcessor Demo", "ScriptDataSource", "XML controls JDBC",
      "Advanced JDBC Data Source", "Buyer Product Analysis", "Top N Analysis" ), refused.keySet(), refused.toString() );
  }

  @Test
  void waitsForValidParametersAndRunsWithThem() throws Exception {
    MasterReport r = report( 1 );
    DefaultParameterDefinition def = new DefaultParameterDefinition();
    PlainParameter region = new PlainParameter( "Region", String.class );
    region.setMandatory( true );
    region.setParameterAttribute( ParameterAttributeNames.Core.NAMESPACE, ParameterAttributeNames.Core.POST_PROCESSOR_FORMULA, "=[Region] & \"!\"" );
    def.addParameterDefinition( region );
    def.addParameterDefinition( new PlainParameter( "N", Integer.class ) );
    r.setParameterDefinition( def );
    r.getReportHeader().addElement( below( element( new TextFieldType(), "field", "Region" ) ) );
    byte[] prpt = DocumentWriter.write( r );

    ObjectNode asks = render( prpt, null, 0 );
    assertFalse( asks.has( "html" ), "nothing runs before the values are valid" );
    assertEquals( "A value is required", ParameterPreviewTest.param( asks, "Region" ).get( "error" ).asText() );
    ObjectNode wrong = render( prpt, ParameterPreviewTest.values( "Region", "EMEA", "N", "many" ), 0 );
    assertFalse( wrong.has( "html" ) );
    ObjectNode ok = render( prpt, ParameterPreviewTest.values( "Region", "EMEA", "N", "3" ), 0 );
    assertTrue( text( ok ).contains( "EMEA!" ), text( ok ) );
    assertFalse( text( ok ).contains( "EMEA!!" ), "the post-processing formula is applied once" );
  }

  /** Product Sales, with its cascade and SQL, for the product the viewer chose. */
  @Test
  void aSampleRunsItsSqlWithTheViewersValues() throws Exception {
    ParameterPreviewTest.boot();
    ConnectionRules.admin = () -> true; // in-memory HSQLDB
    MasterReport r = ParameterPreviewTest.productSales();
    SQLReportDataFactory sql = ParameterPreviewTest.sql( r );
    MasterReport p = report( 0 );
    p.setParameterDefinition( r.getParameterDefinition() );
    sql.setQuery( "chosen", "SELECT PRODUCTNAME AS NAME FROM PRODUCTS WHERE PRODUCTCODE = ${PROD_CODE}", null, null );
    p.setDataFactory( r.getDataFactory() );
    p.setQuery( "chosen" );
    byte[] prpt = DocumentWriter.write( p );
    assertTrue( text( render( prpt, null, 0 ) ).contains( "1952 Alpine Renault 1300" ) );
    ObjectNode moto = render( prpt, ParameterPreviewTest.values( "PROD_LINE", "Motorcycles", "PROD_CODE", "S10_2016" ), 0 );
    assertTrue( text( moto ).contains( "1996 Moto Guzzi 1100i" ), text( moto ) );
    // the same report for an author who isn't an administrator: the policy refuses the in-memory database
    ConnectionRules.admin = () -> false;
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> render( prpt, null, 0 ) ).getMessage().contains( "isn't opened" ) );
  }

  @Test
  void connectionsOnlyRead() throws Exception {
    ConnectionRules.admin = () -> true;
    DriverConnectionProvider c = new DriverConnectionProvider();
    c.setDriver( "org.hsqldb.jdbc.JDBCDriver" );
    c.setUrl( "jdbc:hsqldb:mem:rd71" );
    c.setProperty( "user", "SA" );
    c.setProperty( "password", "" );
    try ( PreviewRun run = PreviewRun.start( "suzy", "sql", 0 ) ) {
      java.sql.Connection made = new PreviewRules.Stoppable( ReadOnlyConnections.wrap( c ), run ).createConnection( null, null );
      assertTrue( made.isReadOnly() && !made.getAutoCommit() );
      run.stop( PreviewRun.Reason.TIME );
      for ( int i = 0; i < 100 && !made.isClosed(); i++ ) {
        Thread.sleep( 20 );
      }
      assertTrue( made.isClosed(), "stopping the run closes its connections" );
    }
  }

  @Test
  void rowsAndPagesAreLimited() throws Exception {
    MasterReport many = report( ReportPreview.MAX_ROWS + 5 );
    many.getItemBand().getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 0f );
    ObjectNode out = render( many );
    assertTrue( out.get( "notes" ).toString().contains( "10,000 rows" ), out.get( "notes" ).toString() );

    // the report's own, smaller limit isn't the preview's, so there is no note
    MasterReport own = report( 20 );
    own.setQueryLimit( 5 );
    ObjectNode five = render( own );
    assertTrue( text( five ).contains( "row4." ) && !text( five ).contains( "row5." ), text( five ) );
    assertEquals( 0, five.get( "notes" ).size() );

    MasterReport paged = report( ReportPreview.MAX_PAGES + 50 );
    paged.getItemBand().getStyle().setStyleProperty( BandStyleKeys.PAGEBREAK_AFTER, true );
    assertEquals( PreviewRun.Reason.PAGES, assertThrows( PreviewRun.Stopped.class, () -> render( paged ) ).reason );
  }

  /** Waits until its run is stopped, as a long query would. */
  public static class Slow extends TableDataFactory {
    static final AtomicReference<CountDownLatch> RUNNING = new AtomicReference<>( new CountDownLatch( 1 ) );

    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TableDataFactory.class.getName() );
    }

    @Override
    public javax.swing.table.TableModel queryData( String q, org.pentaho.reporting.engine.classic.core.DataRow p )
      throws org.pentaho.reporting.engine.classic.core.ReportDataFactoryException {
      RUNNING.get().countDown();
      try {
        Thread.sleep( 700 );
      } catch ( InterruptedException e ) {
        throw new AssertionError( "a preview's thread isn't interrupted", e );
      }
      return super.queryData( q, p );
    }
  }

  static PreviewHtml.Page slow( PreviewRun run ) throws Exception {
    MasterReport r = report( 5 );
    Slow s = new Slow();
    s.addTable( "q", rows( "q", 5 ).getTable( "q" ) );
    r.setDataFactory( s );
    return PreviewHtml.render( r, 0, run );
  }

  @Test
  void stopsAfterItsTime() {
    PreviewRun.Reason[] why = { null };
    assertThrows( Exception.class, () -> {
      try ( PreviewRun run = PreviewRun.start( "suzy", "time", 0, 100 ) ) {
        try {
          slow( run );
        } finally {
          why[ 0 ] = run.stopped();
        }
      }
    } );
    assertEquals( PreviewRun.Reason.TIME, why[ 0 ] );
  }

  @Test
  void aNewerPreviewReplacesTheOlderOneOfItsViewOnly() throws Exception {
    Slow.RUNNING.set( new CountDownLatch( 1 ) );
    AtomicReference<Object> old = new AtomicReference<>();
    Thread t = new Thread( () -> {
      try ( PreviewRun run = PreviewRun.start( "suzy", "main", 1 ) ) {
        try {
          old.set( slow( run ) );
        } catch ( Exception e ) {
          old.set( run.stopped() );
        }
      }
    } );
    t.start();
    assertTrue( Slow.RUNNING.get().await( 10, TimeUnit.SECONDS ) );
    try ( PreviewRun chart = PreviewRun.start( "suzy", "chart", 1 ); PreviewRun other = PreviewRun.start( "pat", "main", 1 ) ) {
      assertNull( chart.stopped() );
      assertNull( other.stopped() );
      assertNull( old.get(), "another view, or another user, doesn't stop it" );
      // a late, older request doesn't stop it either
      assertEquals( PreviewRun.Reason.REPLACED, assertThrows( PreviewRun.Stopped.class, () -> PreviewRun.start( "suzy", "main", 0 ) ).reason );
      // suzy's two runs are main and chart: a third view is refused
      assertEquals( PreviewRun.Reason.BUSY, assertThrows( PreviewRun.Stopped.class, () -> PreviewRun.start( "suzy", "third", 1 ) ).reason );
    }
    try ( PreviewRun newer = PreviewRun.start( "suzy", "main", 2 ) ) {
      assertEquals( PreviewRun.Reason.REPLACED, old.get(), "the newer one starts when the older one has ended" );
      assertNull( newer.stopped() );
    }
    t.join();
  }

}
