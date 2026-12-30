/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.ArraySequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.BooleanSequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.NumberSequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.Sequence;
import org.pentaho.reporting.engine.classic.core.modules.misc.datafactory.sequence.SequenceDataFactory;

import javax.swing.table.TableModel;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Map;

/**
 * The sequence data source (RD-13.3, CWBA-276): generated rows, as {"sequence": {"queries": {name: {"kind": "number",
 * "start": 1, "step": 1, "limit": 100, "ascending": true}}}}.
 * <ul>
 * <li>Only three kinds are made and run on the web: numbers ({@code number}), true and false ({@code boolean}) and the
 * values of an array parameter ({@code array}). Other kinds (the server's printers, test generators) are kept as they
 * are and a source holding one is read-only.</li>
 * <li>A number sequence has at most {@value #MAX_ROWS} rows; the web designer runs a source only as {@link Checked},
 * which refuses other kinds and longer sequences.</li>
 * </ul>
 */
final class SequenceSources {
  static final String TYPE = SequenceDataFactory.class.getName();
  static final int MAX_ROWS = 10_000;
  static final int MAX_TEXT = 200;
  static final String READ_ONLY = "This sequence data source has a kind of sequence the web designer doesn't make or run; edit it in Report Designer";
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private SequenceSources() {
  }

  static boolean handles( Object df ) {
    return df instanceof SequenceDataFactory;
  }

  /** The kind of a sequence the web designer makes, or null for any other. */
  static String kind( Sequence s ) {
    if ( s == null ) {
      return null;
    }
    Class<?> c = s.getClass();
    return c == NumberSequence.class ? "number" : c == BooleanSequence.class ? "boolean" : c == ArraySequence.class ? "array" : null;
  }

  /** Whether every sequence of this source is one the web designer makes. */
  static boolean allKnown( SequenceDataFactory df ) {
    for ( String q : df.getQueryNames() ) {
      if ( kind( df.getSequence( q ) ) == null ) {
        return false;
      }
    }
    return true;
  }

  static ObjectNode read( SequenceDataFactory df ) {
    ObjectNode n = F.objectNode();
    ObjectNode qs = n.putObject( "queries" );
    for ( String q : df.getQueryNames() ) {
      Sequence s = df.getSequence( q );
      String kind = kind( s );
      ObjectNode o = qs.putObject( q ).put( "kind", kind == null ? "other" : kind );
      if ( "number".equals( kind ) ) {
        o.put( "start", decimal( s.getParameter( "start" ), BigDecimal.ONE ) ).put( "step", decimal( s.getParameter( "step" ), BigDecimal.ONE ) )
          .put( "limit", s.getParameter( "limit" ) instanceof Integer ? (Integer) s.getParameter( "limit" ) : 100 )
          .put( "ascending", !Boolean.FALSE.equals( s.getParameter( "ascending" ) ) );
      } else if ( "boolean".equals( kind ) ) {
        o.put( "trueFirst", !Boolean.FALSE.equals( s.getParameter( "true-as-first" ) ) )
          .put( "trueText", text( s.getParameter( "true-text" ), "true" ) ).put( "falseText", text( s.getParameter( "false-text" ), "false" ) );
      } else if ( "array".equals( kind ) ) {
        o.put( "column", text( s.getParameter( "column" ), "" ) ).put( "label", text( s.getParameter( "display-name" ), null ) );
      }
    }
    return n;
  }

  /** A new sequence data source from the editor. */
  static SequenceDataFactory create( String id, JsonNode a ) {
    SequenceDataFactory df = new SequenceDataFactory();
    JsonNode names = a.path( "queries" );
    if ( !names.isArray() || names.isEmpty() || names.size() > 100 ) {
      throw new DocumentApplier.Refused( id + ": a sequence data source has 1 to 100 queries" );
    }
    for ( JsonNode q : names ) {
      ReportData.name( q.asText(), id + ": sequence" );
      df.addSequence( q.asText(), placeholder() );
    }
    apply( id, df, F.objectNode(), a.path( "sequence" ) );
    return df;
  }

  /** A new query's sequence: the numbers 1 to 10. */
  static Sequence placeholder() {
    NumberSequence s = new NumberSequence();
    s.setParameter( "limit", 10 );
    return s;
  }

