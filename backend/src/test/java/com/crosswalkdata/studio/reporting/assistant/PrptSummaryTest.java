/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.engine.classic.core.modules.output.table.csv.CSVReportUtil;
import org.pentaho.studio.common.ai.AiSettings;

import javax.swing.table.DefaultTableModel;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** CWBA-1017: a .prpt schedule's summary reads only the footers' printed figures, during the one render. */
class PrptSummaryTest {
  @TempDir
  Path dir;

  static final String PATH = "/home/suzy/sales.prpt";
  SummaryStore store;
  AssistantSettings settings;
  AssistantAudit audit;
  final List<String> asked = new ArrayList<>();
  String answer = "{\"summary\":\"Sales were $3,234.50.\"}";

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @BeforeEach
  void setUp() throws Exception {
    store = new SummaryStore( () -> dir.resolve( "scheduled-summaries.json" ) );
    store.write( List.of( new SummaryStore.Entry( "L1", "suzy", PATH, false, "admin", 1 ) ), 5 );
    settings = new AssistantSettings( () -> dir.resolve( "assistant.json" ) );
    settings.write( true, "admin", 1 );
    audit = new AssistantAudit( () -> 1L );
    PentahoSessionHolder.setSession( session( "suzy" ) );
  }

  @AfterEach
  void tearDown() {
    PentahoSessionHolder.removeSession();
  }

  /** A session that only has a name (as a scheduled run's has its owner's). */
  static org.pentaho.platform.api.engine.IPentahoSession session( String name ) {
    return (org.pentaho.platform.api.engine.IPentahoSession) java.lang.reflect.Proxy.newProxyInstance( PrptSummaryTest.class.getClassLoader(),
      new Class<?>[] { org.pentaho.platform.api.engine.IPentahoSession.class },
      ( p, m, a ) -> "getName".equals( m.getName() ) ? name : m.getReturnType() == boolean.class ? false : null );
  }

  PrptSummary summary() {
    AiSettings ai = new AiSettings( "claude", "claude-x", null, null, null, "k", "admin", 1L, null, null, null );
    ReportAssistant.Model model = ( system, user, schema ) -> {
      asked.add( user );
      return new ReportAssistant.Completion( answer, 10, 5 );
    };
    PrptSummary s = new PrptSummary( store, day -> new SummaryRun( store, settings, () -> ai, x -> model, () -> true, audit, () -> LocalDate.of( 2026, 12, 25 ), Locale.US ),
      Locale.US );
    s.notes = ( params, label, text ) -> kept.add( params.get( "lineage-id" ) + "|" + label + "|" + text );
    return s;
  }

  /** CWBA-1028: what went to the Schedules page note, as lineage|label|text. */
  final List<String> kept = new java.util.ArrayList<>();

