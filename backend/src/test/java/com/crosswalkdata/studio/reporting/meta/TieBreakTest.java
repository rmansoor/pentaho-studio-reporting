/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.junit.jupiter.api.Test;
import org.pentaho.metadata.model.Category;
import org.pentaho.metadata.model.Domain;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.AggregationType;
import org.pentaho.metadata.query.model.Order;
import org.pentaho.metadata.query.model.Query;
import org.pentaho.metadata.query.model.Selection;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** CWBA-92: queries get a deterministic row order. */
class TieBreakTest {
  private static LogicalColumn col( String id ) {
    LogicalColumn c = new LogicalColumn();
    c.setId( id );
    return c;
  }

  @Test
  void sortsEveryOtherSelectionAfterTheRequestedSorts() {
    Category cat = new Category();
    LogicalColumn territory = col( "TERRITORY" ), product = col( "PRODUCT" ), qty = col( "QTY" );
    Query q = new Query( new Domain(), new LogicalModel() );
    Selection t = new Selection( cat, territory, AggregationType.NONE );
    Selection p = new Selection( cat, product, AggregationType.NONE );
    Selection s = new Selection( cat, qty, AggregationType.SUM );
    q.getSelections().add( t );
    q.getSelections().add( p );
    q.getSelections().add( s );
    // requested: territory DESC (as a separate Selection object, the way buildQuery may create it)
    q.getOrders().add( new Order( new Selection( cat, territory, AggregationType.NONE ), Order.Type.DESC ) );

    MetadataResource.tieBreak( q );

    assertEquals( 3, q.getOrders().size() );
    assertEquals( Order.Type.DESC, q.getOrders().get( 0 ).getType() );
    assertEquals( "PRODUCT", q.getOrders().get( 1 ).getSelection().getLogicalColumn().getId() );
    assertEquals( "QTY", q.getOrders().get( 2 ).getSelection().getLogicalColumn().getId() );
    assertEquals( Order.Type.ASC, q.getOrders().get( 2 ).getType() );
    // idempotent
    MetadataResource.tieBreak( q );
    assertEquals( 3, q.getOrders().size() );
  }
}
