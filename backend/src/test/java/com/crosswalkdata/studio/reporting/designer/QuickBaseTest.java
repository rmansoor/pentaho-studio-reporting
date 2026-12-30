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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys;
import org.pentaho.reporting.engine.classic.core.style.TextStyleKeys;
import com.crosswalkdata.studio.reporting.prd.QuickAgain;
import com.crosswalkdata.studio.reporting.prd.QuickReports;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-384: Quick changes of a report that isn't saved, and undo across both modes and past a save. */
class QuickBaseTest {
  private static final String SALES = "details/itemband/n:studio-detail/c:s";

  @BeforeAll
  static void boot() throws Exception {
    QuickReports.boot();
  }

  private QuickBase.Maker maker;
  private Supplier<Boolean> enabled;
  private Supplier<Boolean> quickWrite;
  private Supplier<Boolean> mayWrite;
  private Supplier<Boolean> admin;

  @BeforeEach
  void hooks() {
    maker = QuickBase.maker;
    enabled = QuickBase.enabled;
    quickWrite = QuickBase.mayWriteQueries;
    mayWrite = ConnectionRules.mayWriteQueries;
    admin = ConnectionRules.admin;
    QuickBase.maker = QuickAgain::make;
    QuickBase.enabled = () -> true;
    QuickBase.mayWriteQueries = () -> true;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> true;
    QuickBase.clear();
  }

  @AfterEach
  void restore() {
    QuickBase.maker = maker;
    QuickBase.enabled = enabled;
    QuickBase.mayWriteQueries = quickWrite;
    ConnectionRules.mayWriteQueries = mayWrite;
    ConnectionRules.admin = admin;
    QuickBase.clear();
  }

  // ------------------------------------------------------------------------------------- what the browser does

  /** The state of the browser and the file on the server. */
  private static final class Session {
    byte[] file;
    ObjectNode state;
    ObjectNode answer;

    Session( byte[] file, String name ) throws Exception {
      this.file = file;
      this.state = Json.MAPPER.createObjectNode();
      state.set( "document", DocumentSaveTest.doc( file ) );
      // as GET quick/settings gives them, with the exec the browser adds
      ObjectNode settings = (ObjectNode) QuickSettings.full( report(), QuickSettings.open( report() ).settings );
      settings.remove( "source" );
      settings.set( "exec", spec( name ).get( "exec" ) );
      state.set( "settings", settings );
    }

    /** A Quick change. @return the state before it, as undo has it */
    ObjectNode quick( JsonNode settings ) throws Exception {
      return next( QuickBase.change( file, state, settings, Locale.US ) );
    }

    ObjectNode rebuild() throws Exception {
      return next( QuickBase.change( file, state, null, Locale.US ) );
    }

    private ObjectNode next( ObjectNode a ) {
      answer = a;
      ObjectNode before = a.has( "before" ) ? (ObjectNode) a.get( "before" ) : state;
      state = Json.MAPPER.createObjectNode();
      for ( String k : List.of( "document", "settings", "rebuilt" ) ) {
        state.set( k, a.get( k ) );
      }
      return before;
    }

    void save() throws Exception {
      QuickBase.clear(); // the next call may come to another server, or much later
      byte[] saved = QuickBase.edited( file, state );
      file = saved == null ? file : saved;
    }

    MasterReport report() throws Exception {
      return DocumentIO.parse( file );
    }

    /** The unchanged report, as after a Quick change. */
    ObjectNode quickState() throws Exception {
      return quick( changed( "calculated", f -> { } ) );
    }

    ObjectNode node( String id ) {
      return DocumentNodes.byId( state.at( "/document/report" ), id );
    }

    String mode() throws Exception {
      return QuickSettings.mode( report() ).path( "mode" ).asText();
    }
  }

  private static final class DocumentNodes {
    static ObjectNode byId( JsonNode n, String id ) {
      if ( id.equals( n.path( "id" ).asText() ) ) {
        return (ObjectNode) n;
      }
      for ( String list : List.of( "children", "subreports" ) ) {
        for ( JsonNode c : n.path( list ) ) {
          ObjectNode f = byId( c, id );
          if ( f != null ) {
            return f;
          }
        }
      }
      return null;
    }
  }

  private static ObjectNode spec( String name ) {
    return QuickReports.ALL.get( name ).deepCopy();
  }

