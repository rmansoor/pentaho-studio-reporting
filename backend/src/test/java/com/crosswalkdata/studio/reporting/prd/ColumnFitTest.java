/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** CWBA-1273: columns wide enough for their formatted values, or a smaller font, or a too-wide mark. */
class ColumnFitTest {
  static final ObjectMapper M = new ObjectMapper();
  static final String CURRENCY = "'$'#,##0.00";
  static final float LETTER_PORTRAIT = 540; // 8.5 in less two 0.75 in margins

  static JsonNode col( String caption, String type ) throws Exception {
    return M.readTree( "{\"column\":\"C\",\"caption\":\"" + caption + "\",\"dataType\":\"" + type + "\"}" );
  }

  static List<JsonNode> currencyColumns( int n ) throws Exception {
    List<JsonNode> out = new ArrayList<>();
    for ( int i = 0; i < n; i++ ) {
      out.add( col( "MRR " + i, "NUMERIC" ) );
    }
    return out;
  }

  static float[] even( int n ) {
    float[] w = new float[ n ];
    java.util.Arrays.fill( w, 120 );
    return w;
  }

  static float points( float percent, float page ) {
    return -percent / 100 * page;
  }

  @Test
  void aCurrencyTotalFitsItsCellOnAPortraitPage() throws Exception {
    List<JsonNode> cols = currencyColumns( 7 );
    ColumnFit.Result r = ColumnFit.fit( cols, even( 7 ), false, LETTER_PORTRAIT, 9, 9, 6, c -> CURRENCY );
    assertFalse( r.tooWide() );
    float need = ColumnFit.textWidth( "-$1,610,145.20", r.fontSize(), true ) + 2 * 6;
    for ( float w : r.widths() ) {
      assertTrue( points( w, LETTER_PORTRAIT ) >= need, "a column of " + points( w, LETTER_PORTRAIT ) + " pt" );
    }
  }

  @Test
  void enoughRoomKeepsTheEditorsProportionsAndFont() throws Exception {
    List<JsonNode> cols = List.of( col( "Name", "STRING" ), col( "City", "STRING" ) );
    ColumnFit.Result r = ColumnFit.fit( cols, new float[] { 300, 100 }, false, LETTER_PORTRAIT, 9, 9, 6, c -> null );
    assertArrayEquals( new float[] { -75f, -25f }, r.widths() );
    assertEquals( 9, r.fontSize() );
  }

  @Test
  void aNarrowNumberColumnGrowsAndTheOthersShareTheRest() throws Exception {
    List<JsonNode> cols = List.of( col( "Customer", "STRING" ), col( "Revenue", "NUMERIC" ) );
    ColumnFit.Result r = ColumnFit.fit( cols, new float[] { 1000, 10 }, false, LETTER_PORTRAIT, 9, 9, 6, c -> CURRENCY );
    float revenue = points( r.widths()[ 1 ], LETTER_PORTRAIT );
    assertTrue( revenue >= ColumnFit.textWidth( "-$99,999,999.99", 9, true ) + 12, revenue + " pt" );
    assertEquals( 100f, -r.widths()[ 0 ] - r.widths()[ 1 ], 0.01f );
  }

  @Test
  void manyColumnsGetASmallerFont() throws Exception {
    ColumnFit.Result r = ColumnFit.fit( currencyColumns( 7 ), even( 7 ), false, 480, 9, 9, 6, c -> CURRENCY );
    assertFalse( r.tooWide() );
    assertTrue( r.fontSize() < 9 && r.fontSize() >= ColumnFit.MIN_FONT, "font " + r.fontSize() );
  }

  @Test
  void tooManyColumnsAreMarkedAtTheSmallestFont() throws Exception {
    ColumnFit.Result r = ColumnFit.fit( currencyColumns( 14 ), even( 14 ), false, LETTER_PORTRAIT, 9, 9, 6, c -> CURRENCY );
    assertTrue( r.tooWide() );
    assertEquals( ColumnFit.MIN_FONT, r.fontSize() );
    assertTrue( r.pagesAcross() >= 2, r.pagesAcross() + " pages across" );
    float width = LETTER_PORTRAIT * r.pagesAcross();
    float need = ColumnFit.textWidth( "-$99,999,999.99", ColumnFit.MIN_FONT, true ) + 2 * 6;
    float total = 0;
    float edge = 0;
    for ( float w : r.widths() ) {
      float pt = points( w, width );
      assertTrue( pt >= need - 0.1f, "a column of " + pt + " pt" );
      // no column straddles a page edge
      int page = (int) Math.floor( ( edge + 0.5f ) / LETTER_PORTRAIT );
      assertTrue( edge + pt <= ( page + 1 ) * LETTER_PORTRAIT + 0.5f, "column at " + edge + " pt crosses a page edge" );
      edge += pt;
      total -= w;
    }
    assertEquals( 100f, total, 0.05f );
  }

  @Test
  void headingsWrapBetweenWordsNotInside() throws Exception {
    assertEquals( "Recurring", ColumnFit.longestWord( "Monthly Recurring Revenue" ) );
  }

  @Test
  void samplesFollowTheColumnsFormat() throws Exception {
    assertEquals( "-$99,999,999.99", ColumnFit.sample( col( "x", "NUMERIC" ), CURRENCY ) );
    assertEquals( "-999.99%", ColumnFit.sample( col( "x", "NUMERIC" ), "0.00%" ) );
    assertEquals( "September 30, 2026", ColumnFit.sample( col( "x", "DATE" ), "MMMM d, yyyy" ) );
    assertEquals( null, ColumnFit.sample( col( "x", "STRING" ), null ) );
  }
}