  /** Applies the queries' sequences that changed (the panel added, renamed or deleted the queries already). */
  static int apply( String id, SequenceDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return 0;
    }
    int changes = 0;
    JsonNode qs = after.path( "queries" );
    for ( Iterator<String> it = qs.fieldNames(); it.hasNext(); ) {
      String q = it.next();
      Sequence was = df.getSequence( q );
      if ( was == null ) {
        throw new DocumentApplier.Refused( id + ": the sequence data source has no query " + q );
      }
      JsonNode a = qs.get( q );
      if ( a.equals( before.path( "queries" ).path( q ) ) ) {
        continue;
      }
      if ( kind( was ) == null ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": " + READ_ONLY );
      }
      df.addSequence( q, sequence( id + ": " + q, a ) );
      changes++;
    }
    return changes;
  }

  /** A sequence from the editor's values, checked. */
  static Sequence sequence( String where, JsonNode a ) {
    String kind = a.path( "kind" ).asText( "" );
    switch ( kind ) {
      case "number": {
        NumberSequence s = new NumberSequence();
        JsonNode limit = a.path( "limit" );
        if ( !limit.canConvertToInt() || !limit.isIntegralNumber() || limit.asInt() < 1 || limit.asInt() > MAX_ROWS ) {
          throw new DocumentApplier.Refused( where + ": a number sequence has 1 to " + MAX_ROWS + " rows" );
        }
        s.setParameter( "limit", limit.asInt() );
        s.setParameter( "start", number( where, "start", a.path( "start" ) ) );
        s.setParameter( "step", number( where, "step", a.path( "step" ) ) );
        s.setParameter( "ascending", !a.path( "ascending" ).isBoolean() || a.get( "ascending" ).asBoolean() );
        return s;
      }
      case "boolean": {
        BooleanSequence s = new BooleanSequence();
        s.setParameter( "true-as-first", !a.path( "trueFirst" ).isBoolean() || a.get( "trueFirst" ).asBoolean() );
        s.setParameter( "true-text", label( where, a.path( "trueText" ), "true" ) );
        s.setParameter( "false-text", label( where, a.path( "falseText" ), "false" ) );
        return s;
      }
      case "array": {
        ArraySequence s = new ArraySequence();
        String column = a.path( "column" ).asText( "" ).trim();
        ReportData.name( column, where + ": the parameter" );
        s.setParameter( "column", column );
        String display = label( where, a.path( "label" ), null );
        if ( display != null && !display.isBlank() ) {
          s.setParameter( "display-name", display );
        }
        return s;
      }
      default:
        throw new DocumentApplier.Refused( where + ": a sequence is numbers, true and false, or a parameter's values" );
    }
  }

  private static BigDecimal number( String where, String what, JsonNode v ) {
    if ( v.isMissingNode() || v.isNull() ) {
      return BigDecimal.ONE;
    }
    try {
      BigDecimal d = new BigDecimal( v.asText() );
      if ( d.abs().compareTo( new BigDecimal( "1e15" ) ) > 0 || d.scale() > 10 ) {
        throw new NumberFormatException();
      }
      return d;
    } catch ( NumberFormatException e ) {
      throw new DocumentApplier.Refused( where + ": the " + what + " is a number up to 10^15, with at most 10 decimals" );
    }
  }

  private static String label( String where, JsonNode v, String dflt ) {
    if ( v.isMissingNode() || v.isNull() ) {
      return dflt;
    }
    String t = v.asText();
    if ( t.length() > MAX_TEXT || t.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) ) {
      throw new DocumentApplier.Refused( where + ": a text is at most " + MAX_TEXT + " characters, without control characters" );
    }
    return t;
  }

  private static String decimal( Object o, BigDecimal dflt ) {
    return ( o instanceof BigDecimal ? (BigDecimal) o : dflt ).toPlainString();
  }

  private static String text( Object o, String dflt ) {
    return o instanceof String ? (String) o : dflt;
  }

  /** Deletes a query (the engine's source has no way to). */
  @SuppressWarnings( "unchecked" )
  static void remove( SequenceDataFactory df, String q ) {
    try {
      Field f = SequenceDataFactory.class.getDeclaredField( "sequences" );
      f.setAccessible( true );
      ( (Map<String, Sequence>) f.get( df ) ).remove( q );
    } catch ( ReflectiveOperationException | RuntimeException e ) {
      throw new DocumentApplier.Refused( "The sequence data source's queries can't be deleted here" );
    }
  }

  /** The copy the web designer runs, or the source itself when it isn't a sequence source. */
  static org.pentaho.reporting.engine.classic.core.DataFactory checked( org.pentaho.reporting.engine.classic.core.DataFactory df ) {
    if ( !handles( df ) || df instanceof Checked ) {
      return df;
    }
    SequenceDataFactory s = (SequenceDataFactory) df;
    Checked c = new Checked();
    for ( String q : s.getQueryNames() ) {
      c.addSequence( q, s.getSequence( q ) );
    }
    return c;
  }

  /** A sequence source that runs only the kinds the web designer makes, and number sequences of at most {@value #MAX_ROWS} rows. */
  static final class Checked extends SequenceDataFactory {
    private static final long serialVersionUID = 1L;

    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TYPE );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      Sequence s = getSequence( query );
      String kind = kind( s );
      if ( kind == null ) {
        throw new ReportDataFactoryException( READ_ONLY );
      }
      if ( "number".equals( kind ) ) {
        Object limit = s.getParameter( "limit" );
        int rows = limit instanceof Integer ? (Integer) limit : limit == null ? 100 : -1;
        if ( rows < 0 || rows > MAX_ROWS ) {
          throw new ReportDataFactoryException( "The web designer runs number sequences of at most " + MAX_ROWS + " rows" );
        }
      }
      return super.queryData( query, parameters );
    }
  }
}
