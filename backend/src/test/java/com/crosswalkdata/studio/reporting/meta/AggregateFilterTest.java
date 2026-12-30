/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.model.concept.types.DataType;
import org.pentaho.studio.util.Json;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-175: filters on aggregated values (SQL HAVING). */
class AggregateFilterTest {
  private static MetadataResource.ColumnRef col( String id, DataType t ) {
    Category cat = new Category();
    cat.setId( "CAT_ORDERS" );
    LogicalColumn c = new LogicalColumn();
    c.setId( id );
    c.setDataType( t );
    return new MetadataResource.ColumnRef( cat, c );
  }

  @Test
  void referencesTheAggregatedValue() {
    assertEquals( "[CAT_ORDERS.TOTAL.SUM]", MqlFormula.ref( "CAT_ORDERS", "TOTAL", "SUM" ) );
    assertEquals( "[CAT_ORDERS.TOTAL]", MqlFormula.ref( "CAT_ORDERS", "TOTAL", "NONE" ) );
    assertEquals( "[CAT_ORDERS.TOTAL]", MqlFormula.ref( "CAT_ORDERS", "TOTAL", null ) );
    assertEquals( "[CAT_ORDERS.TOTAL.AVERAGE] >= 250",
      MqlFormula.build( col( "TOTAL", DataType.NUMERIC ).formulaRef( AggregationType.AVERAGE ), "GTE", List.of( "250" ), MqlFormula.Kind.NUMERIC ) );
    assertEquals( "[CAT_ORDERS.TOTAL.SUM] > [param:f1]",
      MqlFormula.buildParam( col( "TOTAL", DataType.NUMERIC ).formulaRef( AggregationType.SUM ), "GT", "f1" ) );
  }

  @Test
  void countsAreNumbersMinMaxKeepTheColumnType() {
    LogicalColumn name = col( "NAME", DataType.STRING ).column;
    LogicalColumn date = col( "SHIPPED", DataType.DATE ).column;
    assertEquals( MqlFormula.Kind.NUMERIC, MetadataResource.filterKind( name, AggregationType.COUNT_DISTINCT ) );
    assertEquals( MqlFormula.Kind.NUMERIC, MetadataResource.filterKind( name, AggregationType.COUNT ) );
    assertEquals( MqlFormula.Kind.DATE, MetadataResource.filterKind( date, AggregationType.MAXIMUM ) );
    assertEquals( MqlFormula.Kind.STRING, MetadataResource.filterKind( name, AggregationType.NONE ) );
    // a count compared with text is rejected like any numeric filter
    assertThrows( Json.BadRequest.class, () -> MqlFormula.build( "[C.NAME.COUNT]", "GT", List.of( "x" ), MqlFormula.Kind.NUMERIC ) );
  }

  @Test
  void rejectsOrSumOfTextAndListOperators() {
    MetadataResource.ColumnRef total = col( "TOTAL", DataType.NUMERIC );
    MetadataResource.checkAggregateFilter( total, AggregationType.SUM, "BETWEEN", "AND" );
    Json.BadRequest or = assertThrows( Json.BadRequest.class,
      () -> MetadataResource.checkAggregateFilter( total, AggregationType.SUM, "GT", "OR" ) );
    assertTrue( or.getMessage().contains( "OR" ) );
    assertThrows( Json.BadRequest.class,
      () -> MetadataResource.checkAggregateFilter( col( "NAME", DataType.STRING ), AggregationType.AVERAGE, "GT", "AND" ) );
    MetadataResource.checkAggregateFilter( col( "NAME", DataType.STRING ), AggregationType.COUNT_DISTINCT, "GTE", "AND" );
    assertThrows( Json.BadRequest.class,
      () -> MetadataResource.checkAggregateFilter( total, AggregationType.SUM, "IN", "AND" ) );
  }

  // ---------------------------------------------------------------- CWBA-529

  private static MetadataResource.ColumnRef adding( String id, AggregationType own ) {
    MetadataResource.ColumnRef r = col( id, DataType.NUMERIC );
    r.column.setAggregationType( own );
    return r;
  }

  @Test
  void eachRowsValueOfAColumnThatAddsUpNamesNone() {
    // unnamed, the metadata layer would use the column's own SUM and filter the totals
    assertEquals( "[CAT_ORDERS.TOTAL.NONE] > 5000", MqlFormula.build(
      adding( "TOTAL", AggregationType.SUM ).formulaRef( AggregationType.NONE ), "GT", List.of( "5000" ), MqlFormula.Kind.NUMERIC ) );
    assertEquals( "[CAT_ORDERS.STAY.NONE]", adding( "STAY", AggregationType.AVERAGE ).formulaRef( null ) );
    // a column that doesn't add up keeps the plain reference, as before
    assertEquals( "[CAT_ORDERS.NAME]", adding( "NAME", AggregationType.NONE ).formulaRef( AggregationType.NONE ) );
    assertEquals( "[CAT_ORDERS.NAME]", adding( "NAME", null ).formulaRef( AggregationType.NONE ) );
    // a named total is unchanged
    assertEquals( "[CAT_ORDERS.TOTAL.AVERAGE]", adding( "TOTAL", AggregationType.SUM ).formulaRef( AggregationType.AVERAGE ) );
    assertEquals( "[CAT_ORDERS.TOTAL.NONE]", MqlFormula.ref( "CAT_ORDERS", "TOTAL", "NONE", true ) );
  }

  @Test
  void aRowFilterAndATotalFilterCantBeJoinedWithOr() {
    MetadataResource.ColumnRef total = col( "TOTAL", DataType.NUMERIC );
    // a row filter OR-ed to the filter on totals before it (the filter on totals itself is checked by checkAggregateFilter)
    Json.BadRequest e = assertThrows( Json.BadRequest.class, () -> MetadataResource.checkCombination( true, false, "OR", total ) );
    assertTrue( e.getMessage().contains( "AND" ), e.getMessage() );
    assertThrows( Json.BadRequest.class, () -> MetadataResource.checkCombination( false, true, "or", total ) );
    MetadataResource.checkCombination( true, false, "AND", total );
    MetadataResource.checkCombination( false, false, "OR", total );
    MetadataResource.checkCombination( true, true, "OR", total );
    MetadataResource.checkCombination( null, true, "OR", total );
  }

  @Test
  void aRefusedConditionIsExplainedWithoutTheQuery() {
    String[] codes = { "SqlGenerator.ERROR_0018_ROWS_OR_AGGREGATE", "SqlGenerator.ERROR_0019_ROWS_AND_AGGREGATE_IN_ONE",
      "SqlGenerator.ERROR_0020_COLUMN_AGGREGATES_ITSELF" };
    for ( String code : codes ) {
      // as it reaches Studio: the metadata layer's message, wrapped
      RuntimeException wrapped = new RuntimeException( "query failed",
        new Exception( code + " - The condition [BC_SECRET.LC_SALARY.AVERAGE] > 90000 OR [BC_SECRET.LC_NAME] = \"x\"" ) );
      String why = MetadataResource.refusal( wrapped );
      assertTrue( why != null && !why.isBlank(), code );
      assertTrue( !why.contains( "[" ) && !why.contains( "SqlGenerator" ) && !why.contains( "SALARY" ) && !why.contains( "90000" ), why );
    }
    assertEquals( null, MetadataResource.refusal( new RuntimeException( "Connection refused" ) ) );
    assertEquals( null, MetadataResource.refusal( null ) );
  }
}
