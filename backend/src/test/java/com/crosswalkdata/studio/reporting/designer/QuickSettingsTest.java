/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.filter.types.LabelType;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;
import com.crosswalkdata.studio.reporting.prd.QuickAgain;
import com.crosswalkdata.studio.reporting.prd.QuickIds;
import com.crosswalkdata.studio.reporting.prd.QuickReports;
import org.pentaho.studio.util.Json;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-384: Quick settings inside a .prpt: what is stored, what counts as edited by hand, and hand edits kept over Quick changes. */
class QuickSettingsTest {
  static final String CORE = AttributeNames.Core.NAMESPACE;

  @BeforeAll
  static void boot() throws Exception {
    QuickReports.boot();
  }

  private java.util.function.Supplier<Boolean> mayWrite;
  private java.util.function.Supplier<Boolean> admin;

  @org.junit.jupiter.api.BeforeEach
  void allowQueries() {
    mayWrite = ConnectionRules.mayWriteQueries;
    admin = ConnectionRules.admin;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> true; // the tests' database is an embedded one
  }

  @org.junit.jupiter.api.AfterEach
  void restore() {
    ConnectionRules.mayWriteQueries = mayWrite;
    ConnectionRules.admin = admin;
  }

  static Stream<String> reports() {
    return new TreeSet<>( QuickReports.ALL.keySet() ).stream();
  }

  // ------------------------------------------------------------------------------------------------------ helpers

