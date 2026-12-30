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
import org.pentaho.reporting.engine.classic.core.CrosstabCellBody;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.Group;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.function.ItemSumFunction;
import org.pentaho.reporting.engine.classic.core.function.TotalGroupSumFunction;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.DriverConnectionProvider;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sql.SQLReportDataFactory;
import org.pentaho.studio.util.Json;

import javax.swing.table.DefaultTableModel;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RD-9.1 (CWBA-266): crosstabs are added to a band and changed by their definition; other sub-reports still can't be. */
class CrosstabTest {
  static final String CORE = DocumentSaveTest.CORE;
  static final String SUM = ItemSumFunction.class.getName();
  static byte[] made;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    PaletteInsertTest.boot();
    // made with Report Designer 5.2: a crosstab in the report footer
    made = Files.readAllBytes( new File( "src/test/resources/crosstabs/crosstab-sorting.prpt" ).toPath() );
  }

  @BeforeEach
  void author() {
    new ReportPreviewTest().author();
  }

  @AfterEach
  void reset() {
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
  }

  static MasterReport data() {
    Object[][] rows = { { "EU", "FR", 2024, "Q1", 1 }, { "EU", "FR", 2024, "Q2", 2 }, { "US", "NY", 2025, "Q1", 64 }, { "EU", "FR", 2025, "Q1", 4 },
      { "EU", "DE", 2024, "Q1", 8 }, { "EU", "DE", 2025, "Q1", 16 }, { "US", "NY", 2024, "Q2", 32 } };
    return report( new String[] { "AREA", "PLACE", "YEAR", "QTR", "V" }, rows );
  }

  static MasterReport report( String[] names, Object[][] rows ) {
    MasterReport r = new MasterReport();
    r.setDataFactory( new TableDataFactory( "q", new DefaultTableModel( rows, names ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return getValueAt( 0, c ).getClass();
      }
    } ) );
    return r;
  }

  static JsonNode json( String s ) {
    return Json.parse( s.replace( '\'', '"' ).replace( "SUM", SUM ) );
  }

  static ObjectNode band( ObjectNode doc, String type ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> type.equals( n.path( "type" ).asText() ) );
  }

  static ObjectNode add( ObjectNode band, String id, String definition ) {
    ArrayNode into = band.has( "subreports" ) ? (ArrayNode) band.get( "subreports" ) : band.putArray( "subreports" );
    ObjectNode n = into.addObject().put( "id", id ).put( "type", Crosstabs.TYPE ).put( "query", "q" );
    n.set( "crosstab", json( definition ) );
    return n;
  }

  static final String SIMPLE = "{'rows': [{'field': 'AREA'}], 'columns': [{'field': 'YEAR', 'kind': 'number'}], 'measures': [{'field': 'V', 'aggregation': 'SUM'}]}";
  static final String FULL = "{'rows': [{'field': 'AREA', 'title': 'Area', 'totals': true, 'totalsTitle': 'All areas'}, {'field': 'PLACE', 'totals': true, 'totalsTitle': 'Area total'}],"
    + " 'columns': [{'field': 'YEAR', 'totals': true, 'totalsTitle': 'All years', 'kind': 'number'}], 'others': [],"
    + " 'measures': [{'field': 'V', 'title': 'Value', 'aggregation': 'SUM', 'format': '#,##0'}]}";

  /** A report with one crosstab, saved. */
  static byte[] with( MasterReport report, String definition ) throws Exception {
    byte[] stored = DocumentWriter.write( report );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    add( band( doc, "report-header" ), "new:x", definition );
    byte[] saved = DocumentSave.save( stored, doc );
    assertNotNull( saved );
    return saved;
  }

  static ObjectNode crosstab( ObjectNode doc ) {
    return DocumentSaveTest.find( doc.get( "report" ), n -> Crosstabs.TYPE.equals( n.path( "type" ).asText() ) );
  }

  static byte[] edit( byte[] stored, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    edit.accept( crosstab( doc ) );
    return DocumentSave.save( stored, doc );
  }

  /** The table's rows, cells separated by |. */
  static List<String> rows( ObjectNode preview ) {
    List<String> out = new ArrayList<>();
    for ( String tr : preview.path( "html" ).asText().split( "(?i)<tr" ) ) {
      String t = tr.replaceAll( "(?s)^[^>]*>", "" ).replaceAll( "(?i)</td>", "|" ).replaceAll( "(?s)<[^>]+>", "" ).replaceAll( "&nbsp;|&#160;", " " ).replaceAll( "\\s+", " " )
        .replaceAll( " ?\\| ?", "|" ).trim();
      if ( t.matches( ".*[^| ].*" ) ) {
        out.add( t );
      }
    }
    return out;
  }

  static List<String> previewed( byte[] prpt ) throws Exception {
    return rows( ReportPreviewTest.render( prpt, null, 0 ) );
  }

  static String refused( byte[] stored, Consumer<ObjectNode> edit ) throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( stored );
    edit.accept( doc );
    return assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ) ).getMessage();
  }

  @Test
  void aNewCrosstabAddsUpItsDataWithATotalForEachLevel() throws Exception {
    byte[] saved = with( data(), FULL );
    List<String> rows = previewed( saved );
    assertEquals( List.of( "EU|DE|8|16|24|", "FR|3|4|7|", "Area total|11|20|31|", "US|NY|32|64|96|", "Area total|32|64|96|", "All areas|43|84|127|" ),
      rows.subList( rows.size() - 6, rows.size() ), String.join( "\n", rows ) );
    String head = String.join( "\n", rows.subList( 0, rows.size() - 6 ) );
    assertTrue( head.contains( "|2024|2025|All years|" ) || head.contains( "2024|2025|All years|" ), head );
    assertTrue( head.contains( "Area|PLACE|Value|Value|Value|" ), head );
  }

  /** Report Designer's "Sum" adds up like the running one. */
  @Test
  void everySumGivesTheSameTotals() throws Exception {
    assertEquals( previewed( with( data(), FULL ) ), previewed( with( data(), FULL.replace( "SUM", TotalGroupSumFunction.class.getName() ) ) ) );
  }

  @Test
  void theDefinitionReadsBackAsItWasGiven() throws Exception {
    byte[] saved = with( data(), FULL );
    ObjectNode x = crosstab( DocumentSaveTest.doc( saved ) );
    ObjectNode want = (ObjectNode) json( FULL );
    ( (ObjectNode) want.at( "/rows/1" ) ).put( "title", "PLACE" );
    ( (ObjectNode) want.at( "/columns/0" ) ).put( "title", "YEAR" ).remove( "kind" );
    assertEquals( sorted( want ), sorted( x.get( "crosstab" ) ) );
    assertEquals( "q", x.get( "query" ).asText() );
    assertNull( DocumentSave.save( saved, DocumentSaveTest.doc( saved ) ), "nothing to save" );
    assertFalse( x.has( "readOnly" ), "its definition is changed on the web" );
    x.get( "children" ).forEach( c -> assertEquals( !"crosstab".equals( c.get( "type" ).asText() ), c.has( "readOnly" ), "its headers and cells are styled; the bands it doesn't print aren't: " + c.get( "type" ) ) );
    assertFalse( x.get( "children" ).findParents( "crosstab" ).stream().anyMatch( n -> n.has( "readOnly" ) ) );
  }

  /** An object's fields in one order, for comparing. */
  static String sorted( JsonNode n ) {
    if ( n.isObject() ) {
      java.util.TreeMap<String, String> m = new java.util.TreeMap<>();
      n.fields().forEachRemaining( f -> m.put( f.getKey(), sorted( f.getValue() ) ) );
      return m.toString();
    }
    if ( n.isArray() ) {
      List<String> l = new ArrayList<>();
      n.forEach( v -> l.add( sorted( v ) ) );
      return l.toString();
    }
    return n.toString();
  }

  /** The acceptance: what the web makes from the same definition is what Report Designer made, but for what it improves. */
  @Test
  void matchesTheCrosstabReportDesignerMade() throws Exception {
    ObjectNode doc = DocumentSaveTest.doc( made );
    ObjectNode theirs = crosstab( doc );
    assertEquals( sorted( json( "{'rows': [{'field': 'year', 'title': 'year', 'totals': false, 'totalsTitle': 'Summary'}], 'columns': [{'field': 'month', 'title': 'month',"
      + " 'totals': false, 'totalsTitle': 'Summary'}], 'others': [], 'measures': [{'field': 'value', 'title': 'value', 'aggregation': '" + TotalGroupSumFunction.class.getName() + "', 'format': '0.00;-0.00'}]}" ) ),
      sorted( theirs.get( "crosstab" ) ) );
    assertNull( DocumentSave.save( made, DocumentSaveTest.doc( made ) ), "opened and saved without a change" );

    ObjectNode web = DocumentSaveTest.doc( made );
    ObjectNode n = add( band( web, "report-header" ), "new:x", theirs.get( "crosstab" ).toString() );
    n.put( "query", masterQuery( made ) );
    byte[] saved = DocumentSave.save( made, web );
    List<ObjectNode> both = ReadOnlyFallbackTest.ofType( DocumentSaveTest.doc( saved ).get( "report" ), Crosstabs.TYPE, new ArrayList<>() );
    assertEquals( 2, both.size() );
    Map<String, String> a = flat( both.get( 0 ), "", new LinkedHashMap<>() );
    Map<String, String> b = flat( both.get( 1 ), "", new LinkedHashMap<>() );
    List<String> differences = new ArrayList<>();
    java.util.Set<String> keys = new java.util.TreeSet<>( a.keySet() );
    keys.addAll( b.keySet() );
    keys.forEach( k -> {
      if ( !java.util.Objects.equals( a.get( k ), b.get( k ) ) ) {
        differences.add( k + ": web " + a.get( k ) + ", Report Designer " + b.get( k ) );
      }
    } );
    // its own place and zoom in Report Designer, its own copy of the data source; "Summary" isn't replaced by the field's name
    differences.removeIf( d -> d.matches( "/(dataSources|query|styles/(x|y)).*" ) || d.contains( "allow-metadata-attributes: web false" )
      || d.contains( "/core/source/$resource" ) || d.contains( "/report-designer/2.0/zoom" ) || d.contains( "visual-height" )
      || d.contains( "padding-left: web 4" ) || d.contains( "word-break" ) ); // numbers stay apart (CWBA-470)
    assertEquals( List.of(), differences );
  }

  static String masterQuery( byte[] prpt ) throws Exception {
    return ReportData.queryNames( DocumentIO.parse( prpt ) ).iterator().next();
  }

  static Map<String, String> flat( JsonNode n, String path, Map<String, String> out ) {
    if ( n.isContainerNode() && !n.isEmpty() ) {
      if ( n.isObject() ) {
        n.fields().forEachRemaining( f -> {
          if ( !"id".equals( f.getKey() ) ) {
            flat( f.getValue(), path + "/" + f.getKey(), out );
          }
        } );
      } else {
        for ( int i = 0; i < n.size(); i++ ) {
          flat( n.get( i ), path + "/" + i, out );
        }
      }
    } else if ( !n.isContainerNode() ) {
      out.put( path, n.asText() );
    }
    return out;
  }

  @Test
  void theOneFromReportDesignerIsEditedAndKeepsItsLook() throws Exception {
    // a colour on its value cell and on the year header
    MasterReport report = DocumentIO.parse( made );
    List<Element> fields = new ArrayList<>();
    PreviewRules.walk( report, e -> {
      if ( e.getAttribute( CORE, "field" ) != null && !( e instanceof Section ) ) {
        fields.add( e );
      }
    } );
    fields.forEach( e -> e.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.PAINT, java.awt.Color.RED ) );
    assertEquals( 3, fields.size() );
    byte[] red = DocumentWriter.write( report );
    byte[] saved = edit( red, x -> {
      ObjectNode d = (ObjectNode) x.get( "crosstab" );
      ( (ObjectNode) d.at( "/rows/0" ) ).put( "totals", true ).put( "totalsTitle", "All years" ).put( "title", "Year" );
      ( (ObjectNode) d.at( "/columns/0" ) ).put( "totals", true );
      ( (ObjectNode) d.at( "/measures/0" ) ).put( "format", "#,##0" );
    } );
    ObjectNode x = crosstab( DocumentSaveTest.doc( saved ) );
    assertEquals( "Year", x.at( "/crosstab/rows/0/title" ).asText() );
    assertTrue( x.at( "/crosstab/rows/0/totals" ).asBoolean() );
    assertEquals( "#,##0", x.at( "/crosstab/measures/0/format" ).asText() );
    List<ObjectNode> cells = ReadOnlyFallbackTest.ofType( x, "crosstab-cell", new ArrayList<>() );
    assertEquals( 4, cells.size(), "values, row totals, column totals and their corner" );
    for ( ObjectNode c : cells ) {
      assertEquals( 1, c.get( "children" ).size() );
      assertTrue( c.at( "/children/0/styles/paint" ).asText().toLowerCase( Locale.ROOT ).matches( "red|#ff0000" ), "a total looks like the cells it adds up: " + c );
      assertEquals( "#,##0", c.at( "/children/0/attributes" ).get( CORE ).path( "format-string" ).asText() );
    }
    List<String> rows = previewed( saved );
    assertTrue( rows.get( rows.size() - 1 ).startsWith( "All years|" ), String.join( "\n", rows ) );
  }

  @Test
  void fieldsMoveBetweenRowsAndColumnsWithTheirHeaders() throws Exception {
    byte[] saved = with( data(), FULL );
    byte[] swapped = edit( saved, x -> x.set( "crosstab", json( "{'rows': [{'field': 'YEAR', 'title': 'YEAR', 'totalsTitle': 'All years'}], 'columns': [{'field': 'AREA', 'title': 'Area', 'totals': true,"
      + " 'totalsTitle': 'All areas'}], 'measures': [{'field': 'V', 'title': 'Value', 'aggregation': 'SUM', 'format': '#,##0'}]}" ) ) );
    List<String> rows = previewed( swapped );
    assertEquals( List.of( "2024|11|32|43|", "2025|20|64|84|" ), rows.subList( rows.size() - 2, rows.size() ), String.join( "\n", rows ) );
    assertEquals( "0.###", format( swapped, "YEAR" ), "the year's header came with it" );
  }

  static String format( byte[] prpt, String field ) throws Exception {
    String[] out = new String[ 1 ];
    PreviewRules.walk( DocumentIO.parse( prpt ), e -> {
      if ( field.equals( e.getAttribute( CORE, "field" ) ) && !( e instanceof Section ) ) {
        out[ 0 ] = (String) e.getAttribute( CORE, "format-string" );
      }
    } );
    return out[ 0 ];
  }

  @Test
  void measuresAreAddedReorderedAndRemoved() throws Exception {
    byte[] one = with( data(), FULL );
    byte[] two = edit( one, x -> ( (ArrayNode) x.at( "/crosstab/measures" ) ).insertObject( 0 ).put( "field", "QTR" ).put( "title", "Entries" )
      .put( "aggregation", ItemCountFunction.class.getName() ).put( "kind", "text" ) );
    List<String> rows = previewed( two );
    assertEquals( "All areas|4|43|3|84|7|127|", rows.get( rows.size() - 1 ), String.join( "\n", rows ) );
    ObjectNode cell = ReadOnlyFallbackTest.ofType( crosstab( DocumentSaveTest.doc( two ) ), "crosstab-cell", new ArrayList<>() ).get( 0 );
    assertEquals( -100.0, cell.at( "/children/0/styles/min-width" ).asDouble() + cell.at( "/children/1/styles/min-width" ).asDouble(), 0.1, "two measures share the column" );
    byte[] back = edit( two, x -> ( (ArrayNode) x.at( "/crosstab/measures" ) ).remove( 0 ) );
    assertEquals( previewed( one ), previewed( back ) );
    assertEquals( crosstab( DocumentSaveTest.doc( one ) ).get( "crosstab" ), crosstab( DocumentSaveTest.doc( back ) ).get( "crosstab" ) );
  }

  @Test
  void otherFieldsMakeACrosstabEach() throws Exception {
    byte[] saved = with( data(), "{'rows': [{'field': 'PLACE'}], 'columns': [{'field': 'YEAR', 'kind': 'number'}], 'others': ['AREA'], 'measures': [{'field': 'V', 'aggregation': 'SUM', 'format': '0'}]}" );
    String all = String.join( "\n", previewed( saved ) );
    assertTrue( all.contains( "EU" ) && all.contains( "DE|8|16|" ) && all.contains( "US" ) && all.contains( "NY|32|64|" ), all );
    assertEquals( "AREA", crosstab( DocumentSaveTest.doc( saved ) ).at( "/crosstab/others/0" ).asText() );
  }

  /** The gate: nothing but a crosstab made from a definition comes in as a sub-report. */
  @Test
  void otherNewSubReportsAreStillRefused() throws Exception {
    byte[] stored = DocumentWriter.write( data() );
    Map<String, Consumer<ObjectNode>> bad = new LinkedHashMap<>();
    for ( String type : new String[] { "sub-report", "toc", "index", "master-report", "crosstab", "", "label" } ) {
      bad.put( "a new " + type, d -> add( band( d, "report-header" ), "new:x", SIMPLE ).put( "type", type ) );
      bad.put( "among the elements, a new " + type, d -> ( (ArrayNode) band( d, "report-header" ).withArray( "children" ) ).addObject().put( "id", "new:x" )
        .put( "type", "label".equals( type ) ? "sub-report" : type ) );
    }
    bad.put( "a crosstab among the elements", d -> {
      ObjectNode b = band( d, "report-header" );
      add( b, "new:x", SIMPLE );
      ( (ArrayNode) b.withArray( "children" ) ).add( b.withArray( "subreports" ).remove( 0 ) );
    } );
    bad.put( "with groups of its own", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putArray( "children" ).addObject().put( "id", "new:y" ).put( "type", "label" ) );
    bad.put( "with a sub-report", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putArray( "subreports" ).addObject().put( "id", "new:y" ).put( "type", "sub-report" ) );
    bad.put( "with a data source", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putArray( "dataSources" ).addObject().put( "id", "new:d" ) );
    bad.put( "with functions", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putArray( "expressions" ).addObject().put( "class", "x" ) );
    bad.put( "with attributes", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putObject( "attributes" ).putObject( CORE ).put( "x", "y" ) );
    bad.put( "with formulas", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putObject( "styleExpressions" ).putObject( "visible" ) );
    bad.put( "with mappings", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).putArray( "inputMappings" ).addObject().put( "name", "*" ) );
    bad.put( "with a query limit", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).put( "queryLimit", -1 ) );
    bad.put( "without a definition", d -> add( band( d, "report-header" ), "new:x", SIMPLE ).remove( "crosstab" ) );
    bad.put( "twice", d -> {
      add( band( d, "report-header" ), "new:x", SIMPLE );
      add( band( d, "report-footer" ), "new:x", SIMPLE );
    } );
    for ( String b : new String[] { "page-header", "page-footer", "watermark" } ) {
      bad.put( "in the " + b, d -> add( band( d, b ), "new:x", SIMPLE ) );
    }
    bad.put( "too many", d -> {
      for ( int i = 0; i <= DocumentApplier.MAX_NEW_CROSSTABS; i++ ) {
        add( band( d, "report-header" ), "new:x" + i, SIMPLE );
      }
    } );
    for ( Map.Entry<String, Consumer<ObjectNode>> b : bad.entrySet() ) {
      ObjectNode doc = DocumentSaveTest.doc( stored );
      b.getValue().accept( doc );
      assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ), b.getKey() );
    }
  }

  @Test
  void definitionsThatMakeNoSenseAreRefused() throws Exception {
    byte[] stored = DocumentWriter.write( data() );
    Map<String, String> bad = new LinkedHashMap<>();
    bad.put( SIMPLE.replace( "'rows': [{'field': 'AREA'}]", "'rows': []" ), "at least one row field" );
    bad.put( SIMPLE.replace( "'AREA'", "'YEAR'" ), "used twice" );
    bad.put( SIMPLE.replace( "'AREA'", "''" ), "field name" );
    bad.put( SIMPLE.replace( "'AREA'", "'A\\u0000'" ), "field name" );
    bad.put( SIMPLE.replace( "{'field': 'V', 'aggregation': 'SUM'}", "{'field': 'V'}, {'field': 'V'}" ), "measure twice" );
    bad.put( SIMPLE.replace( "'SUM'", "'java.lang.Runtime'" ), "no aggregation" );
    bad.put( SIMPLE.replace( "'SUM'", "'org.pentaho.reporting.engine.classic.core.function.FormulaExpression'" ), "no aggregation" );
    bad.put( SIMPLE.replace( "'kind': 'number'", "'kind': 'script'" ), "text, number or date" );
    bad.put( SIMPLE.replace( "'kind': 'number'", "'formula': '=1'" ), "has no formula" );
    bad.put( SIMPLE.replace( "{'rows'", "{'script': 'x', 'rows'" ), "has no script" );
    bad.put( SIMPLE.replace( "'rows': [", "'rows': [" + "{'field': 'a'},".repeat( Crosstabs.MAX_FIELDS ) ), "at most" );
    for ( Map.Entry<String, String> b : bad.entrySet() ) {
      String why = refused( stored, d -> add( band( d, "report-header" ), "new:x", b.getKey() ) );
      assertTrue( why.contains( b.getValue() ), b.getKey() + ": " + why );
    }
    assertTrue( refused( stored, d -> add( band( d, "report-header" ), "new:x", SIMPLE ).put( "query", "other" ) ).contains( "no query other" ) );
    assertTrue( refused( stored, d -> add( band( d, "report-header" ), "new:x", SIMPLE ).remove( "query" ) ).contains( "needs a query" ) );
  }

  @Test
  void onlyTheDefinitionOfAStoredCrosstabChanges() throws Exception {
    byte[] stored = with( data(), SIMPLE );
    String[] why = {
      refused( stored, d -> part( crosstab( d ), "page-header" ).put( "name", "x" ) ),
      refused( stored, d -> crosstab( d ).putArray( "dataSources" ).addObject().put( "id", "new:d" ) ),
      refused( stored, d -> crosstab( d ).withObject( "/attributes" ).putObject( "x" ).put( "y", "z" ) ),
    };
    for ( String w : why ) {
      assertTrue( w.contains( "Report Designer" ), w );
    }
    refused( stored, d -> crosstab( d ).put( "query", "other" ) );
    refused( stored, d -> ( (ObjectNode) crosstab( d ).at( "/crosstab/measures/0" ) ).put( "aggregation", "java.lang.Runtime" ) );
    // moved to another band
    refused( stored, d -> {
      ObjectNode b = band( d, "report-header" );
      JsonNode x = b.withArray( "subreports" ).remove( 0 );
      ObjectNode f = band( d, "report-footer" );
      ( f.has( "subreports" ) ? (ArrayNode) f.get( "subreports" ) : f.putArray( "subreports" ) ).add( x );
    } );
  }

  static ObjectNode part( ObjectNode crosstab, String type ) {
    return ReadOnlyFallbackTest.ofType( crosstab, type, new ArrayList<>() ).get( 0 );
  }

  /** The elements of a crosstab's headers and cells that show a field, or are the label made for it. */
  static List<ObjectNode> showing( ObjectNode crosstab, String key, String field ) {
    List<ObjectNode> out = new ArrayList<>();
    for ( String type : new String[] { "label", "number-field", "text-field" } ) {
      for ( ObjectNode n : ReadOnlyFallbackTest.ofType( crosstab, type, new ArrayList<>() ) ) {
        if ( n.path( "attributes" ).findValuesAsText( key ).contains( field ) ) {
          out.add( n );
        }
      }
    }
    return out;
  }

  @Test
  void headersAndCellsChangeHowTheyLook() throws Exception {
    for ( byte[] stored : new byte[][] { with( data(), FULL ), made } ) {
      String row = crosstab( DocumentSaveTest.doc( stored ) ).at( "/crosstab/rows/0/field" ).asText();
      String measure = crosstab( DocumentSaveTest.doc( stored ) ).at( "/crosstab/measures/0/field" ).asText();
      byte[] saved = edit( stored, x -> {
        showing( x, "label-for", row ).forEach( n -> n.withObject( "/styles" ).put( "paint", "#112233" ) );
        part( x, "crosstab-cell" ).withObject( "/styles" ).put( "background-color", "#ffeedd" );
        showing( x, "field", measure ).get( 0 ).put( "name", "amount" ).withObject( "/styles" ).put( "font-bold", "true" );
        // together with the definition: what was styled stays, with its new title
        ( (ObjectNode) x.at( "/crosstab/rows/0" ) ).put( "title", "Where" );
      } );
      ObjectNode x = crosstab( DocumentSaveTest.doc( saved ) );
      assertEquals( "Where", x.at( "/crosstab/rows/0/title" ).asText() );
      assertFalse( showing( x, "label-for", row ).isEmpty() );
      showing( x, "label-for", row ).forEach( n -> assertEquals( "#112233", n.at( "/styles/paint" ).asText() ) );
      assertEquals( "#ffeedd", part( x, "crosstab-cell" ).at( "/styles/background-color" ).asText() );
      assertEquals( "amount", showing( x, "field", measure ).get( 0 ).get( "name" ).asText() );
      assertEquals( "true", showing( x, "field", measure ).get( 0 ).at( "/styles/font-bold" ).asText() );
      String html = ReportPreviewTest.render( saved, null, 0 ).path( "html" ).asText();
      assertTrue( html.contains( "#112233" ) && html.contains( "#ffeedd" ), "the colours are printed" );
      assertTrue( html.contains( "Where" ) );
    }
  }

  /** Only how they look: everything else in them comes from the definition. */
  @Test
  void whatHeadersAndCellsShowIsntChangedInThem() throws Exception {
    byte[] stored = with( data(), FULL );
    String wizard = "http://reporting.pentaho.org/namespaces/engine/attributes/wizard";
    String xt = "http://reporting.pentaho.org/namespaces/engine/attributes/crosstab";
    List<Consumer<ObjectNode>> edits = List.of(
      x -> ( (ObjectNode) showing( x, "field", "V" ).get( 0 ).get( "attributes" ).get( CORE ) ).put( "field", "PLACE" ),
      x -> showing( x, "field", "V" ).get( 0 ).withObject( "/attributeExpressions" ).putObject( CORE ).putObject( "field" ).put( "formula", "=\"V\"" ),
      x -> ( (ObjectNode) showing( x, "field", "V" ).get( 0 ).get( "attributes" ).get( wizard ) ).put( "aggregation-type", "java.lang.Runtime" ),
      x -> ( (ObjectNode) showing( x, "label-for", "AREA" ).get( 0 ).get( "attributes" ).get( CORE ) ).put( "value", "x" ),
      x -> ( (ObjectNode) showing( x, "label-for", "AREA" ).get( 0 ).get( "attributes" ).get( wizard ) ).remove( "label-for" ),
      x -> showing( x, "field", "V" ).get( 0 ).put( "type", "label" ),
      x -> part( x, "crosstab-cell" ).withObject( "/attributes" ).putObject( xt ).put( "row-field", "AREA" ),
      x -> part( x, "crosstab-cell" ).withArray( "children" ).remove( 0 ),
      x -> part( x, "crosstab-cell" ).withArray( "children" ).addObject().put( "id", "new:1" ).put( "type", "label" ),
      x -> part( x, "crosstab-cell" ).putArray( "subreports" ).addObject().put( "id", "new:1" ).put( "type", Crosstabs.TYPE ),
      x -> {
        ArrayNode cells = (ArrayNode) part( x, "crosstab-cell-body" ).get( "children" );
        cells.add( cells.remove( 1 ) );
      } );
    for ( int i = 0; i < edits.size(); i++ ) {
      int n = i;
      ObjectNode doc = DocumentSaveTest.doc( stored );
      edits.get( i ).accept( crosstab( doc ) );
      assertTrue( assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( stored, doc ), "edit " + n ).getMessage().contains( "definition" ), "edit " + n );
    }
    // the rules for properties are those of every other element
    refused( stored, d -> showing( crosstab( d ), "field", "V" ).get( 0 ).withObject( "/attributeExpressions" ).putObject( CORE ).putObject( "value" ).put( "class", "java.lang.Runtime" ) );
  }

  @Test
  void crosstabsAreAddedBesideAndRemovedButOtherSubReportsStay() throws Exception {
    byte[] one = with( data(), SIMPLE );
    ObjectNode doc = DocumentSaveTest.doc( one );
    ArrayNode list = (ArrayNode) band( doc, "report-header" ).get( "subreports" );
    add( band( doc, "report-header" ), "new:b", SIMPLE.replace( "AREA", "PLACE" ) ).put( "name", "second" );
    add( band( doc, "report-header" ), "new:a", SIMPLE.replace( "AREA", "QTR" ) ).put( "name", "first" );
    list.insert( 0, list.remove( 2 ) );
    byte[] three = DocumentSave.save( one, doc );
    List<ObjectNode> all = ReadOnlyFallbackTest.ofType( DocumentSaveTest.doc( three ).get( "report" ), Crosstabs.TYPE, new ArrayList<>() );
    List<String> fields = new ArrayList<>();
    all.forEach( x -> fields.add( x.at( "/crosstab/rows/0/field" ).asText() ) );
    assertEquals( List.of( "QTR", "AREA", "PLACE" ), fields );
    ObjectNode less = DocumentSaveTest.doc( three );
    ( (ArrayNode) band( less, "report-header" ).get( "subreports" ) ).remove( 1 );
    assertEquals( 2, ReadOnlyFallbackTest.ofType( DocumentSaveTest.doc( DocumentSave.save( three, less ) ).get( "report" ), Crosstabs.TYPE, new ArrayList<>() ).size() );
    // RD-6.1: ordinary sub-reports next to it can be removed too; putting them in another order is still refused
    MasterReport r = data();
    r.getReportHeader().addSubReport( new SubReport() );
    r.getReportHeader().addSubReport( new SubReport() );
    byte[] sub = with( r, SIMPLE );
    ObjectNode without = DocumentSaveTest.doc( sub );
    ArrayNode s = (ArrayNode) band( without, "report-header" ).get( "subreports" );
    for ( int i = s.size() - 1; i >= 0; i-- ) {
      if ( "sub-report".equals( s.get( i ).get( "type" ).asText() ) ) {
        s.remove( i );
      }
    }
    ObjectNode saved = DocumentSaveTest.doc( DocumentSave.save( sub, without ) );
    assertEquals( 0, ReadOnlyFallbackTest.ofType( saved.get( "report" ), "sub-report", new ArrayList<>() ).size() );
    assertEquals( 1, ReadOnlyFallbackTest.ofType( saved.get( "report" ), Crosstabs.TYPE, new ArrayList<>() ).size() );
    refused( sub, d -> {
      ArrayNode t = (ArrayNode) band( d, "report-header" ).get( "subreports" );
      java.util.List<Integer> plain = new ArrayList<>();
      for ( int i = 0; i < t.size(); i++ ) {
        if ( "sub-report".equals( t.get( i ).get( "type" ).asText() ) ) {
          plain.add( i );
        }
      }
      JsonNode first = t.get( plain.get( 0 ) );
      t.set( plain.get( 0 ), t.get( plain.get( 1 ) ) );
      t.set( plain.get( 1 ), first );
    } );
  }

  /** It runs on the report's data sources, under their rules, with the parameters its query names. */
  @Test
  void itsQueryFollowsTheReportsRules() throws Exception {
    byte[] stored = with( data(), SIMPLE );
    DesignerFields.queryable = c -> false;
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> previewed( stored ) ).getMessage().contains( "data source" ) );
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;

    MasterReport sql = new MasterReport();
    DriverConnectionProvider c = new DriverConnectionProvider();
    c.setDriver( "org.hsqldb.jdbcDriver" );
    c.setUrl( "jdbc:hsqldb:file:/tmp/not-allowed" );
    SQLReportDataFactory f = new SQLReportDataFactory( c );
    f.setQuery( "q", "SELECT * FROM T WHERE A = ${AREA_P} AND B = ${OUTER}" );
    sql.setDataFactory( f );
    org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition p = new org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition();
    p.addParameterDefinition( new org.pentaho.reporting.engine.classic.core.parameters.PlainParameter( "AREA_P", String.class ) );
    p.addParameterDefinition( new org.pentaho.reporting.engine.classic.core.parameters.PlainParameter( "UNUSED", String.class ) );
    sql.setParameterDefinition( p );
    byte[] saved = with( sql, SIMPLE );
    ObjectNode x = crosstab( DocumentSaveTest.doc( saved ) );
    List<String> names = new ArrayList<>();
    x.get( "inputMappings" ).forEach( m -> names.add( m.get( "name" ).asText() + ">" + m.get( "alias" ).asText() ) );
    assertEquals( List.of( "AREA_P>AREA_P", "OUTER>OUTER" ), names );
    assertEquals( 0, x.get( "dataSources" ).size(), "no data source of its own" );
    ConnectionRules.admin = () -> false;
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> previewed( saved ) ).getMessage().contains( "connection" ), "a connection that isn't allowed isn't opened" );
  }

  static MasterReport wide( int columns ) {
    Object[][] rows = new Object[ columns ][];
    for ( int i = 0; i < columns; i++ ) {
      rows[ i ] = new Object[] { "A", columns - i, 1 }; // the highest first: the preview keeps the first in order
    }
    return report( new String[] { "AREA", "YEAR", "V" }, rows );
  }

  @Test
  void aPreviewLimitsHowWideACrosstabGets() throws Exception {
    String format = SIMPLE.replace( "'SUM'}", "'SUM', 'format': '0'}" );
    ObjectNode fits = ReportPreviewTest.render( with( wide( PreviewCrosstabs.MAX_COLUMNS ), format ), null, 0 );
    assertFalse( fits.get( "notes" ).toString().contains( "first" ), fits.get( "notes" ).toString() );
    MasterReport r = wide( 3000 );
    r.setQuery( "q" );
    r.getReportFooter().addElement( ReportPreviewTest.element( new org.pentaho.reporting.engine.classic.core.filter.types.NumberFieldType(), "field", "COUNT" ) );
    org.pentaho.reporting.engine.classic.core.function.ItemCountFunction count = new org.pentaho.reporting.engine.classic.core.function.ItemCountFunction();
    count.setName( "COUNT" );
    r.addExpression( count );
    byte[] saved = with( r, format );
    ObjectNode out = ReportPreviewTest.render( saved, null, 0 );
    String note = out.get( "notes" ).toString();
    assertTrue( note.contains( "3,000 columns" ) && note.contains( "first 100" ), note );
    List<String> rows = rows( out );
    String years = rows.stream().filter( x -> x.contains( "|2|3|" ) ).findFirst().orElse( "" );
    assertEquals( PreviewCrosstabs.MAX_COLUMNS, years.replaceAll( "[^|]", "" ).length() - ( years.startsWith( "|" ) ? 1 : 0 ), years );
    assertTrue( years.contains( "|100|" ) && !years.contains( "|101|" ), years );
    // the report around it uses the same query, with all its rows
    ObjectNode last = ReportPreviewTest.render( saved, null, 99 );
    assertTrue( ReportPreviewTest.text( last ).matches( ".*\\b3[,.]?000\\b.*" ), ReportPreviewTest.text( last ) );
    // an export has them all
    String csv = export( saved );
    assertTrue( csv.contains( "2999" ) && csv.contains( "3000" ), "every column" );
  }

  /** CWBA-473: a PDF isn't continued to the right of the page, so the preview says which columns it won't have. */
  @Test
  void aCrosstabWiderThanThePageSaysSo() throws Exception {
    String format = SIMPLE.replace( "'SUM'}", "'SUM', 'format': '0000000'}" );
    assertEquals( "[]", ReportPreviewTest.render( with( wide( 5 ), format ), null, 0 ).get( "notes" ).toString() );
    String notes = ReportPreviewTest.render( with( wide( 30 ), format ), null, 0 ).get( "notes" ).toString();
    java.util.regex.Matcher m = java.util.regex.Pattern.compile( "about (\\d+) of its 31 columns" ).matcher( notes );
    assertTrue( m.find(), notes );
    int fit = Integer.parseInt( m.group( 1 ) );
    assertTrue( fit > 5 && fit < 20, notes );
  }

  static String export( byte[] prpt ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "test", 0, ReportPreviewTest.PLENTY ) ) {
      return new String( ReportExport.export( prpt, null, ReportExport.Format.CSV, run ).bytes(), java.nio.charset.StandardCharsets.UTF_8 );
    }
  }

  @Test
  void severalMeasuresShareTheWidth() throws Exception {
    String two = SIMPLE.replace( "'measures': [", "'measures': [{'field': 'AREA2', 'kind': 'text'}, " );
    ObjectNode out = ReportPreviewTest.render( with( wide( 60 ), two ), null, 0 );
    assertTrue( out.get( "notes" ).toString().contains( "120 columns" ), out.get( "notes" ).toString() );
  }

  static MasterReport sales( int columns, double amount ) {
    Object[][] rows = new Object[ columns ][];
    for ( int i = 0; i < columns; i++ ) {
      rows[ i ] = new Object[] { "Cars", 2000 + i, amount, 174 };
    }
    return report( new String[] { "LINE", "YEAR", "SALES", "QTY" }, rows );
  }

  static final String SALES = "{'rows': [{'field': 'LINE'}], 'columns': [{'field': 'YEAR', 'kind': 'number'}],"
    + " 'measures': [{'field': 'SALES', 'aggregation': 'SUM', 'format': '0.00'}, {'field': 'QTY', 'aggregation': 'SUM', 'format': '0'}]}";

  /** CWBA-470: an amount of 25974.00 and a count of 174 beside it read as 25974.00174. */
  @Test
  void numbersBesideEachOtherStayApart() throws Exception {
    for ( String definition : List.of( SALES, SALES.replaceAll( ", \\{'field': 'QTY'[^}]*}", "" ) ) ) {
      byte[] saved = with( sales( 8, 25974 ), definition );
      for ( ObjectNode cell : ReadOnlyFallbackTest.ofType( crosstab( DocumentSaveTest.doc( saved ) ), "crosstab-cell", new ArrayList<>() ) ) {
        cell.get( "children" ).forEach( e -> assertEquals( Crosstabs.GAP, e.at( "/styles/padding-left" ).asDouble(), e.toString() ) );
      }
    }
  }

  /** On a page a number that doesn't fit ends with "..", it isn't broken into two; a file read as data has all of it. */
  @Test
  void aNumberThatDoesntFitIsRecognisable() throws Exception {
    for ( int columns : new int[] { 3, 8 } ) {
      String all = "Cars|" + "25974.00|174|".repeat( columns );
      assertTrue( previewed( with( sales( columns, 25974 ), SALES ) ).contains( all ), "ordinary amounts fit in " + columns + " columns" );
    }
    assertTrue( pdf( with( sales( 8, 1234567 ), SALES ) ).contains( "1234567.00" ), "and so do millions" );
    byte[] narrow = with( sales( 8, 12345678901d ), SALES );
    String row = previewed( narrow ).stream().filter( x -> x.startsWith( "Cars|" ) ).findFirst().orElse( "" );
    assertTrue( row.matches( "Cars\\|(12345\\d*\\.\\.\\|174\\|){8}" ), previewed( narrow ).toString() );
    String csv = export( narrow );
    assertTrue( csv.contains( "Cars" + ",12345678901.00,174".repeat( 8 ) ), csv );
    String page = pdf( narrow );
    assertTrue( page.replaceAll( "\\s+", "" ).matches( "(?s).*12345\\d*\\.\\.174.*" ) && !page.contains( ".00" ), page );
  }

  /**
   * As the server is set up (classic-engine.properties): an export spreads the columns evenly over the page. A cell wider
   * than its column would reach into the next one, whose first value the export then leaves out.
   */
  @Test
  void aServersExcelAndCsvHaveAllMeasures() throws Exception {
    for ( int columns : new int[] { 3, 4, 8 } ) {
      MasterReport r = DocumentIO.parse( with( sales( columns, 25974 ), SALES ) );
      for ( String type : List.of( "csv", "xls" ) ) {
        r.getReportConfiguration().setConfigProperty( "org.pentaho.reporting.engine.classic.core.modules.output.table." + type + ".AssumeOverflowX", "true" );
      }
      byte[] saved = DocumentWriter.write( r );
      assertTrue( export( saved ).contains( "Cars" + ",25974.00,174".repeat( columns ) ), columns + " columns: " + export( saved ) );
      File file = File.createTempFile( "crosstab", ".xlsx" );
      try ( PreviewRun run = PreviewRun.start( "suzy", "test", 0 ) ) {
        Files.write( file.toPath(), ReportExport.export( saved, null, ReportExport.Format.XLSX, run ).bytes() );
      }
      try ( java.util.zip.ZipFile z = new java.util.zip.ZipFile( file ) ) {
        String sheet = new String( z.getInputStream( z.getEntry( "xl/worksheets/sheet1.xml" ) ).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8 );
        assertEquals( columns + 1, sheet.split( "<v>25974(\\.0)?</v>", -1 ).length, columns + " columns: " + sheet );
        assertEquals( columns + 1, sheet.split( "<v>174(\\.0)?</v>", -1 ).length, columns + " columns: " + sheet );
      } finally {
        file.delete();
      }
    }
  }

  private static String pdf( byte[] prpt ) throws Exception {
    try ( PreviewRun run = PreviewRun.start( "suzy", "test", 0 ) ) {
      byte[] pdf = ReportExport.export( prpt, null, ReportExport.Format.PDF, run ).bytes();
      return new com.lowagie.text.pdf.parser.PdfTextExtractor( new com.lowagie.text.pdf.PdfReader( pdf ) ).getTextFromPage( 1 );
    }
  }

  static List<Double> widths( byte[] prpt ) throws Exception {
    List<Double> out = new ArrayList<>();
    crosstabWidths( crosstab( DocumentSaveTest.doc( prpt ) ), out );
    return out;
  }

  /** The least width of the labels' cell and the values' cells. */
  static List<Double> cells( byte[] prpt ) throws Exception {
    List<Double> out = new ArrayList<>();
    for ( String type : List.of( "details-header", "crosstab-cell" ) ) {
      ReadOnlyFallbackTest.ofType( crosstab( DocumentSaveTest.doc( prpt ) ), type, new ArrayList<>() ).forEach( b -> out.add( b.at( "/styles/min-width" ).asDouble() ) );
    }
    return out;
  }

  private static void crosstabWidths( ObjectNode x, List<Double> out ) {
    for ( String type : List.of( "details-header", "crosstab-cell" ) ) {
      ReadOnlyFallbackTest.ofType( x, type, new ArrayList<>() ).forEach( b -> b.get( "children" ).forEach( e -> out.add( e.at( "/styles/min-width" ).asDouble() ) ) );
    }
  }

  /** A long number format gets more of the column than a short one; a width the author chose stays. */
  @Test
  void aMeasuresShareFollowsItsFormat() throws Exception {
    byte[] saved = with( sales( 3, 25974 ), SALES );
    List<Double> w = widths( saved );
    assertEquals( 4, w.size(), "labels and values: " + w );
    assertEquals( w.subList( 0, 2 ), w.subList( 2, 4 ), "a label is above its value" );
    assertEquals( -58.1, w.get( 0 ), 0.1 );
    assertEquals( -41.9, w.get( 1 ), 0.1 );
    assertEquals( List.of( 93.0, 93.0 ), cells( saved ), "the column has room for millions and a count" );
    Consumer<ObjectNode> shorter = x -> ( (ObjectNode) x.at( "/crosstab/measures/0" ) ).put( "format", "0" );
    for ( double d : widths( edit( saved, shorter ) ) ) {
      assertEquals( -50, d, 0.1 );
    }
    assertEquals( List.of( 78.0, 78.0 ), cells( edit( saved, shorter ) ) );
    byte[] one = edit( saved, x -> ( (ArrayNode) x.at( "/crosstab/measures" ) ).remove( 1 ) );
    assertEquals( List.of( 0.0, 0.0 ), cells( one ), "one measure needs no minimum" );
    MasterReport r = DocumentIO.parse( saved );
    PreviewRules.walk( r, e -> {
      if ( "SALES".equals( e.getAttribute( CORE, "field" ) ) ) {
        e.getStyle().setStyleProperty( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.MIN_WIDTH, -70f );
      }
    } );
    assertTrue( widths( edit( DocumentWriter.write( r ), shorter ) ).contains( -70.0 ) );
  }

  @Test
  void changingTheMeasuresKeepsThemApartToo() throws Exception {
    byte[] one = with( sales( 8, 25974 ), SALES.replaceAll( ", \\{'field': 'QTY'[^}]*}", "" ) );
    byte[] two = edit( one, x -> x.set( "crosstab", json( SALES ) ) );
    assertEquals( sorted( crosstab( DocumentSaveTest.doc( with( sales( 8, 25974 ), SALES ) ) ).at( "/crosstab" ) ), sorted( crosstab( DocumentSaveTest.doc( two ) ).at( "/crosstab" ) ) );
    for ( ObjectNode cell : ReadOnlyFallbackTest.ofType( crosstab( DocumentSaveTest.doc( two ) ), "crosstab-cell", new ArrayList<>() ) ) {
      assertEquals( 2, cell.get( "children" ).size() );
      cell.get( "children" ).forEach( e -> assertEquals( Crosstabs.GAP, e.at( "/styles/padding-left" ).asDouble(), e.toString() ) );
    }
    assertEquals( List.of( 93.0, 93.0 ), cells( two ) );
    // one made in Report Designer keeps its look while its measures stay the same
    byte[] theirs = edit( made, x -> ( (ObjectNode) x.at( "/crosstab/rows/0" ) ).put( "title", "Year" ) );
    assertFalse( crosstab( DocumentSaveTest.doc( theirs ) ).toString().contains( "padding-left" ) );
    assertEquals( cells( made ), cells( theirs ) );
  }

  @Test
  void aShapeTheWebCantChangeIsReadOnlyWithTheReason() throws Exception {
    MasterReport r = DocumentIO.parse( with( data(), SIMPLE ) );
    SubReport x = r.getReportHeader().getSubReport( 0 );
    Group g = x.getRootGroup();
    while ( !( g.getBody() instanceof CrosstabCellBody ) ) {
      g = g.getBody().getGroup();
    }
    org.pentaho.reporting.engine.classic.core.CrosstabCell cell = ( (CrosstabCellBody) g.getBody() ).findElement( null, null );
    org.pentaho.reporting.engine.classic.core.Band inner = new org.pentaho.reporting.engine.classic.core.Band();
    Element value = cell.getElement( 0 );
    cell.addElement( inner );
    inner.addElement( value );
    byte[] stored = DocumentWriter.write( r );
    assertTrue( crosstab( DocumentSaveTest.doc( stored ) ).at( "/crosstab/readOnly" ).asText().contains( "Report Designer" ) );
    assertNull( DocumentSave.save( stored, DocumentSaveTest.doc( stored ) ) );
    refused( stored, d -> crosstab( d ).set( "crosstab", json( SIMPLE ) ) );
  }

  /** The canvas lays the edited document out before it is saved. */
  @Test
  void anUnsavedCrosstabIsLaidOut() throws Exception {
    byte[] stored = DocumentWriter.write( data() );
    ObjectNode doc = DocumentSaveTest.doc( stored );
    add( band( doc, "report-header" ), "new:x", FULL );
    MasterReport r = DocumentIO.parse( stored );
    Map<Element, String> ids = new java.util.IdentityHashMap<>();
    DocumentApplier.apply( r, DocumentSaveTest.doc( stored ), doc, ids );
    assertTrue( ids.containsValue( "new:x" ) );
    assertNotNull( com.crosswalkdata.studio.reporting.designer.layout.DesignLayout.layout( r, ids ).get( "bands" ) );
    assertNotNull( SubReports.find( r, "new:x", ids ) );
  }

  @Test
  void theDesignerIsToldTheAggregations() throws Exception {
    List<String> classes = new ArrayList<>();
    DesignerMetadata.get( Locale.US ).get( "aggregations" ).forEach( a -> {
      classes.add( a.get( "class" ).asText() );
      assertFalse( a.get( "label" ).asText().isBlank() );
    } );
    assertTrue( classes.contains( SUM ) && classes.contains( ItemCountFunction.class.getName() ) && classes.size() >= 5, classes.toString() );
  }
}
