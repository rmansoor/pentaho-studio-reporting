/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.DataType;
import org.pentaho.metadata.query.model.Parameter;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.studio.util.Json;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-426: a designer's filter reads its report parameter, or is refused; it never quietly uses the saved value. */
class DesignerParameterTest {
  private final Query q = new Query( new Domain(), new LogicalModel() );

  private static MetadataResource.ColumnRef col( DataType t ) {
    Category cat = new Category();
    cat.setId( "CAT" );
    LogicalColumn c = new LogicalColumn();
    c.setId( "COL" );
    c.setDataType( t );
    return new MetadataResource.ColumnRef( cat, c );
  }

  /** A filter in a query of its own. */
  private String filter( DataType t, String op, String... values ) {
    q.getParameters().clear();
    return another( t, op, values );
  }

  /** One more filter in the same query, with the same parameter. */
  private String another( DataType t, String op, String... values ) {
    MetadataResource.ColumnRef ref = col( t );
    return MetadataResource.designerParameter( q, ref, ref.formulaRef(), MetadataResource.kind( ref.column ), op, "From", List.of( values ) );
  }

  private Parameter last() {
    return q.getParameters().get( q.getParameters().size() - 1 );
  }

  @Test
  void dateFiltersReadTheParameter() {
    assertEquals( "[CAT.COL] >= [param:From]", filter( DataType.DATE, "GTE", "2026-10-01" ) );
    assertEquals( "From", last().getName() );
    assertEquals( DataType.DATE, last().getType() );
    assertEquals( "\"2026-10-01\"", last().getDefaultValue() );
    assertEquals( "[CAT.COL] < [param:From]", filter( DataType.DATE, "LT", "2026-10-01T00:00:00.000" ) );
    assertEquals( "\"2026-10-01\"", last().getDefaultValue() );
    assertEquals( "[CAT.COL] = [param:From]", filter( DataType.DATE, "EQUAL", "2026-10-01" ) );
    assertEquals( "[CAT.COL] <> [param:From]", filter( DataType.DATE, "NOT_EQUAL", "2026-10-01" ) );
    assertEquals( "IN([CAT.COL];[param:From])", filter( DataType.DATE, "IN", "2026-10-01", "2026-10-02" ) );
    assertThrows( Json.BadRequest.class, () -> filter( DataType.DATE, "GTE", "2026-02-30" ) );
  }

  @Test
  void textAndNumberFiltersStayAsTheyWere() {
    assertEquals( "IN([CAT.COL];[param:From])", filter( DataType.STRING, "EQUAL", "EMEA" ) );
    assertEquals( DataType.STRING, last().getType() );
    assertEquals( "[CAT.COL] <= [param:From]", filter( DataType.NUMERIC, "LTE", "5" ) );
    assertEquals( DataType.NUMERIC, last().getType() );
    assertThrows( Json.BadRequest.class, () -> filter( DataType.NUMERIC, "LTE", "five" ) );
  }

  /** Without a default the filter used to be left out, so the report returned every row. */
  @Test
  void aFilterWithoutADefaultIsKept() {
    assertEquals( "[CAT.COL] >= [param:From]", filter( DataType.DATE, "GTE" ) );
    assertEquals( "", last().getDefaultValue() );
  }

  @Test
  void filtersThatCantReadAParameterSayWhy() {
    assertTrue( assertThrows( Json.BadRequest.class, () -> filter( DataType.DATE, "BETWEEN", "2026-10-01", "2026-10-31" ) ).getMessage().contains( "Add two filters" ) );
    assertTrue( assertThrows( Json.BadRequest.class, () -> filter( DataType.BOOLEAN, "EQUAL", "true" ) ).getMessage().contains( "true/false" ) );
    for ( String op : new String[] { "CONTAINS", "BEGINS_WITH", "IS_NULL" } ) {
      assertTrue( assertThrows( Json.BadRequest.class, () -> filter( DataType.STRING, op, "x" ) ).getMessage().contains( "COL can't read the parameter From" ), op );
    }
    assertTrue( q.getParameters().isEmpty() );
  }

  /** The parameter is in the query once, so it has one type and one default. */
  @Test
  void severalFiltersReadOneParameter() {
    // one day for 'at least' and 'at most'
    assertEquals( "[CAT.COL] >= [param:From]", another( DataType.DATE, "GTE", "2026-10-01" ) );
    assertEquals( "[CAT.COL] <= [param:From]", another( DataType.DATE, "LTE", "2026-10-01" ) );
    assertEquals( 1, q.getParameters().size() );
    // the same region in two conditions; whichever filter has the default gives it
    q.getParameters().clear();
    another( DataType.STRING, "EQUAL" );
    another( DataType.STRING, "EQUAL", "EMEA" );
    another( DataType.STRING, "NOT_EQUAL" );
    assertEquals( 1, q.getParameters().size() );
    assertEquals( "\"EMEA\"", last().getDefaultValue() );
    assertTrue( assertThrows( Json.BadRequest.class, () -> another( DataType.STRING, "EQUAL", "APAC" ) ).getMessage().contains( "another default value" ) );
    String why = assertThrows( Json.BadRequest.class, () -> another( DataType.DATE, "GTE", "2026-10-01" ) ).getMessage();
    assertTrue( why.contains( "reads it as text, and this column is a date" ), why );
    assertEquals( 1, q.getParameters().size() );
  }
}