  static Element number( String field, String format ) {
    Element e = new Element();
    e.setElementType( new NumberFieldType() );
    e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FIELD, field );
    if ( format != null ) {
      e.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.FORMAT_STRING, format );
    }
    return e;
  }

  /** Sales by region: a detail field, a group footer sum per region and a report footer grand total, as printed. */
  static MasterReport report( boolean footerTotal ) {
    DefaultTableModel m = new DefaultTableModel( new Object[] { "REGION", "CUSTOMER", "SALES" }, 0 );
    m.addRow( new Object[] { "North", "Acme", new BigDecimal( "1000" ) } );
    m.addRow( new Object[] { "North", "Bolt", new BigDecimal( "234.5" ) } );
    m.addRow( new Object[] { "South", "Crane", new BigDecimal( "2000" ) } );
    MasterReport r = new MasterReport();
    r.setName( "Sales" );
    r.setDataFactory( new TableDataFactory( "default", m ) );
    r.setQuery( "default" );
    RelationalGroup g = (RelationalGroup) r.getRootGroup();
    g.setName( "byRegion" );
    g.addField( "REGION" );
    ItemSumFunction regionSales = new ItemSumFunction();
    regionSales.setName( "regionSales" );
    regionSales.setField( "SALES" );
    regionSales.setGroup( "byRegion" );
    r.addExpression( regionSales );
    g.getFooter().addElement( number( "regionSales", "$#,##0.00" ) );
    r.getItemBand().addElement( number( "SALES", "$#,##0.00" ) );
    if ( footerTotal ) {
      ItemSumFunction total = new ItemSumFunction();
      total.setName( "totalSales" );
      total.setField( "SALES" );
      r.addExpression( total );
      r.getReportFooter().addElement( number( "totalSales", "$#,##0.00" ) );
    }
    return r;
  }

  static Map<String, Object> params() {
    Map<String, Object> p = new HashMap<>();
    p.put( "lineage-id", "L1" );
    p.put( PrptSummary.INPUT_FILE, PATH );
    return p;
  }

  /** before, the one render, after: the email line. */
  Map<String, Object> run( MasterReport r, Map<String, Object> params ) throws Exception {
    PrptSummary s = summary();
    Map<String, Object> before = s.apply( Map.of( "phase", "before", "report", r, "params", params ) );
    assertNotNull( before );
    assertTrue( String.valueOf( before.get( "skipped" ) ).startsWith( "Summary skipped" ) );
    CSVReportUtil.createCSV( r, new ByteArrayOutputStream(), "UTF-8" );
    Map<String, Object> in = new HashMap<>();
    in.put( "phase", "after" );
    in.put( "run", before.get( "run" ) );
    in.put( "params", params );
    in.put( "ok", true );
    return s.apply( in );
  }

  @Test
  void sendsTheReportFootersTotalAsPrintedAndPutsTheSummaryInTheEmail() throws Exception {
    MasterReport r = report( true );
    int expressions = r.getExpressions().size();
    Map<String, Object> out = run( r, params() );
    assertEquals( "Summary written by the AI assistant (Dec 25, 2026): Sales were $3,234.50.", out.get( "email" ) );
    assertEquals( expressions, r.getExpressions().size(), "the collecting function is taken off again" );
    String sent = asked.get( 0 );
    assertTrue( sent.contains( "\"name\":\"totalSales\"" ) && sent.contains( "\"shown\":\"$3,234.50\"" ), sent );
    assertFalse( sent.contains( "groups" ), "no group names without the tick" );
    assertFalse( sent.contains( "1000" ) || sent.contains( "Acme" ), "detail rows are never read" );
    assertEquals( "summary", audit.all().get( 0 ).outcome() );
    assertEquals( PATH, audit.all().get( 0 ).data() );
    assertEquals( List.of( "L1|Summary written by the AI assistant (Dec 25, 2026)|Sales were $3,234.50." ), kept, "kept for the Schedules page" );
  }

  @Test
  void groupNamesAndTheirFooterTotalsOnlyWithTheTick() throws Exception {
    store.write( List.of( new SummaryStore.Entry( "L1", "suzy", PATH, true, "admin", 1 ) ), 5 );
    answer = "{\"summary\":\"South led with $2,000.00 of $3,234.50.\"}";
    Map<String, Object> out = run( report( true ), params() );
    assertTrue( String.valueOf( out.get( "email" ) ).contains( "South led" ), String.valueOf( out.get( "email" ) ) );
    JsonNode sent = org.pentaho.studio.util.Json.parse( asked.get( 0 ).substring( asked.get( 0 ).indexOf( "<figures>" ) + 9, asked.get( 0 ).indexOf( "</figures>" ) ).trim() );
    assertEquals( "REGION: South", sent.path( "groups" ).get( 0 ).path( "name" ).asText() );
    assertEquals( "$2,000.00", sent.path( "groups" ).get( 0 ).path( "totals" ).get( 0 ).path( "shown" ).asText() );
    assertEquals( 2, sent.path( "groups" ).size() );
    assertFalse( asked.get( 0 ).contains( "Acme" ) );
  }

  @Test
  void aReportWithNoFooterTotalsIsSkippedWithAReason() throws Exception {
    Map<String, Object> out = run( report( false ), params() );
    assertEquals( "Summary skipped: the report shows no totals", out.get( "email" ) );
    assertTrue( asked.isEmpty(), "the model isn't asked" );
    assertEquals( "refused", audit.all().get( 0 ).outcome() );
    assertEquals( "no totals in the report", audit.all().get( 0 ).detail() );
    assertEquals( 0, store.usedOn( "2026-12-25" ), "nothing counted against the cap" );
    assertEquals( List.of( "L1|null|Summary skipped: the report shows no totals" ), kept );
  }

  @Test
  void schedulesNotOptedInAndRunsByHandAreLeftAlone() {
    MasterReport r = report( true );
    int expressions = r.getExpressions().size();
    Map<String, Object> other = params();
    other.put( "lineage-id", "L2" );
    assertNull( summary().apply( Map.of( "phase", "before", "report", r, "params", other ) ) );
    Map<String, Object> byHand = params();
    byHand.remove( "lineage-id" );
    assertNull( summary().apply( Map.of( "phase", "before", "report", r, "params", byHand ) ) );
    assertEquals( expressions, r.getExpressions().size() );
    assertTrue( audit.all().isEmpty() );
    assertEquals( List.of( "L2|null|null" ), kept, "a schedule no longer opted in loses its old note; a run by hand writes none" );
  }

  @Test
  void aFailedRenderAsksForNothingAndCleansUp() {
    MasterReport r = report( true );
    int expressions = r.getExpressions().size();
    PrptSummary s = summary();
    Map<String, Object> before = s.apply( Map.of( "phase", "before", "report", r, "params", params() ) );
    Map<String, Object> in = new HashMap<>();
    in.put( "phase", "after" );
    in.put( "run", before.get( "run" ) );
    in.put( "params", params() );
    in.put( "ok", false );
    assertNull( s.apply( in ) );
    assertEquals( expressions, r.getExpressions().size() );
    assertTrue( asked.isEmpty() );
    assertEquals( List.of( "L1|null|null" ), kept, "an old summary doesn't stay over a failed run" );
  }

  @Test
  void aChangedReportPathDropsTheConsent() throws Exception {
    Map<String, Object> moved = params();
    moved.put( PrptSummary.INPUT_FILE, "/home/suzy/other.prpt" );
    Map<String, Object> out = run( report( true ), moved );
    assertNull( out );
    assertNull( store.find( "L1" ) );
    assertTrue( asked.isEmpty() );
    assertEquals( List.of( "L1|null|null" ), kept );
  }

  @Test
  void writesValuesWithTheirFormat() {
    assertEquals( "$1,234.50", PrptSummary.shown( new BigDecimal( "1234.5" ), "$#,##0.00", Locale.US ) );
    assertEquals( "1.234,50", PrptSummary.shown( new BigDecimal( "1234.5" ), "#,##0.00", Locale.GERMANY ) );
    assertEquals( "1234.5", PrptSummary.shown( new BigDecimal( "1234.50" ), null, Locale.US ) );
    assertNull( PrptSummary.decimal( Double.NaN ) );
    assertNull( PrptSummary.decimal( "12" ) );
  }
}