  private static ObjectNode changed( String name, Consumer<ObjectNode> c ) {
    ObjectNode f = spec( name );
    c.accept( f );
    return f;
  }

  private static void size( ObjectNode node, int size ) {
    assertNotNull( node );
    node.with( "styles" ).put( "font-size", String.valueOf( size ) );
  }

  private static Object size( MasterReport r, String id ) {
    return QuickSettingsTest.get( r, id ).getStyle().getStyleProperty( TextStyleKeys.FONTSIZE );
  }

  private static ArrayNode cells( Session s ) {
    return (ArrayNode) s.node( "q:details/itemband/n:studio-detail" ).get( "children" );
  }

  private static Set<String> ids( JsonNode n, Set<String> out ) {
    String id = n.path( "id" ).asText( "" );
    assertTrue( id.equals( "r" ) || id.startsWith( "q:" ) || id.startsWith( "h:" ), "id " + id );
    assertTrue( out.add( id ), "twice: " + id );
    n.path( "children" ).forEach( c -> ids( c, out ) );
    n.path( "subreports" ).forEach( c -> ids( c, out ) );
    return out;
  }

  private static final Consumer<ObjectNode> DESC = f -> f.putArray( "sorts" ).addObject().put( "column", "S" ).put( "dir", "DESC" );
  private static final Consumer<ObjectNode> HEADING = f -> ( (ObjectNode) f.at( "/columns/2" ) ).put( "caption", "Turnover" );
  private static final Consumer<ObjectNode> NO_QTY = f -> ( (ArrayNode) f.get( "columns" ) ).remove( 3 );

  // -------------------------------------------------------------------------------------- a change, and a save

  @ParameterizedTest
  @ValueSource( strings = { "calculated", "charts", "crosstab" } )
  void aDesignerEditStaysOverAQuickChangeThatIsThenSaved( String name ) throws Exception {
    Session s = new Session( QuickAgain.make( spec( name ) ), name );
    byte[] before = s.file;
    String text = "page-header/n:studio-column-header/c:s";
    boolean crosstab = "crosstab".equals( name );
    if ( !crosstab ) {
      size( DocumentNodes.byId( s.state.at( "/document/report" ), place( s.file, text ) ), 17 );
    }
    s.quick( changed( name, HEADING ) );
    assertEquals( before, s.file, "nothing is saved by a change" );
    ids( s.state.at( "/document/report" ), new HashSet<>() );
    assertEquals( "quick", s.answer.at( "/quick/mode" ).asText(), s.answer.path( "quick" ).toString() );
    s.save();
    assertEquals( "quick", s.mode(), () -> String.valueOf( mode( s ) ) );
    assertEquals( "Turnover", QuickSettings.open( s.report() ).settings.at( "/columns/2/caption" ).asText() );
    if ( !crosstab ) {
      assertEquals( 17, size( s.report(), text ) );
      assertEquals( "Turnover", QuickSettingsTest.get( s.report(), text ).getAttribute( QuickSettingsTest.CORE, "value" ) );
      assertEquals( "style", s.answer.at( "/kept/0/code" ).asText() );
      assertEquals( "column", s.answer.at( "/kept/0/kind" ).asText() );
    }
    assertFalse( QuickReportInDesignerTest.csv( s.report() ).isBlank() );
    // the next change and a save without one
    s.quick( changed( name, HEADING.andThen( DESC ) ) );
    s.save();
    assertEquals( "quick", s.mode() );
    assertNull( QuickBase.edited( s.file, without( s.state, "rebuilt" ) ), "nothing changed since" );
  }

  private static ObjectNode without( ObjectNode n, String key ) {
    ObjectNode out = n.deepCopy();
    out.remove( key );
    return out;
  }

  private static ObjectNode mode( Session s ) {
    try {
      return QuickSettings.mode( s.report() );
    } catch ( Exception e ) {
      throw new IllegalStateException( e );
    }
  }

  /** The place in the file of an element Quick made. */
  private static String place( byte[] file, String id ) throws Exception {
    MasterReport r = DocumentIO.parse( file );
    return place( r, "r", QuickSettingsTest.get( r, id ) );
  }

