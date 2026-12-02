package org.pentaho.studio.reporting.meta;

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
}
