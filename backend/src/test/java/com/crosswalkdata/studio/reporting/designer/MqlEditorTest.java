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
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RD-3.3 (CWBA-247): the Metadata (MQL) editor. Order Status's queries open in the query builder and edit; builder
 * edits become MQL on the server (Quick report's builder, stubbed here: the platform's metadata isn't in unit tests);
 * raw MQL is checked; scripts stay as they are; writing queries needs the Write Report Queries permission.
 */
class MqlEditorTest {
  /** Order Status's Metadata queries, from the corpus file (its PMD parser module needs the platform). */
  static java.util.Map<String, String> queries = new java.util.LinkedHashMap<>();
  static final Function<JsonNode, String> STUB = q -> "<mql><domain_id>" + q.path( "domain" ).asText() + "</domain_id><model_id>"
    + q.path( "model" ).asText() + "</model_id><!-- built " + q.path( "columns" ).size() + " columns --></mql>";

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    byte[] prpt = Files.readAllBytes( new File( DocumentReaderTest.CORPUS, "Operational Reports/Order Status.prpt" ).toPath() );
    try ( java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( prpt ) ) ) {
      for ( java.util.zip.ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        if ( e.getName().equals( "datasources/pmd-ds.xml" ) ) {
          org.w3c.dom.Element root = MqlSources.xml( new String( z.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8 ) );
          org.w3c.dom.NodeList qs = root.getElementsByTagName( "data:query" );
          for ( int i = 0; i < qs.getLength(); i++ ) {
            org.w3c.dom.Element q = (org.w3c.dom.Element) qs.item( i );
            queries.put( q.getAttribute( "name" ), q.getTextContent().trim() );
          }
        }
      }
    }
    assertEquals( java.util.List.of( "StatusList", "Query 1" ), new java.util.ArrayList<>( queries.keySet() ) );
  }

  @BeforeEach
  void author() {
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> false;
    MqlSources.build = STUB;
    MqlSources.validate = mql -> null;
  }

  @AfterEach
  void reset() {
    author();
  }

  /** A report on Order Status's Metadata source (domain steel-wheels, its two queries). */
  static MasterReport report() {
    MasterReport r = new MasterReport();
    PmdDataFactory df = new PmdDataFactory();
    df.setDomainId( "steel-wheels" );
    df.setXmiFile( "../metadata.xmi" );
    queries.forEach( ( n, q ) -> df.setQuery( n, q, null, null ) );
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( df );
    r.setDataFactory( c );
    r.setQuery( "Query 1" );
    return r;
  }

  static ObjectNode doc( MasterReport r ) {
    return DocumentReader.read( r, java.util.Locale.US );
  }

  /** Applies an edited document to the report, as a save does. */
  static MasterReport saved( MasterReport r, ObjectNode edited ) {
    DocumentApplier.apply( r, doc( r ), edited );
    return r;
  }

  static PmdDataFactory pmdOf( MasterReport r ) {
    return (PmdDataFactory) ReportData.sources( r.getDataFactory() ).get( 0 );
  }

  static String refusal( MasterReport r, ObjectNode doc ) {
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentApplier.apply( r, doc( r ), doc ) ).getMessage();
  }

  static ObjectNode mql( ObjectNode doc ) {
    return (ObjectNode) doc.at( "/report/dataSources/0/mql" );
  }

  /** The query text as QueryXmlHelper writes it (server 11.1): a sort names its column in the order element itself. */
  @Test
  void sortsAsTheServerWritesThemKeepTheirColumn() {
    JsonNode q = MqlSources.parse( "<mql><domain_id>d</domain_id><model_id>m</model_id><options><disable_distinct>false</disable_distinct><limit>-1</limit></options>"
      + "<selections><selection><view>CAT</view><column>COL</column><aggregation>SUM</aggregation></selection></selections><constraints/>"
      + "<orders><order><direction>DESC</direction><view_id>CAT</view_id><column_id>COL</column_id><aggregation>SUM</aggregation></order></orders></mql>" );
    JsonNode sort = q.path( "sorts" ).path( 0 );
    assertEquals( "CAT", sort.path( "category" ).asText() );
    assertEquals( "COL", sort.path( "column" ).asText() );
    assertEquals( "SUM", sort.path( "aggregation" ).asText() );
    assertEquals( "DESC", sort.path( "dir" ).asText() );
  }

  /** On a server, DocumentBuilderFactory.newInstance() finds Xerces, not the JDK's parser; saved queries must still be read. */
  @Test
  void savedQueriesAreReadWithTheServersXmlParser() {
    assertEquals( "org.apache.xerces.jaxp.DocumentBuilderFactoryImpl", javax.xml.parsers.DocumentBuilderFactory.newInstance().getClass().getName() );
    assertNotNull( MqlSources.parse( queries.get( "Query 1" ) ) );
    MqlSources.raw( "q", pmdOf( report() ), queries.get( "Query 1" ) );
  }

  @Test
  void orderStatusOpensInTheBuilder() throws Exception {
    ObjectNode doc = doc( report() );
    JsonNode src = doc.at( "/report/dataSources/0" );
    assertEquals( MqlSources.PMD, src.get( "class" ).asText() );
    assertTrue( src.get( "editable" ).asBoolean() );
    JsonNode m = src.get( "mql" );
    assertEquals( "steel-wheels", m.get( "domain" ).asText() );
    JsonNode q = m.at( "/builder/Query 1" );
    assertEquals( "BV_ORDERS", q.get( "model" ).asText() );
    assertTrue( q.get( "distinct" ).asBoolean() );
    assertEquals( 6, q.get( "columns" ).size() );
    assertEquals( "{\"category\":\"CAT_ORDERS\",\"column\":\"BC_ORDERDETAILS_TOTAL\",\"aggregation\":\"SUM\"}", q.get( "columns" ).get( 3 ).toString() );
    JsonNode f = q.get( "filters" ).get( 0 );
    assertEquals( "BC_ORDERS_STATUS", f.get( "column" ).asText() );
    assertEquals( "EQUAL", f.get( "op" ).asText() );
    assertEquals( "oStatus", f.get( "param" ).asText() );
    assertEquals( "[\"Shipped\"]", f.get( "values" ).toString() );
    assertEquals( 1, m.at( "/builder/StatusList/columns" ).size() );
    assertTrue( m.at( "/texts/Query 1" ).asText().contains( "[param:oStatus]" ) );
  }

  @Test
  void builderEditsBecomeMqlOnTheServer() throws Exception {
    ObjectNode doc = doc( report() );
    ObjectNode q = (ObjectNode) mql( doc ).at( "/builder/Query 1" );
    ( (ArrayNode) q.get( "columns" ) ).remove( 5 ); // drop the comments
    ( (ArrayNode) q.withArray( "sorts" ) ).addObject().put( "column", "BC_ORDERS_ORDERNUMBER" ).put( "dir", "DESC" );
    MasterReport saved = saved( report(), doc );
    assertEquals( "<mql><domain_id>steel-wheels</domain_id><model_id>BV_ORDERS</model_id><!-- built 5 columns --></mql>", pmdOf( saved ).getQuery( "Query 1" ) );
    assertEquals( pmdOf( report() ).getQuery( "StatusList" ), pmdOf( saved ).getQuery( "StatusList" ), "the other query is kept" );
    // another domain, no permission, or a builder failure: refused
    doc = doc( report() );
    ( (ObjectNode) mql( doc ).at( "/builder/Query 1" ) ).put( "domain", "finance" );
    assertTrue( refusal( report(), doc ).contains( "domain" ) );
    ConnectionRules.mayWriteQueries = () -> false;
    doc = doc( report() );
    ( (ObjectNode) mql( doc ).at( "/builder/Query 1" ) ).put( "distinct", false );
    assertTrue( refusal( report(), doc ).contains( "Write Report Queries" ) );
    ConnectionRules.mayWriteQueries = () -> true;
    MqlSources.build = q2 -> {
      throw new org.pentaho.studio.util.Json.BadRequest( "Unknown column NOPE" );
    };
    assertTrue( refusal( report(), doc ).contains( "Unknown column NOPE" ) );
    // the metadata couldn't write the query: refused, not saved as it was or empty
    MqlSources.build = q2 -> null;
    assertTrue( refusal( report(), doc ).contains( "the query couldn't be built" ) );
  }

  /**
   * CWBA-425: a query made in the builder has no text in the browser until the report is opened again. The next save
   * sends the same form with an empty text, and must not empty the stored query.
   */
  @Test
  void aBuiltQuerySavedAgainKeepsItsText() throws Exception {
    MasterReport r = report();
    ObjectNode doc = doc( r );
    ( (ObjectNode) mql( doc ).get( "texts" ) ).put( "Query 1", "" );
    assertEquals( queries.get( "Query 1" ), pmdOf( saved( r, doc ) ).getQuery( "Query 1" ) );
    // edited as MQL (no form) and emptied: that is what was asked
    ( (ObjectNode) mql( doc ).get( "builder" ) ).putNull( "Query 1" );
    assertEquals( "", pmdOf( saved( r, doc ) ).getQuery( "Query 1" ) );
  }

  @Test
  void rawMqlIsChecked() throws Exception {
    String ok = "<mql><domain_id>steel-wheels</domain_id><model_id>BV_ORDERS</model_id><selections><selection><view>CAT_ORDERS</view>"
      + "<column>BC_ORDERS_STATUS</column></selection></selections></mql>";
    ObjectNode doc = doc( report() );
    ( (ObjectNode) mql( doc ).get( "texts" ) ).put( "StatusList", ok );
    assertEquals( ok, pmdOf( saved( report(), doc ) ).getQuery( "StatusList" ) );
    String[] bad = {
      "<!DOCTYPE mql [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><mql><domain_id>&x;</domain_id></mql>",
      "<mql><domain_id>finance</domain_id></mql>", "<query><domain_id>steel-wheels</domain_id></query>", "not xml",
      "<mql><domain_id>steel-wheels</domain_id>" + "x".repeat( MqlSources.MAX_TEXT ) + "</mql>" };
    for ( String b : bad ) {
      ObjectNode d = doc( report() );
      ( (ObjectNode) mql( d ).get( "texts" ) ).put( "StatusList", b );
      assertNotNull( refusal( report(), d ), b.substring( 0, Math.min( 40, b.length() ) ) );
    }
    MqlSources.validate = m -> "no such column";
    ObjectNode d = doc( report() );
    ( (ObjectNode) mql( d ).get( "texts" ) ).put( "StatusList", ok );
    assertTrue( refusal( report(), d ).contains( "no such column" ) );
  }

  /**
   * CWBA-1274 (regression, not reproduced): a query added to a stored Metadata source and typed as MQL whose condition
   * names a parameter the report doesn't have yet (so Run fails) is kept by the save with its text, never dropped.
   */
  @Test
  void aNewRawQueryOnAMissingParameterIsKept() throws Exception {
    String months = "<mql><domain_id>steel-wheels</domain_id><model_id>BV_ORDERS</model_id><selections><selection><view>CAT_ORDERS</view>"
      + "<column>BC_ORDERS_ORDERDATE</column></selection></selections><constraints><constraint><operator>AND</operator>"
      + "<condition>[CAT_ORDERS.BC_ORDERS_STATUS] = [param:Year]</condition></constraint></constraints></mql>";
    MasterReport r = report();
    ObjectNode doc = doc( r );
    ( (com.fasterxml.jackson.databind.node.ArrayNode) doc.at( "/report/dataSources/0/queries" ) ).add( "Months" );
    ( (ObjectNode) mql( doc ).get( "texts" ) ).put( "Months", months );
    ( (ObjectNode) mql( doc ).get( "builder" ) ).putNull( "Months" ); // the editor's "Edit as MQL"
    saved( r, doc );
    assertEquals( months, pmdOf( r ).getQuery( "Months" ) );
    assertTrue( List.of( pmdOf( r ).getQueryNames() ).containsAll( queries.keySet() ), "the other queries stay" );

    // opened again and saved without a change, it is still there
    saved( r, doc( r ) );
    assertEquals( months, pmdOf( r ).getQuery( "Months" ) );
  }

  @Test
  void conditionsTheBuilderCantShowAreRawOnly() {
    String head = "<mql><domain_id>d</domain_id><model_id>m</model_id><parameters><parameter name=\"p\" defaultValue=\"&quot;A&quot;|&quot;B &quot;&quot;x&quot;&quot;&quot;\"/></parameters>"
      + "<selections><selection><view>C</view><column>X</column><aggregation>NONE</aggregation></selection></selections><constraints>";
    String tail = "</constraints><orders><order><direction>DESC</direction><selection><view>C</view><column>X</column><aggregation>SUM</aggregation></selection></order></orders></mql>";
    java.util.function.Function<String, JsonNode> one = c -> MqlSources.parse( head + "<constraint><operator>AND</operator><condition>" + c.replace( "&", "&amp;" ).replace( "<", "&lt;" ).replace( ">", "&gt;" ) + "</condition></constraint>" + tail );
    // the forms Quick report's builder writes
    assertEquals( "[\"A\",\"B \\\"x\\\"\"]", one.apply( "IN([C.X];[param:p])" ).at( "/filters/0/values" ).toString() );
    assertEquals( "NOT_IN", one.apply( "NOT(IN([C.X];\"a\";\"b\"))" ).at( "/filters/0/op" ).asText() );
    assertEquals( "[\"a\",\"b\"]", one.apply( "IN([C.X];\"a\";\"b\")" ).at( "/filters/0/values" ).toString() );
    assertEquals( "GTE", one.apply( "[C.X.SUM] >= 250" ).at( "/filters/0/op" ).asText() );
    assertEquals( "SUM", one.apply( "[C.X.SUM] >= 250" ).at( "/filters/0/aggregation" ).asText() );
    assertEquals( "2026-01-31", one.apply( "[C.X] < DATEVALUE(\"2026-01-31\")" ).at( "/filters/0/values/0" ).asText() );
    assertEquals( "IS_NULL", one.apply( "ISNA([C.X])" ).at( "/filters/0/op" ).asText() );
    assertEquals( "NOT_NULL", one.apply( "NOT(ISNA([C.X]))" ).at( "/filters/0/op" ).asText() );
    assertEquals( "DESC", one.apply( "ISNA([C.X])" ).at( "/sorts/0/dir" ).asText() );
    // anything else is edited as raw MQL
    for ( String c : new String[] { "LIKE([C.X];\"%a%\")", "AND([C.X] > 1;[C.X] < 5)", "[C.X] = [C.Y]", "CONTAINS([C.X];\"a\")", "NOT(IN([C.X];\"a\")" } ) {
      assertNull( one.apply( c ), c );
    }
    assertNull( MqlSources.parse( head + "<constraint><operator>AND NOT</operator><condition>ISNA([C.X])</condition></constraint>" + tail ) );
    assertNull( MqlSources.parse( "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><mql><domain_id>&e;</domain_id></mql>" ) );
  }

  @Test
  void scriptsAndTheDomainStayAsTheyAre() throws Exception {
    ObjectNode doc = doc( report() );
    mql( doc ).put( "globalScript", "groovy" );
    assertTrue( refusal( report(), doc ).contains( "scripts" ) );
    doc = doc( report() );
    ( (ObjectNode) mql( doc ).get( "scripts" ) ).put( "Query 1", "javascript" );
    assertTrue( refusal( report(), doc ).contains( "scripts" ) );
    doc = doc( report() );
    mql( doc ).put( "domain", "finance" );
    assertTrue( refusal( report(), doc ).contains( "domain" ) );
  }

  @Test
  void newMetadataSourcesUseTheBuilder() throws Exception {
    ObjectNode doc = doc( report() );
    ObjectNode n = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject();
    n.put( "id", "new:1" ).put( "class", MqlSources.PMD ).putArray( "queries" ).add( "Customers" );
    ObjectNode m = n.putObject( "mql" ).put( "domain", "steel-wheels" );
    m.putObject( "builder" ).putObject( "Customers" ).put( "domain", "steel-wheels" ).put( "model", "BV_CUSTOMERS" ).putArray( "columns" ).addObject().put( "column", "BC_CUSTOMER_W_TER_CUSTOMERNAME" );
    m.putObject( "scripts" );
    MasterReport saved = saved( report(), doc );
    PmdDataFactory added = (PmdDataFactory) ReportData.sources( saved.getDataFactory() ).get( 1 );
    assertEquals( "steel-wheels", added.getDomainId() );
    assertTrue( added.getQuery( "Customers" ).contains( "BV_CUSTOMERS" ) );
    ConnectionRules.mayWriteQueries = () -> false;
    assertTrue( refusal( report(), doc ).contains( "Write Report Queries" ) );
  }

  /**
   * New report, Blank canvas on a model (CWBA-383): a Metadata data source with no query yet (the builder saves none
   * without columns) and the model kept on the report. The save succeeds, and the report reopens with both.
   */
  @Test
  void aBlankCanvasOnAModelSavesItsSourceWithoutAQuery() throws Exception {
    String ns = "http://studio.pentaho.org/namespaces/designer/1.0";
    byte[] blank = BlankReport.create( "Accounts" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode n = ( (ObjectNode) doc.get( "report" ) ).withArray( "dataSources" ).addObject();
    n.put( "id", "new:1" ).put( "class", MqlSources.PMD ).putArray( "queries" );
    ObjectNode m = n.putObject( "mql" ).put( "domain", "accounts.xmi" );
    m.putObject( "texts" );
    m.putObject( "builder" );
    m.putObject( "scripts" );
    m.putNull( "globalScript" );
    ( (ObjectNode) doc.get( "report" ) ).with( "attributes" ).putObject( ns ).put( "metadata-model", "accounts.xmi/BV_ACCOUNTS" );
    byte[] saved = DocumentSave.save( blank, doc );
    // saved: the source's domain and no query (a saved Metadata source can't be parsed back without the platform)
    java.util.Map<String, String> files = new java.util.HashMap<>();
    try ( java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( saved ) ) ) {
      for ( java.util.zip.ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        files.put( e.getName(), new String( z.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8 ) );
      }
    }
    String pmd = files.entrySet().stream().filter( e -> e.getKey().startsWith( "datasources/pmd" ) ).map( java.util.Map.Entry::getValue ).findFirst().orElse( "" );
    assertTrue( pmd.contains( "accounts.xmi" ), files.keySet().toString() );
    assertFalse( java.util.regex.Pattern.compile( "<data:query[ >]" ).matcher( pmd ).find(), pmd );
    assertTrue( files.values().stream().anyMatch( x -> x.contains( "metadata-model" ) && x.contains( "accounts.xmi/BV_ACCOUNTS" ) ), "the model is kept" );
    // the kept model reopens (on a report without the source, which a unit test can parse)
    ObjectNode plain = DocumentSaveTest.doc( blank );
    ( (ObjectNode) plain.get( "report" ) ).with( "attributes" ).putObject( ns ).put( "metadata-model", "accounts.xmi/BV_ACCOUNTS" );
    ObjectNode reopened = DocumentSaveTest.doc( DocumentSave.save( blank, plain ) );
    assertEquals( "accounts.xmi/BV_ACCOUNTS", reopened.at( "/report/attributes" ).path( ns ).path( "metadata-model" ).asText() );
    // such a source reads as the domain with no query, and its first query, built on the model, saves as any other
    MasterReport r = new MasterReport();
    PmdDataFactory df = new PmdDataFactory();
    df.setDomainId( "accounts.xmi" );
    df.setXmiFile( "accounts.xmi" );
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( df );
    r.setDataFactory( c );
    ObjectNode again = doc( r );
    JsonNode src = again.at( "/report/dataSources/0" );
    assertEquals( "accounts.xmi", src.at( "/mql/domain" ).asText() );
    assertEquals( 0, src.path( "queries" ).size() );
    ( (ArrayNode) again.at( "/report/dataSources/0/queries" ) ).add( "Query 1" );
    ObjectNode mm = (ObjectNode) again.at( "/report/dataSources/0/mql" );
    mm.with( "texts" ).put( "Query 1", "" );
    mm.with( "builder" ).putObject( "Query 1" ).put( "domain", "accounts.xmi" ).put( "model", "BV_ACCOUNTS" ).putArray( "columns" ).addObject().put( "column", "BC_ACCOUNT" );
    ( (ObjectNode) again.get( "report" ) ).put( "query", "Query 1" );
    assertTrue( pmdOf( saved( r, again ) ).getQuery( "Query 1" ).contains( "BV_ACCOUNTS" ) );
  }

  /**
   * CWBA-596: a blank canvas on a model drops the empty Table "default" every new report starts with, and has no query
   * until its first Metadata query. The server saves such a report: only the Metadata source is written.
   */
  @Test
  void aBlankCanvasOnAModelSavesWithoutTheStarterTable() throws Exception {
    byte[] blank = BlankReport.create( "Accounts" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ArrayNode list = ( (ObjectNode) doc.get( "report" ) ).withArray( "dataSources" );
    // what the browser sees of a new report: the engine's empty Table "default" as its query
    assertEquals( 1, list.size(), list.toString() );
    assertTrue( list.get( 0 ).path( "class" ).asText().endsWith( "TableDataFactory" ), list.toString() );
    assertEquals( "default", list.get( 0 ).path( "queries" ).path( 0 ).asText() );
    list.removeAll();
    ObjectNode n = list.addObject();
    n.put( "id", "new:1" ).put( "class", MqlSources.PMD ).putArray( "queries" );
    ObjectNode m = n.putObject( "mql" ).put( "domain", "accounts.xmi" );
    m.putObject( "texts" );
    m.putObject( "builder" );
    m.putObject( "scripts" );
    m.putNull( "globalScript" );
    ( (ObjectNode) doc.get( "report" ) ).remove( "query" );
    java.util.Set<String> before = files( blank ).keySet(), after = files( DocumentSave.save( blank, doc ) ).keySet();
    // the starter table's own file (beside the compound wrapper) is written for the blank report, not after the save
    java.util.List<String> table = before.stream().filter( f -> f.startsWith( "datasources/" ) && !f.startsWith( "datasources/compound" ) && !f.startsWith( "datasources/pmd" ) ).toList();
    assertFalse( table.isEmpty(), before.toString() );
    assertTrue( table.stream().noneMatch( after::contains ), after.toString() );
    assertTrue( after.contains( "datasources/pmd-ds.xml" ), after.toString() );
  }

  private static java.util.Map<String, String> files( byte[] prpt ) throws Exception {
    java.util.Map<String, String> out = new java.util.TreeMap<>();
    try ( java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( prpt ) ) ) {
      for ( java.util.zip.ZipEntry e; ( e = z.getNextEntry() ) != null; ) {
        out.put( e.getName(), new String( z.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8 ) );
      }
    }
    return out;
  }

  @Test
  void theTestRunBuildsOrChecksTheQuery() throws Exception {
    MasterReport r = report();
    ObjectNode b = (ObjectNode) MqlSources.parse( pmdOf( report() ).getQuery( "Query 1" ) );
    ObjectNode out = DesignerFields.test( r, "d0", "Query 1", "", b );
    assertTrue( out.get( "mql" ).asText().contains( "built 6 columns" ), out.toString() );
    assertTrue( DesignerFields.test( r, "d0", "Query 1", "<mql><domain_id>finance</domain_id></mql>", null ).get( "error" ).asText().contains( "domain" ) );
    ConnectionRules.mayWriteQueries = () -> false;
    assertThrows( SecurityException.class, () -> DesignerFields.test( r, "d0", "Query 1", "", b ) );
  }

  /** CWBA-1346: a new Metadata source, as the document sends it before Apply. */
  static ObjectNode unsavedMql( String domain ) {
    ObjectNode n = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
    n.put( "id", "new:1" ).put( "class", MqlSources.PMD ).putArray( "queries" ).add( "Fresh" ).add( "Other" );
    ObjectNode m = n.putObject( "mql" ).put( "domain", domain );
    m.putObject( "texts" ).put( "Fresh", "" ).put( "Other", "<not checked>" );
    m.putObject( "builder" );
    m.putObject( "scripts" );
    return n;
  }

  @Test
  void aNewMetadataSourceRunsBeforeSavingWithEveryCheckOfASavedOne() throws Exception {
    MasterReport r = report();
    int before = ReportData.sources( r.getDataFactory() ).size();
    ObjectNode b = (ObjectNode) MqlSources.parse( pmdOf( report() ).getQuery( "Query 1" ) );
    // the builder form: the server builds the MQL (as the user, with the model's checks)
    ObjectNode out = DesignerFields.test( r, "new:1", "Fresh", "", b, null, unsavedMql( pmdOf( report() ).getDomainId() ) );
    assertTrue( out.path( "mql" ).asText().contains( "built 6 columns" ), out.toString() );
    assertFalse( out.path( "error" ).asText( "" ).contains( "Save the report first" ), out.toString() );
    assertEquals( before, ReportData.sources( r.getDataFactory() ).size() ); // nothing saved
    // the builder's domain must be the new source's
    ObjectNode other = unsavedMql( "finance" );
    assertTrue( DesignerFields.test( r, "new:1", "Fresh", "", b, null, other ).get( "error" ).asText().contains( "domain" ) );
    // no domain, no source
    assertTrue( DesignerFields.test( r, "new:1", "Fresh", "", b, null, unsavedMql( "" ) ).get( "error" ).asText().contains( "domain" ) );
    // no scripts from the web
    ObjectNode scripted = unsavedMql( pmdOf( report() ).getDomainId() );
    scripted.with( "mql" ).put( "globalScript", "return 1" );
    assertTrue( DesignerFields.test( r, "new:1", "Fresh", "", b, null, scripted ).get( "error" ).asText().contains( "script" ) );
    // raw MQL is read against the server's metadata
    MqlSources.validate = mql -> "the MQL couldn't be read against the server's metadata";
    String raw = "<mql><domain_id>" + pmdOf( report() ).getDomainId() + "</domain_id><model_id>M</model_id></mql>";
    assertTrue( DesignerFields.test( r, "new:1", "Fresh", raw, null, null, unsavedMql( pmdOf( report() ).getDomainId() ) ).get( "error" ).asText().contains( "couldn't be read" ) );
    MqlSources.validate = mql -> null;
    // the permission
    ConnectionRules.mayWriteQueries = () -> false;
    assertThrows( SecurityException.class, () -> DesignerFields.test( r, "new:1", "Fresh", "", b, null, unsavedMql( pmdOf( report() ).getDomainId() ) ) );
  }
}