  private static String place( org.pentaho.reporting.engine.classic.core.Section in, String at, Element e ) {
    for ( int i = 0; i < in.getElementCount(); i++ ) {
      if ( in.getElement( i ) == e ) {
        return at + "." + i;
      }
      if ( in.getElement( i ) instanceof org.pentaho.reporting.engine.classic.core.Section ) {
        String p = place( (org.pentaho.reporting.engine.classic.core.Section) in.getElement( i ), at + "." + i, e );
        if ( p != null ) {
          return p;
        }
      }
    }
    return null;
  }

  // ------------------------------------------------------------------------------------------------------ undo

  @Test
  void aQuickChangeCanBeUndoneAfterASave() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    String csv = QuickReportInDesignerTest.csv( s.report() );
    ObjectNode before = s.quick( changed( "calculated", NO_QTY ) );
    s.save();
    assertNull( QuickSettingsTest.find( s.report(), "details/itemband/n:studio-detail/c:q" ) );
    assertFalse( csv.equals( QuickReportInDesignerTest.csv( s.report() ) ) );
    s.state = before;
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
    assertEquals( csv, QuickReportInDesignerTest.csv( s.report() ) );
    assertEquals( spec( "calculated" ).get( "columns" ), QuickSettings.open( s.report() ).settings.get( "columns" ) );
  }

  @Test
  void aDesignerChangeAndAQuickChangeCanBothBeUndoneAfterASave() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    String csv = QuickReportInDesignerTest.csv( s.report() );
    size( DocumentNodes.byId( s.state.at( "/document/report" ), place( s.file, SALES ) ), 17 );
    size( DocumentNodes.byId( s.state.at( "/document/report" ), place( s.file, "details/itemband/n:studio-detail/c:q" ) ), 18 );
    ObjectNode before = s.quick( changed( "calculated", NO_QTY ) );
    assertEquals( "font-size", s.answer.at( "/lost/0/property" ).asText(), s.answer.get( "lost" ).toString() );
    s.save();
    assertEquals( 17, size( s.report(), SALES ) );

    s.state = before; // undo the Quick change: the column is back with its size
    s.save();
    assertEquals( 17, size( s.report(), SALES ) );
    assertEquals( 18, size( s.report(), "details/itemband/n:studio-detail/c:q" ) );
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );

    // undo the Designer's: the browser's own step, on the ids of the state before the Quick change
    for ( String id : List.of( SALES, "details/itemband/n:studio-detail/c:q" ) ) {
      s.node( "q:" + id ).with( "styles" ).put( "font-size", "10" );
      s.node( "q:" + id ).with( "styles" ).remove( "font-size" );
    }
    s.save();
    assertEquals( csv, QuickReportInDesignerTest.csv( s.report() ) );
    assertEquals( List.of(), QuickSettings.open( s.report() ).edits.changes );
  }

  static java.util.stream.Stream<String> reports() {
    return QuickSettingsTest.reports();
  }

  /** With the date, the user and the filters printed, which are other texts each time the report is made. */
  @ParameterizedTest
  @org.junit.jupiter.params.provider.MethodSource( "reports" )
  void everyReportCanBeChangedSavedUndoneAndSaved( String name ) throws Exception {
    Consumer<ObjectNode> bands = f -> {
      ObjectNode b = f.with( "options" ).with( "bands" );
      b.with( "header" ).putObject( "left" ).put( "token", "datetime" );
      b.with( "header" ).putObject( "right" ).put( "token", "user" );
      b.with( "footer" ).putObject( "left" ).put( "token", "filters" );
      b.with( "footer" ).putObject( "center" ).put( "token", "date" );
      f.remove( "subreports" ); // QuickAgain makes them only without changes
    };
    ObjectNode file = changed( name, bands );
    Session s = new Session( QuickAgain.make( file ), name );
    assertTrue( new String( QuickSettingsTest.entries( s.file ).get( "layout.xml" ) ).contains( "user" ), "control: the user is in the report" );
    ObjectNode before = s.quick( changed( name, bands.andThen( f -> f.put( "title", "Another" ) ).andThen( f -> ( (ObjectNode) f.at( "/columns/0" ) ).put( "caption", "First" ) ) ) );
    assertEquals( "quick", s.answer.at( "/quick/mode" ).asText(), s.answer.get( "quick" ).toString() );
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
    assertEquals( List.of(), QuickSettings.open( s.report() ).edits.changes, "what is printed anew each time isn't an edit" );
    s.state = before;
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
    assertEquals( List.of(), QuickSettings.open( s.report() ).edits.changes );
    // without the checksums, or with false ones, such texts count as the author's, and the report is still compared as it is
    s.state = before.deepCopy();
    ( (ObjectNode) s.state.get( "document" ) ).put( "made", "AAAAAAAA" );
    s.save();
    assertTrue( QuickSettings.open( s.report() ).edits.changes.stream().anyMatch( c -> c.key.equals( "attr " + QuickSettingsTest.CORE + " value" ) ) );
    s.state = before; // a hand edit in the file where the older step has Quick's own value
    s.save();
    assertEquals( List.of(), QuickSettings.open( s.report() ).edits.changes );
    assertEquals( file.get( "columns" ), QuickSettings.open( s.report() ).settings.get( "columns" ) );
  }

  @Test
  void elementsMadeByHandKeepTheirIdsOverSaves() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    s.quick( changed( "calculated", DESC ) );
    ObjectNode before = s.state.deepCopy();
    ObjectNode note = cells( s ).get( 0 ).deepCopy();
    note.put( "id", "new:abc-1" ).put( "type", "label" );
    note.putObject( "attributes" ).putObject( QuickSettingsTest.CORE ).put( "value", "Note" );
    note.remove( List.of( "attributeExpressions", "styleExpressions", "name" ) );
    cells( s ).add( note );
    s.save();
    assertEquals( "designer", s.mode() );
    s.save(); // the browser still has the id new:abc-1
    MasterReport r = s.report();
    assertEquals( 1, QuickPrint.of( r ).added.size() );
    size( s.node( "new:abc-1" ), 15 );
    s.save();
    List<Element> all = new ArrayList<>();
    QuickSettingsTest.all( s.report(), all );
    assertEquals( 1, all.stream().filter( e -> "Note".equals( e.getAttribute( QuickSettingsTest.CORE, "value" ) ) ).count() );

    s.state = before;
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
  }

  @Test
  void undoPastASaveWithAnotherQueryBringsTheSettingsBack() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "grouped" ) ), "grouped" );
    s.quick( changed( "grouped", DESC ) );
    ObjectNode before = s.state.deepCopy();
    ( (ObjectNode) s.state.at( "/document/report/dataSources/0/sql/texts" ) ).put( "default", "SELECT T, C, P, S, Q FROM SALES WHERE S > 1" );
    s.save();
    assertFalse( QuickSettings.mode( s.report() ).path( "hasSettings" ).asBoolean(), "another query: Quick can't be used any more" );
    s.state = before;
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
  }

  // ------------------------------------------------------------------------------------- a layout edited by hand

  private Session byHand() throws Exception {
    Session s = new Session( QuickSettingsTest.edit( QuickAgain.make( spec( "calculated" ) ), r -> {
      QuickSettingsTest.move( r, SALES );
      QuickSettingsTest.get( r, SALES ).getStyle().setStyleProperty( ElementStyleKeys.MIN_WIDTH, 33f );
      QuickSettingsTest.get( r, "details/itemband/n:studio-detail/c:c" ).getStyle().setStyleProperty( TextStyleKeys.FONTSIZE, 19 );
    } ), "calculated" );
    assertEquals( "designer", s.mode() );
    return s;
  }

  private static List<String> order( MasterReport r ) {
    List<String> out = new ArrayList<>();
    org.pentaho.reporting.engine.classic.core.Section b = (org.pentaho.reporting.engine.classic.core.Section) QuickSettingsTest.get( r, "details/itemband/n:studio-detail" );
    for ( int i = 0; i < b.getElementCount(); i++ ) {
      out.add( com.crosswalkdata.studio.reporting.prd.QuickIds.of( b.getElement( i ) ).replaceAll( ".*/", "" ) );
    }
    return out;
  }

  @Test
  void aLayoutEditedByHandKeepsItsPlacesWithLimitedQuickChanges() throws Exception {
    Map<String, Consumer<ObjectNode>> can = new LinkedHashMap<>();
    can.put( "sorting", DESC );
    can.put( "heading", HEADING );
    can.put( "another field", f -> ( (ObjectNode) f.at( "/columns/2" ) ).put( "column", "Q" ) );
    can.put( "format", f -> ( (ObjectNode) f.at( "/columns/2" ) ).putObject( "format" ).put( "decimals", 0 ) );
    can.put( "field removed", NO_QTY );
    can.put( "filter", f -> f.putArray( "filters" ).addObject().put( "id", "f1" ).put( "column", "T" ).put( "op", "IN" ).putArray( "values" ).add( "EMEA" ) );
    for ( Map.Entry<String, Consumer<ObjectNode>> c : can.entrySet() ) {
      Session s = byHand();
      List<String> places = order( s.report() );
      ObjectNode before = s.quick( changed( "calculated", c.getValue() ) );
      s.save();
      MasterReport r = s.report();
      assertEquals( "designer", s.mode(), c.getKey() );
      assertFalse( s.state.path( "rebuilt" ).asBoolean(), c.getKey() );
      places.removeIf( x -> "field removed".equals( c.getKey() ) && x.equals( "c:q" ) );
      assertEquals( places, order( r ), c.getKey() );
      assertEquals( 33f, QuickSettingsTest.get( r, SALES ).getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ), c.getKey() );
      assertEquals( 19, size( r, "details/itemband/n:studio-detail/c:c" ), c.getKey() );
      assertFalse( QuickSettings.open( r ).edits.dataChanged(), c.getKey() );
      assertFalse( QuickReportInDesignerTest.csv( r ).isBlank(), c.getKey() );
      if ( c.getKey().equals( "another field" ) ) {
        assertEquals( "Q", QuickSettingsTest.get( r, SALES ).getAttribute( QuickSettingsTest.CORE, "field" ) );
      }
      // and back, after the save
      s.state = before;
      s.save();
      assertEquals( order( byHand().report() ), order( s.report() ), c.getKey() );
      assertEquals( QuickReportInDesignerTest.csv( byHand().report() ), QuickReportInDesignerTest.csv( s.report() ), c.getKey() );
      assertTrue( QuickSettings.open( s.report() ).edits != null, c.getKey() );
    }
    Map<String, Consumer<ObjectNode>> cannot = new LinkedHashMap<>();
    cannot.put( "field added", f -> ( (ArrayNode) f.get( "columns" ) ).add( Json.parse( "{\"id\":\"q2\",\"column\":\"Q\",\"caption\":\"Pieces\",\"dataType\":\"NUMERIC\"}" ) ) );
    cannot.put( "group added", f -> ( (ArrayNode) f.get( "groups" ) ).add( Json.parse( "{\"id\":\"g9\",\"column\":\"P\",\"caption\":\"Line\"}" ) ) );
    cannot.put( "group removed", f -> f.putArray( "groups" ) );
    cannot.put( "order", f -> ( (ArrayNode) f.get( "columns" ) ).add( ( (ArrayNode) f.get( "columns" ) ).remove( 2 ) ) );
    for ( Map.Entry<String, Consumer<ObjectNode>> c : cannot.entrySet() ) {
      Session s = byHand();
      DocumentApplier.Refused no = assertThrows( DocumentApplier.Refused.class, () -> s.quick( changed( "calculated", c.getValue() ) ), c.getKey() );
      assertTrue( no.getMessage().contains( "rebuild the layout" ), no.getMessage() );
    }
  }

  @Test
  void rebuildingTheLayoutListsWhatIsLostAndCanBeUndoneAfterASave() throws Exception {
    Session s = byHand();
    List<String> places = order( s.report() );
    ObjectNode before = s.rebuild();
    List<String> lost = new ArrayList<>();
    s.answer.get( "lost" ).forEach( l -> lost.add( l.path( "code" ).asText() ) );
    assertTrue( lost.contains( "order" ), lost.toString() );
    assertEquals( "quick", s.answer.at( "/quick/mode" ).asText() );
    s.save();
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
    assertEquals( 19, size( s.report(), "details/itemband/n:studio-detail/c:c" ) );
    assertEquals( 33f, QuickSettingsTest.get( s.report(), SALES ).getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ), "widths are kept" );
    assertEquals( order( DocumentIO.parse( QuickAgain.make( spec( "calculated" ) ) ) ), order( s.report() ) );
    // a full Quick change is possible again, before and after the save
    s.quick( changed( "calculated", f -> ( (ArrayNode) f.get( "columns" ) ).add( Json.parse( "{\"id\":\"q2\",\"column\":\"Q\",\"caption\":\"Pieces\",\"dataType\":\"NUMERIC\"}" ) ) ) );
    s.save();
    assertTrue( order( s.report() ).contains( "c:q2" ) );

    s.state = before;
    s.save();
    assertEquals( places, order( s.report() ) );
    assertEquals( 33f, QuickSettingsTest.get( s.report(), SALES ).getStyle().getStyleProperty( ElementStyleKeys.MIN_WIDTH ) );
    assertEquals( "designer", s.mode() );
  }

  // ------------------------------------------------------------------------------------- nothing is believed

  @Test
  void aWrongRebuiltGivesAReportEditedByHandOrARefusal() throws Exception {
    Session s = byHand();
    s.rebuild();
    List<ObjectNode> wrong = new ArrayList<>();
    wrong.add( without( s.state, "rebuilt" ) ); // rebuilt, and the browser says it isn't
    ObjectNode hand = byHand().quickState();
    wrong.add( hand.deepCopy().put( "rebuilt", true ) ); // edited by hand, and the browser says rebuilt
    for ( ObjectNode w : wrong ) {
      QuickBase.clear();
      byte[] saved = null;
      try {
        saved = QuickBase.edited( s.file, w );
      } catch ( DocumentApplier.Refused refused ) {
        continue;
      }
      MasterReport r = DocumentIO.parse( saved == null ? s.file : saved );
      // what the file says about itself must be what is in it
      boolean madeByQuick = order( r ).equals( order( DocumentIO.parse( QuickAgain.make( spec( "calculated" ) ) ) ) );
      assertEquals( madeByQuick ? "quick" : "designer", QuickSettings.mode( r ).path( "mode" ).asText() );
      assertFalse( QuickReportInDesignerTest.csv( r ).isBlank() );
    }
  }

  @Test
  void settingsThatDontBelongToTheDocumentMakeItEditedByHand() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    s.quick( changed( "calculated", DESC ) );
    s.state.set( "settings", changed( "calculated", NO_QTY ) );
    s.save();
    assertEquals( "designer", s.mode() );
  }

  @Test
  void aChangeOfOnlyTheQueryIsMadeAndCanBeUndoneAfterASave() throws Exception {
    QuickBase.maker = f -> QuickAgain.make( f, f.at( "/source/query" ).asText() );
    Consumer<ObjectNode> sql = f -> f.putObject( "source" ).put( "type", "sql" ).put( "name", "DB" ).put( "query", "SELECT T, C, P, S, Q FROM SALES ORDER BY T, C, P" );
    Session s = new Session( QuickBase.maker.make( changed( "grouped", sql ) ), "grouped" );
    s.state.set( "settings", changed( "grouped", sql ) );
    String csv = QuickReportInDesignerTest.csv( s.report() );
    ObjectNode before = s.quick( changed( "grouped", sql.andThen( f -> f.with( "source" ).put( "query", "SELECT T, C, P, S, Q FROM SALES WHERE T = 'EMEA' ORDER BY T, C, P" ) ) ) );
    s.save();
    assertTrue( QuickSettings.full( s.report(), QuickSettings.open( s.report() ).settings ).at( "/source/query" ).asText().contains( "EMEA" ) );
    assertFalse( csv.equals( QuickReportInDesignerTest.csv( s.report() ) ) );
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
    s.state = before;
    s.save();
    assertEquals( csv, QuickReportInDesignerTest.csv( s.report() ) );
    assertEquals( "quick", s.mode(), () -> mode( s ).toString() );
  }

  @Test
  void settingsThatCantMakeTheReportAreRefused() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    assertThrows( DocumentApplier.Refused.class, () -> s.quick( without( spec( "calculated" ), "exec" ) ) );
    s.state.set( "settings", changed( "calculated", NO_QTY ) ); // not the file's, with the file's document
    assertThrows( DocumentApplier.Refused.class, () -> s.quick( spec( "calculated" ) ) );
  }

  /** What a sub-report takes from its parent and gives back (RD-6.2) isn't in the Quick settings: a change in Quick would undo it. */
  @ParameterizedTest
  @ValueSource( strings = { "inputMappings", "exportMappings" } )
  void aSubReportsParametersEditedByHandAreNeverUndoneByQuick( String list ) throws Exception {
    String name = "master-detail";
    QuickBase.maker = f -> QuickAgain.make( name );
    byte[] made = QuickAgain.make( name );
    new Session( made, name ).quick( spec( name ) ); // possible without the edit

    // edited in the browser, not saved: refused, and the edit can still be saved
    Session s = new Session( made, name );
    mappings( s.state, list ).addObject().put( "name", "HAND" ).put( "alias", "HAND" );
    JsonNode edited = mappings( s.state, list ).deepCopy();
    refusedForItsData( s );
    assertEquals( edited, mappings( s.state, list ), "still in the browser" );
    byte[] saved = DocumentSave.save( made, s.state.get( "document" ) );
    ObjectNode read = Json.MAPPER.createObjectNode();
    read.set( "document", DocumentSaveTest.doc( saved ) );
    assertEquals( edited, mappings( read, list ), "in the file" );
    assertFalse( QuickSettings.mode( DocumentIO.parse( saved ) ).path( "hasSettings" ).asBoolean(), "not offered in Quick" );

    // saved by a program that keeps the entries, as Report Designer does
    MasterReport r = DocumentIO.parse( made );
    DocumentApplier.apply( r, DocumentReader.read( r, Locale.US ), s.state.get( "document" ) );
    s = new Session( DocumentWriter.write( r ), name );
    assertEquals( edited, mappings( s.state, list ) );
    assertEquals( "data", mode( s ).at( "/reasons/0/code" ).asText(), mode( s ).toString() );
    refusedForItsData( s );
    assertEquals( edited, mappings( s.state, list ) );
  }

  /**
   * The contract's "Before the first change to the data": the browser applies the settings unchanged and goes on with
   * "before". So a save that removes the Quick settings can be undone, also in a session with only Designer changes.
   */
  @ParameterizedTest
  @ValueSource( strings = { "query", "query, edited by hand", "inputMappings", "exportMappings", "deleted", "added" } )
  void aChangeOfTheDataCanBeUndoneAfterASaveWithoutAnyQuickChange( String what ) throws Exception {
    boolean query = what.startsWith( "query" );
    String name = query ? "calculated" : "master-detail";
    if ( !query ) {
      QuickBase.maker = f -> QuickAgain.make( name );
    }
    Session s = what.endsWith( "by hand" ) ? byHand() : new Session( QuickAgain.make( spec( name ) ), name );
    if ( !query ) {
      s = new Session( QuickAgain.make( name ), name );
    }
    String mode = s.mode();
    String text = "page-header/n:studio-column-header/c:s";
    size( DocumentNodes.byId( s.state.at( "/document/report" ), place( s.file, text ) ), 17 ); // not saved yet
    String csv = QuickReportInDesignerTest.csv( DocumentIO.parse( DocumentSave.save( s.file, s.state.get( "document" ) ) ) );

    ObjectNode before = s.quick( s.state.get( "settings" ) );
    s.state = before.deepCopy();
    if ( query ) {
      ( (ObjectNode) s.state.at( "/document/report/dataSources/0/sql/texts" ) ).put( "default", "SELECT T, C, P, S, Q FROM SALES WHERE S > 1" );
    } else if ( what.endsWith( "Mappings" ) ) {
      mappings( s.state, what ).addObject().put( "name", "HAND" ).put( "alias", "HAND" );
    } else {
      changeSubReports( s.state.at( "/document/report" ), what );
    }
    s.save();
    assertFalse( QuickSettings.mode( s.report() ).path( "hasSettings" ).asBoolean(), "the change is saved, without the settings" );
    assertEquals( 17, size( s.report(), text ) );

    s.state = before;
    s.save();
    ObjectNode now = QuickSettings.mode( s.report() );
    assertTrue( now.path( "hasSettings" ).asBoolean(), now.toString() );
    assertEquals( mode, now.path( "mode" ).asText(), now.toString() );
    assertEquals( 17, size( s.report(), text ), "the edit from before the change is still there" );
    assertEquals( csv, QuickReportInDesignerTest.csv( s.report() ) );
    s.quick( s.state.get( "settings" ) ); // Quick works again
  }

  /** Deletes the first sub-report, or adds a new one (as the designer makes it) behind it. */
  private static boolean changeSubReports( JsonNode n, String what ) {
    for ( String list : List.of( "children", "subreports" ) ) {
      for ( int i = 0; i < n.path( list ).size(); i++ ) {
        ArrayNode in = (ArrayNode) n.get( list );
        if ( "sub-report".equals( in.get( i ).path( "type" ).asText() ) ) {
          if ( "deleted".equals( what ) ) {
            in.remove( i );
          } else {
            in.insert( i + 1, SubReportInsertTest.skeleton( "Added" ) );
          }
          return true;
        }
        if ( changeSubReports( in.get( i ), what ) ) {
          return true;
        }
      }
    }
    return false;
  }

  private static void refusedForItsData( Session s ) {
    byte[] file = s.file.clone();
    for ( org.junit.jupiter.api.function.Executable e : List.<org.junit.jupiter.api.function.Executable>of( () -> s.quick( spec( "master-detail" ) ), s::rebuild ) ) {
      String why = assertThrows( DocumentApplier.Refused.class, e ).getMessage();
      assertTrue( why.contains( "data source or query was changed" ), why );
    }
    assertTrue( java.util.Arrays.equals( file, s.file ), "the file is as it was" );
  }

  private static ArrayNode mappings( ObjectNode state, String list ) {
    return (ArrayNode) SubReportTabTest.subReports( state.at( "/document/report" ), new ArrayList<>() ).get( 0 ).get( list );
  }

  @Test
  void aDocumentWithPlacesInTheFileIsRefusedWithSettings() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "calculated" ) ), "calculated" );
    s.state.set( "settings", spec( "calculated" ) );
    assertThrows( DocumentApplier.Refused.class, () -> QuickBase.edited( s.file, s.state ) );
  }

  @Test
  void withoutTheRightToWriteQueriesOnlyTheReportsOwnRuns() {
    ObjectNode own = (ObjectNode) Json.parse( "{\"type\":\"sql\",\"name\":\"DB\",\"query\":\"SELECT 1\"}" );
    ObjectNode f = Json.MAPPER.createObjectNode();
    f.set( "source", own.deepCopy() );
    assertEquals( own, QuickBase.source( f, own, false ).get( "source" ) );
    ( (ObjectNode) f.get( "source" ) ).remove( "query" );
    assertEquals( own, QuickBase.source( f, own, false ).get( "source" ) );
    assertEquals( own, QuickBase.source( f, own, true ).get( "source" ) );
    for ( String other : List.of( "{\"type\":\"sql\",\"name\":\"DB\",\"query\":\"SELECT 2\"}", "{\"type\":\"sql\",\"name\":\"Other\"}", "{\"type\":\"mdx\",\"name\":\"DB\"}" ) ) {
      f.set( "source", Json.parse( other ) );
      assertThrows( SecurityException.class, () -> QuickBase.source( f, own, false ), other );
    }
    f.set( "source", own );
    assertThrows( SecurityException.class, () -> QuickBase.source( f, Json.MAPPER.createObjectNode(), false ) );
  }

  @Test
  void nothingIsDoneWithTheSettingOff() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "grouped" ) ), "grouped" );
    QuickBase.enabled = () -> false;
    assertThrows( DocumentApplier.Refused.class, () -> s.quick( spec( "grouped" ) ) );
    s.state.set( "settings", spec( "grouped" ) );
    assertThrows( DocumentApplier.Refused.class, () -> QuickBase.edited( s.file, s.state ) );
    assertEquals( 404, QuickResource.settingsOf( "/a.prpt" ).status() );
  }

  @Test
  void aComparisonThatFailsDoesntStopASave() throws Exception {
    byte[] prpt = QuickAgain.make( spec( "grouped" ) );
    MasterReport r = DocumentIO.parse( prpt );
    QuickSettings.dropStale( r, x -> {
      throw new IllegalStateException( "damaged" );
    } );
    QuickSettings.dropStale( r, x -> {
      throw new StackOverflowError();
    } );
    Map<String, byte[]> was = QuickSettingsTest.entries( prpt );
    Map<String, byte[]> now = QuickSettingsTest.entries( DocumentWriter.write( r ) );
    for ( String e : List.of( QuickSettings.SETTINGS, QuickSettings.GENERATED ) ) {
      assertEquals( new String( was.get( e ) ), new String( now.get( e ) ) );
    }
  }

  @Test
  void aLayoutAnswersInTheDocumentsIds() throws Exception {
    Session s = new Session( QuickAgain.make( spec( "charts" ) ), "charts" );
    s.quick( changed( "charts", DESC ) );
    MasterReport base = DocumentIO.parse( QuickBase.of( s.file, s.state ) );
    Map<Element, String> ids = new IdentityHashMap<>();
    QuickBase.apply( base, DocumentReader.read( base, Locale.US ), s.state, ids );
    Set<String> wanted = ids( s.state.at( "/document/report" ), new HashSet<>() );
    assertEquals( wanted, new HashSet<>( ids.values() ) );
  }
}