  static Map<String, byte[]> entries( byte[] prpt ) throws Exception {
    Map<String, byte[]> out = new LinkedHashMap<>();
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( prpt ) ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        out.put( e.getName(), in.readAllBytes() );
      }
    }
    return out;
  }

  /** The file with one entry's content replaced (null: left out). */
  static byte[] with( byte[] prpt, String name, byte[] data ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream zo = new ZipOutputStream( out ) ) {
      for ( Map.Entry<String, byte[]> e : entries( prpt ).entrySet() ) {
        byte[] d = e.getKey().equals( name ) ? data : e.getValue();
        if ( d != null ) {
          zo.putNextEntry( new ZipEntry( e.getKey() ) );
          zo.write( d );
          zo.closeEntry();
        }
      }
    }
    return out.toByteArray();
  }

  static Element find( Section s, String id ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      Element e = s.getElement( i );
      Element f = id.equals( QuickIds.of( e ) ) ? e : e instanceof Section ? find( (Section) e, id ) : null;
      if ( f != null ) {
        return f;
      }
    }
    return null;
  }

  static Element get( MasterReport r, String id ) {
    Element e = find( r, id );
    assertNotNull( e, () -> id + " in " + QuickPrint.of( r ).elements.keySet() );
    return e;
  }

  static byte[] edit( byte[] prpt, Consumer<MasterReport> hand ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    hand.accept( r );
    return DocumentWriter.write( r );
  }

  /** Letters that don't pack much. */
  static String unpackable( int length ) {
    byte[] bytes = new byte[ length * 3 / 4 + 3 ];
    new java.util.Random( 3 ).nextBytes( bytes );
    return java.util.Base64.getEncoder().encodeToString( bytes ).substring( 0, length ).replace( '/', 'a' ).replace( '+', 'b' );
  }

  static List<String> codes( byte[] prpt ) throws Exception {
    return QuickSettings.open( DocumentIO.parse( prpt ) ).reasons.stream().map( r -> r.code ).distinct().collect( Collectors.toList() );
  }

  static List<String> changes( byte[] prpt ) throws Exception {
    return QuickSettings.open( DocumentIO.parse( prpt ) ).edits.changes.stream().map( String::valueOf ).collect( Collectors.toList() );
  }

  static QuickEdits.Result last;

  /** A Quick change: the report made again from new settings, with the author's edits put back. */
  static byte[] quick( byte[] prpt, JsonNode file ) throws Exception {
    MasterReport mine = DocumentIO.parse( prpt );
    QuickSettings.Opened o = QuickSettings.open( mine );
    assertTrue( o.quick(), () -> "opens in Quick: " + o.reasons );
    MasterReport next = DocumentIO.parse( QuickAgain.make( file ) );
    last = o.edits.putBack( mine, next );
    return DocumentWriter.write( next );
  }

  static ObjectNode spec( String name ) {
    return QuickReports.ALL.get( name ).deepCopy();
  }

  static Object chart( MasterReport r, String id, String property ) throws Exception {
    return new BeanUtility( get( r, id ).getAttributeExpression( CORE, "value" ) ).getProperty( property );
  }

  static void chart( MasterReport r, String id, String property, Object value ) {
    try {
      Expression x = get( r, id ).getAttributeExpression( CORE, "value" );
      new BeanUtility( x ).setProperty( property, value );
      get( r, id ).setAttributeExpression( CORE, "value", x );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
  }

  // ------------------------------------------------------------------------------------------------- what is stored

  @ParameterizedTest
  @MethodSource( "reports" )
  void aReportKeepsItsSettingsAndOpensInQuick( String name ) throws Exception {
    byte[] prpt = QuickAgain.make( name );
    byte[] saved = DocumentWriter.write( DocumentIO.parse( DocumentWriter.write( DocumentIO.parse( prpt ) ) ) );
    for ( String e : List.of( QuickSettings.SETTINGS, QuickSettings.GENERATED ) ) {
      assertEquals( new String( entries( prpt ).get( e ), StandardCharsets.UTF_8 ), new String( entries( saved ).get( e ), StandardCharsets.UTF_8 ) );
    }
    for ( byte[] b : List.of( prpt, saved ) ) {
      QuickSettings.Opened o = QuickSettings.open( DocumentIO.parse( b ) );
      assertEquals( List.of(), o.reasons );
      assertEquals( List.of(), o.edits.changes );
      assertTrue( o.quick() );
      assertEquals( QuickReports.ALL.get( name ).path( "columns" ), o.settings.path( "columns" ) );
    }
    assertTrue( QuickPrint.of( DocumentIO.parse( prpt ) ).added.isEmpty(), "every element has an id" );
    assertEquals( QuickReportInDesignerTest.csv( DocumentIO.parse( QuickReports.prpt( name ) ) ), QuickReportInDesignerTest.csv( DocumentIO.parse( saved ) ) );
  }

  @Test
  void isOnUnlessTurnedOffAndThenWritesNothing() throws Exception {
    // CWBA-707: on by default; an administrator can still turn it off for one release
    String before = System.getProperty( QuickSettings.ENABLED );
    try {
      System.clearProperty( QuickSettings.ENABLED );
      assertTrue( QuickSettings.enabled() );
      System.setProperty( QuickSettings.ENABLED, "TRUE" );
      assertTrue( QuickSettings.enabled() );
      System.setProperty( QuickSettings.ENABLED, "something" );
      assertTrue( QuickSettings.enabled(), "only false turns it off" );
      System.setProperty( QuickSettings.ENABLED, " False " );
      assertFalse( QuickSettings.enabled() );
      assertFalse( entries( QuickReports.prpt( "grouped" ) ).keySet().stream().anyMatch( e -> e.startsWith( "studio/" ) ) );
      assertEquals( List.of( "no-settings" ), codes( QuickReports.prpt( "grouped" ) ) );
    } finally {
      if ( before == null ) {
        System.clearProperty( QuickSettings.ENABLED );
      } else {
        System.setProperty( QuickSettings.ENABLED, before );
      }
    }
  }

  @Test
  void noPasswordAndNoQueryIsKept() throws Exception {
    ObjectNode file = spec( "grouped" );
    file.putObject( "source" ).put( "type", "sql" ).put( "name", "SampleData" ).put( "query", "SELECT SECRET_COLUMN FROM OLD_TABLE" ).put( "password", "hunter2secret" );
    file.with( "exec" ).put( "note", "FROM OLD_TABLE" );
    byte[] prpt = QuickAgain.make( file, "SELECT T, C, P, S, Q FROM SALES WHERE 'OLD_TABLE' <> T" );
    byte[] saved = edit( prpt, r -> {
      SQLReportDataFactory f = (SQLReportDataFactory) r.getDataFactory();
      DriverConnectionProvider cp = (DriverConnectionProvider) f.getConnectionProvider();
      cp.setProperty( "password", "hunter2secret" );
      f.setConnectionProvider( cp );
      f.setQuery( "default", "SELECT * FROM NEW_TABLE", null, null );
    } );
    for ( byte[] b : List.of( prpt, saved ) ) {
      for ( Map.Entry<String, byte[]> e : entries( b ).entrySet() ) {
        if ( e.getKey().startsWith( "studio/" ) ) {
          String text = new String( e.getValue(), StandardCharsets.UTF_8 );
          for ( String no : List.of( "OLD_TABLE", "NEW_TABLE", "SECRET_COLUMN", "SELECT", "hunter2secret", "jdbc:" ) ) {
            assertFalse( text.contains( no ), e.getKey() + " has " + no );
          }
        }
      }
    }
    // control: the search does find them where they belong
    assertTrue( entries( saved ).entrySet().stream().anyMatch( e -> new String( e.getValue(), StandardCharsets.UTF_8 ).contains( "NEW_TABLE" ) ) );
    assertTrue( codes( saved ).contains( "data" ) );
  }

  @Test
  void aSaveInDesignerWithAnotherQueryDropsTheSettings() throws Exception {
    byte[] prpt = QuickAgain.make( spec( "grouped" ) );
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ( (ObjectNode) doc.at( "/report/dataSources/0/sql/texts" ) ).put( "default", "SELECT T, C, P, S, Q FROM SALES" );
    byte[] saved = DocumentSave.save( prpt, doc );
    assertFalse( entries( saved ).keySet().stream().anyMatch( e -> e.startsWith( "studio/" ) ) );
    assertEquals( List.of( "no-settings" ), codes( saved ) );

    ObjectNode other = DocumentSaveTest.doc( prpt );
    other.with( "properties" ).put( "title", "Another title" );
    byte[] kept = DocumentSave.save( prpt, other );
    assertTrue( entries( kept ).containsKey( QuickSettings.SETTINGS ) );
    assertEquals( List.of(), codes( kept ) );
    assertEquals( "Another title", ReportSettings.read( DocumentIO.parse( quick( kept, spec( "grouped" ) ) ) ).path( "title" ).asText() );
  }

  // -------------------------------------------------------------------------------------------------------- limits

  @Test
  void entriesThatAreTooLargeDeepOrDamagedCountAsNone() throws Exception {
    byte[] prpt = QuickAgain.make( "plain" );
    String good = new String( entries( prpt ).get( QuickSettings.SETTINGS ), StandardCharsets.UTF_8 );
    String print = new String( entries( prpt ).get( QuickSettings.GENERATED ), StandardCharsets.UTF_8 );
    StringBuilder many = new StringBuilder( print.substring( 0, print.indexOf( "\"elements\":{" ) + 12 ) );
    for ( int i = 0; i <= QuickPrint.MAX_ELEMENTS; i++ ) {
      many.append( "\"x" ).append( i ).append( "\":{\"in\":null,\"type\":\"label\",\"properties\":{}}," );
    }
    many.append( print.substring( print.indexOf( "\"elements\":{" ) + 12 ) );
    Map<String, String> settings = new LinkedHashMap<>();
    settings.put( "empty", "" );
    settings.put( "not JSON", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><x>&e;</x>" );
    settings.put( "other settings than the report was made from", good.replace( "Plain", "Other" ) );
    settings.put( "no format", good.replace( "\"format\":1,", "" ) );
    settings.put( "an unknown old format", good.replace( "\"format\":1", "\"format\":0" ) );
    settings.put( "too deep", "{\"format\":1,\"settings\":{\"a\":" + "[".repeat( 100 ) + "]".repeat( 100 ) + "}}" );
    // text that doesn't pack much, as real settings: a file of one letter repeated is over the unpacked limits (CWBA-528)
    settings.put( "too large", "{\"format\":1,\"settings\":{\"a\":\"" + unpackable( QuickSettings.MAX_BYTES ) + "\"}}" );
    settings.put( "too many values", "{\"format\":1,\"settings\":{\"a\":[" + "1,".repeat( QuickSettings.MAX_TOKENS ) + "1]}}" );
    settings.put( "a name twice", good.replace( "{\"format\":1,", "{\"format\":1,\"format\":1," ) );
    for ( Map.Entry<String, String> s : settings.entrySet() ) {
      assertEquals( List.of( "unreadable-settings" ), codes( with( prpt, QuickSettings.SETTINGS, s.getValue().getBytes( StandardCharsets.UTF_8 ) ) ), s.getKey() );
    }
    assertEquals( List.of( "unreadable-settings" ), codes( with( prpt, QuickSettings.GENERATED, many.toString().getBytes( StandardCharsets.UTF_8 ) ) ) );
    assertEquals( List.of( "unreadable-settings" ), codes( with( prpt, QuickSettings.GENERATED, "{\"format\":1}".getBytes( StandardCharsets.UTF_8 ) ) ) );
    assertEquals( List.of( "unreadable-settings" ), codes( with( prpt, QuickSettings.GENERATED, null ) ) );
    assertEquals( List.of(), codes( with( prpt, QuickSettings.SETTINGS, good.getBytes( StandardCharsets.UTF_8 ) ) ), "control: rewriting the file alone changes nothing" );
  }

  @Test
  void aNewerFormatOpensInDesignerAndIsKept() throws Exception {
    byte[] newer = "{\"format\":2,\"anything\":{\"new\":true}}".getBytes( StandardCharsets.UTF_8 );
    byte[] prpt = with( QuickAgain.make( "grouped" ), QuickSettings.SETTINGS, newer );
    assertEquals( List.of( "newer-version" ), codes( prpt ) );
    ObjectNode doc = DocumentSaveTest.doc( prpt );
    ( (ObjectNode) doc.at( "/report/dataSources/0/sql/texts" ) ).put( "default", "SELECT T, C, P, S, Q FROM SALES" );
    byte[] saved = DocumentSave.save( prpt, doc );
    assertEquals( new String( newer, StandardCharsets.UTF_8 ), new String( entries( saved ).get( QuickSettings.SETTINGS ), StandardCharsets.UTF_8 ) );
    assertTrue( entries( saved ).containsKey( QuickSettings.GENERATED ) );
  }

  // ---------------------------------------------------------------------------------------------- edited by hand

  static void move( MasterReport r, String id ) {
    Element e = get( r, id );
    Band b = (Band) e.getParentSection();
    b.removeElement( e );
    b.addElement( 0, e );
  }

  @Test
  void aChangedLayoutCountsAsEditedByHand() throws Exception {
    byte[] prpt = QuickAgain.make( "charts" );
    String sales = "details/itemband/n:studio-detail/c:s";
    Map<String, Consumer<MasterReport>> edits = new LinkedHashMap<>();
    edits.put( "order", r -> move( r, sales ) );
    edits.put( "deleted", r -> ( (Band) get( r, sales ).getParentSection() ).removeElement( get( r, sales ) ) );
    edits.put( "added", r -> {
      Element note = new Element();
      note.setElementType( new LabelType() );
      note.setAttribute( CORE, "value", "Note" );
      r.getReportHeader().addElement( note );
    } );
    edits.put( "added (a copy)", r -> ( (Band) get( r, sales ).getParentSection() ).addElement( get( r, sales ).derive( true ) ) );
    edits.put( "moved", r -> get( r, sales ).getStyle().setStyleProperty( ElementStyleKeys.POS_X, 20f ) );
    edits.put( "moved (higher)", r -> get( r, "page-header/n:studio-column-header/c:s" ).getStyle().setStyleProperty( ElementStyleKeys.MIN_HEIGHT, 40f ) );
    edits.put( "content", r -> get( r, sales ).setAttribute( CORE, "field", "Q" ) );
    edits.put( "function", r -> ( (org.pentaho.reporting.engine.classic.core.function.ItemSumFunction) r.getExpressions().get( "studio_total_2_S" ) ).setField( "Q" ) );
    edits.put( "data", r -> r.setQueryLimit( 3 ) );
    for ( Map.Entry<String, Consumer<MasterReport>> e : edits.entrySet() ) {
      List<String> codes = codes( edit( prpt, e.getValue() ) );
      assertTrue( codes.contains( e.getKey().replaceAll( " .*", "" ) ), e.getKey() + ": " + codes );
    }
    ObjectNode mode = QuickSettings.mode( DocumentIO.parse( edit( prpt, edits.get( "order" ) ) ) );
    assertEquals( "designer", mode.path( "mode" ).asText() );
    assertEquals( "The order in the detail row was changed", mode.at( "/reasons/0/text" ).asText() );
    assertEquals( "The column Sales was deleted", QuickSettings.mode( DocumentIO.parse( edit( prpt, edits.get( "deleted" ) ) ) ).at( "/reasons/0/text" ).asText() );
  }

  // ---------------------------------------------------------------------------------- hand edits over Quick changes

  @Test
  void styleEditsStayOverEveryKindOfQuickChange() throws Exception {
    String sales = "details/itemband/n:studio-detail/c:s";
    byte[] hand = edit( QuickAgain.make( spec( "calculated" ) ), r -> {
      get( r, sales ).getStyle().setStyleProperty( TextStyleKeys.FONTSIZE, 14 );
      get( r, sales ).getStyle().setStyleProperty( ElementStyleKeys.PAINT, Color.BLUE );
      get( r, sales ).setAttribute( CORE, "format-string", "0.0" );
      FormulaExpression f = new FormulaExpression();
      f.setName( "mine" );
      f.setFormula( "=[S]*2" );
      r.addExpression( f );
    } );
    assertEquals( List.of(), codes( hand ) );
    Map<String, Consumer<ObjectNode>> changes = new LinkedHashMap<>();
    changes.put( "filter", f -> f.putArray( "filters" ).addObject().put( "id", "f1" ).put( "column", "T" ).put( "op", "IN" ).putArray( "values" ).add( "EMEA" ) );
    changes.put( "prompt", f -> f.putArray( "filters" ).addObject().put( "id", "f1" ).put( "column", "T" ).put( "op", "IN" ).putObject( "prompt" ).put( "label", "Region" ) );
    changes.put( "sorting", f -> f.putArray( "sorts" ).addObject().put( "column", "S" ).put( "dir", "DESC" ) );
    changes.put( "column added in front", f -> ( (ArrayNode) f.get( "columns" ) ).insert( 0, Json.parse( "{\"id\":\"q2\",\"column\":\"Q\",\"caption\":\"Pieces\",\"dataType\":\"NUMERIC\",\"summary\":\"SUM\"}" ) ) );
    changes.put( "column moved", f -> {
      ArrayNode c = (ArrayNode) f.get( "columns" );
      c.add( c.remove( 2 ) );
    } );
    changes.put( "heading", f -> ( (ObjectNode) f.at( "/columns/2" ) ).put( "caption", "Turnover" ) );
    changes.put( "outer group added", f -> ( (ArrayNode) f.get( "groups" ) ).insert( 0, Json.parse( "{\"id\":\"g9\",\"column\":\"P\",\"caption\":\"Line\",\"showSummary\":true}" ) ) );
    changes.put( "group removed", f -> f.putArray( "groups" ) );
    changes.put( "template", f -> f.with( "options" ).put( "template", "banded" ) );
    for ( Map.Entry<String, Consumer<ObjectNode>> c : changes.entrySet() ) {
      ObjectNode file = spec( "calculated" );
      c.getValue().accept( file );
      byte[] prpt = quick( hand, file );
      prpt = quick( prpt, file ); // and at the next change
      MasterReport r = DocumentIO.parse( prpt );
      assertEquals( 14, get( r, sales ).getStyle().getStyleProperty( TextStyleKeys.FONTSIZE ), c.getKey() );
      assertEquals( Color.BLUE, get( r, sales ).getStyle().getStyleProperty( ElementStyleKeys.PAINT ), c.getKey() );
      assertEquals( "0.0", get( r, sales ).getAttribute( CORE, "format-string" ), c.getKey() );
      assertNotNull( r.getExpressions().get( "mine" ), c.getKey() );
      assertEquals( List.of(), last.lost, c.getKey() );
      assertEquals( List.of(), codes( prpt ), c.getKey() );
      assertEquals( file.get( "columns" ), QuickSettings.open( r ).settings.get( "columns" ), c.getKey() );
    }
  }

  @Test
  void whatHasNoPlaceAnyMoreIsListedAndNothingPointsToAFunctionThatIsGone() throws Exception {
    byte[] hand = edit( QuickAgain.make( spec( "calculated" ) ), r -> {
      get( r, "details/itemband/n:studio-detail/c:q" ).getStyle().setStyleProperty( TextStyleKeys.BOLD, true );
      FormulaExpression f = new FormulaExpression();
      f.setName( "share" );
      f.setFormula( "=[studio_total_3_Q]/2" );
      r.addExpression( f );
      FormulaExpression rule = new FormulaExpression();
      rule.setFormula( "=[share]>1" );
      get( r, "details/itemband/n:studio-detail/c:s" ).setStyleExpression( ElementStyleKeys.VISIBLE, rule );
    } );
    ObjectNode file = spec( "calculated" );
    ( (ArrayNode) file.get( "columns" ) ).remove( 3 );
    byte[] prpt = quick( hand, file );
    assertEquals( List.of( "function share", "details/itemband/n:studio-detail/c:q style font-bold", "details/itemband/n:studio-detail/c:s rule visible" ).stream().sorted().collect( Collectors.toList() ),
      last.lost.stream().map( String::valueOf ).sorted().collect( Collectors.toList() ) );
    assertNull( DocumentIO.parse( prpt ).getExpressions().get( "share" ) );
  }

  @Test
  void chartEditsStayOverAQuickChangeOfTheSameChart() throws Exception {
    String bar = "g:g0/group-header/n:studio-chart-c1";
    byte[] hand = edit( QuickAgain.make( spec( "charts" ) ), r -> {
      chart( r, bar, "titleText", "My title" );
      chart( r, bar, "seriesColor", new String[] { "#112233", "#445566" } );
      chart( r, bar, "showGridlines", false );
      get( r, bar ).getStyle().setStyleProperty( ElementStyleKeys.PADDING_LEFT, 20f );
      chart( r, "report-footer/n:studio-chart-c2", "pieLabelFormat", "{0}" );
    } );
    assertEquals( List.of(), codes( hand ) );
    assertEquals( 5, changes( hand ).size(), () -> "only the five edits" );

    // other measure, so other axis title and format; the author's title and colours stay
    ObjectNode file = spec( "charts" );
    ( (ObjectNode) file.at( "/charts/0" ) ).putArray( "measures" ).add( "Q" );
    ( (ObjectNode) file.at( "/charts/0" ) ).put( "title", "Quick's title" );
    byte[] prpt = quick( hand, file );
    MasterReport r = DocumentIO.parse( prpt );
    assertEquals( "My title", chart( r, bar, "titleText" ) );
    assertEquals( "#112233", ( (String[]) chart( r, bar, "seriesColor" ) )[ 0 ] );
    assertEquals( false, chart( r, bar, "showGridlines" ) );
    assertEquals( "Qty", chart( r, bar, "valueAxisLabel" ) );
    assertEquals( 20f, get( r, bar ).getStyle().getStyleProperty( ElementStyleKeys.PADDING_LEFT ) );
    assertEquals( "{0}", chart( r, "report-footer/n:studio-chart-c2", "pieLabelFormat" ) );
    assertTrue( last.lost.isEmpty() && last.both.size() == 1, () -> "only the title was changed on both sides: " + last.both + last.lost );
    assertEquals( List.of(), codes( prpt ) );

    // another type of chart: what it has too stays, the rest is listed
    file = spec( "charts" );
    ( (ObjectNode) file.at( "/charts/0" ) ).put( "type", "pie" );
    r = DocumentIO.parse( quick( hand, file ) );
    assertEquals( "My title", chart( r, bar, "titleText" ) );
    assertEquals( List.of( bar + " formula core value showGridlines" ).toString(), last.lost.toString() );
    QuickReportInDesignerTest.pdf( r );
    last = null;

    // its fields or type changed by hand contradict the Quick settings
    assertEquals( List.of( "content" ), codes( edit( hand, x -> {
      Element e = get( x, bar );
      Expression d = (Expression) e.getAttribute( "http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0", "primary-dataset-expression" );
      try {
        new BeanUtility( d ).setProperty( "categoryColumn", "P" );
      } catch ( Exception ex ) {
        throw new IllegalStateException( ex );
      }
      e.setAttribute( "http://reporting.pentaho.org/namespaces/engine/classic/legacy/charting/1.0", "primary-dataset-expression", d );
    } ) ) );
  }

  static void all( Section s, List<Element> out ) {
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      out.add( s.getElement( i ) );
      if ( s.getElement( i ) instanceof Section ) {
        all( (Section) s.getElement( i ), out );
      }
    }
  }

  @Test
  void crosstabEditsStayOverQuickChanges() throws Exception {
    ObjectNode two = spec( "crosstab" );
    byte[] made = QuickAgain.make( two );
    // every cell and heading of the crosstab gets its own font size
    Map<String, Integer> sizes = new LinkedHashMap<>();
    byte[] hand = edit( made, r -> {
      List<Element> es = new ArrayList<>();
      all( r.getRootGroup(), es );
      for ( Element e : es ) {
        if ( !( e instanceof Section ) ) {
          int size = 20 + sizes.size();
          e.getStyle().setStyleProperty( TextStyleKeys.FONTSIZE, size );
          sizes.put( QuickIds.of( e ), size );
        }
      }
    } );
    assertTrue( sizes.size() >= 5, () -> "cells and headings: " + sizes );
    assertEquals( List.of(), codes( hand ) );
    assertEquals( sizes.size(), changes( hand ).size() );

    Map<String, Consumer<ObjectNode>> quick = new LinkedHashMap<>();
    quick.put( "heading", f -> ( (ObjectNode) f.at( "/columns/2" ) ).put( "caption", "Turnover" ) );
    quick.put( "format", f -> ( (ObjectNode) f.at( "/columns/2/format" ) ).put( "decimals", 0 ) );
    quick.put( "row field added in front", f -> f.with( "crosstab" ).putArray( "rows" ).add( "T" ).add( "C" ) );
    quick.put( "row field added inside", f -> f.with( "crosstab" ).putArray( "rows" ).add( "C" ).add( "T" ) );
    quick.put( "column field added", f -> f.with( "crosstab" ).putArray( "columns" ).add( "P" ).add( "T" ) );
    quick.put( "measure added", f -> f.with( "crosstab" ).putArray( "measures" ).add( "S" ).add( "Q" ) );
    quick.put( "measure added in front", f -> f.with( "crosstab" ).putArray( "measures" ).add( "Q" ).add( "S" ) );
    quick.put( "other measure", f -> f.with( "crosstab" ).putArray( "measures" ).add( "Q" ) );
    quick.put( "no totals", f -> f.with( "crosstab" ).put( "totals", false ) );
    for ( Map.Entry<String, Consumer<ObjectNode>> c : quick.entrySet() ) {
      ObjectNode file = spec( "crosstab" );
      c.getValue().accept( file );
      byte[] prpt = quick( hand, file );
      MasterReport r = DocumentIO.parse( prpt );
      List<String> wrong = new ArrayList<>();
      List<String> gone = new ArrayList<>();
      sizes.forEach( ( id, size ) -> {
        Element e = find( r, id );
        if ( e == null ) {
          gone.add( id );
        } else if ( !Integer.valueOf( size ).equals( e.getStyle().getStyleProperty( TextStyleKeys.FONTSIZE ) ) ) {
          wrong.add( id );
        }
      } );
      System.out.println( "CROSSTAB " + c.getKey() + ": kept " + ( sizes.size() - gone.size() - wrong.size() ) + " of " + sizes.size() + ", gone " + gone );
      assertEquals( List.of(), wrong, c.getKey() );
      assertEquals( gone.size(), last.lost.size(), c.getKey() + " " + last.lost );
      assertEquals( List.of(), codes( prpt ), c.getKey() );
      assertFalse( QuickReportInDesignerTest.csv( r ).isBlank(), c.getKey() );
    }
  }
}
