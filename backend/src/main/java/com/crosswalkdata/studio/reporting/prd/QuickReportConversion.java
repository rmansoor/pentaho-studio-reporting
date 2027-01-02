/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.crosswalkdata.studio.reporting.meta.MqlFormula;
import com.crosswalkdata.studio.reporting.sources.SourceQuery;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A Quick report (.xtable) as a report for the web Report Designer (RD-7.4, CWBA-262): the .prpt of
 * {@link PrptExporter}, and what it doesn't keep of the Quick report, for the author to read before converting.
 */
public final class QuickReportConversion {
  private static final Set<String> NO_VALUE = Set.of( "IS_NULL", "NOT_NULL" );

  private QuickReportConversion() {
  }

  /** The .prpt, with the prompt values saved in the report. */
  public static byte[] convert( JsonNode file ) throws Exception {
    return new PrptExporter().export( withoutFilterPrompts( file ) ).bytes;
  }

  /**
   * The saved query names every filter, so that a schedule or dashboard can set it, and the compiler makes a report
   * parameter of each. In the converted report only the filters that ask the viewer become parameters; the others
   * stay fixed, as in the Quick report.
   */
  static JsonNode withoutFilterPrompts( JsonNode file ) {
    Set<String> fixed = new HashSet<>();
    for ( JsonNode f : file.path( "filters" ) ) {
      if ( !f.path( "prompt" ).isObject() ) {
        fixed.add( Json.text( f, "id", "" ) );
      }
    }
    ObjectNode out = file.deepCopy();
    for ( JsonNode f : out.path( "exec" ).path( "query" ).path( "filters" ) ) {
      if ( fixed.contains( Json.text( f, "param", "" ) ) ) {
        ( (ObjectNode) f ).remove( "param" );
      }
    }
    return out;
  }

  /** What the author should know first, one point each: what the converted report doesn't keep, and what is different to edit. */
  public static List<String> notes( JsonNode file ) {
    List<String> out = new ArrayList<>();
    prompts( file, out );
    fixedText( file.path( "options" ).path( "bands" ), out );

    List<String> rank = new ArrayList<>();
    List<String> range = new ArrayList<>();
    for ( JsonNode c : file.path( "columns" ) ) {
      Set<String> kinds = new HashSet<>();
      c.path( "rules" ).forEach( r -> kinds.add( Json.text( r, "kind", "value" ) ) );
      if ( kinds.contains( "rank" ) ) {
        rank.add( caption( c ) );
      }
      if ( CalcColumns.isCalc( c ) && ( kinds.contains( "scale" ) || kinds.contains( "icons" ) ) ) {
        range.add( caption( c ) );
      }
    }
    if ( !rank.isEmpty() ) {
      out.add( "Top/bottom formatting on " + list( rank ) + " keeps today's cut-offs. It won't follow newer data." );
    }
    if ( !range.isEmpty() ) {
      out.add( "The colour scale or icons on " + list( range ) + " keep the lowest and highest values of today's data. They won't follow newer data." );
    }

    CalcColumns.Plan plan = CalcColumns.plan( file );
    List<String> broken = new ArrayList<>();
    file.path( "columns" ).forEach( c -> {
      if ( !plan.keeps( c ) ) {
        broken.add( caption( c ) );
      }
    } );
    if ( !broken.isEmpty() ) {
      out.add( "Calculated columns with an error are left out: " + list( broken ) + "." );
    }

    List<String> subs = new ArrayList<>();
    file.path( "subreports" ).forEach( s -> {
      String target = Json.text( s, "target", "" );
      subs.add( target.substring( target.lastIndexOf( '/' ) + 1 ).replaceAll( "(?i)\\.xtable$", "" ) );
    } );
    if ( !subs.isEmpty() ) {
      out.add( "Sub-reports are copied in: " + list( subs ) + ". Later changes to the originals don't reach the copies." );
    }
    JsonNode bands = file.path( "options" ).path( "bands" );
    if ( ReportBands.showsTitle( bands ) && bands.path( "companyLogo" ).asBoolean( false ) ) {
      out.add( "The company logo is copied in. A new brand doesn't reach the copy." );
    } else if ( ReportBands.showsTitle( bands ) && !Json.text( bands, "logo", "" ).isBlank() ) {
      out.add( "The logo is copied in. A new logo in the repository doesn't reach the copy." );
    }
    if ( SourceQuery.has( file ) && "sql".equals( Json.text( file.path( "source" ), "type", "" ) ) ) {
      out.add( "The SQL query runs on the plain connection. Outside the Designer it runs without Studio's read-only setting, row limit and "
        + "timeout, so the connection's database account must be read-only." );
    }
    if ( ReportCrosstab.isCrosstab( file ) ) {
      out.add( "The crosstab prints as before but can't be changed in the web Report Designer. The rest of the report can." );
    } else if ( ReportBands.showsTitle( bands ) || !ReportCharts.at( file, -1, "header" ).isEmpty() ) {
      // ReportBands: the headings follow the title on page 1, and stand in the page header after that
      out.add( "The column headings are there twice: in the report header for page 1, and in the page header for later pages. Change both." );
    }
    return out;
  }

  private static void prompts( JsonNode file, List<String> out ) {
    List<String> dropped = new ArrayList<>();
    List<String> fixed = new ArrayList<>();
    List<String> formula = new ArrayList<>();
    List<String> plain = new ArrayList<>();
    for ( JsonNode f : file.path( "filters" ) ) {
      JsonNode p = f.path( "prompt" );
      String op = Json.text( f, "op", "EQUAL" );
      if ( !p.isObject() || NO_VALUE.contains( op ) ) {
        continue;
      }
      String label = Json.text( p, "label", "" ).isBlank() ? caption( f ) : Json.text( p, "label", "" );
      boolean computed = !Json.text( p, "defaultFormula", "" ).isBlank();
      if ( !computed && savedValues( file, f ).size() == 0 ) {
        dropped.add( label );
        continue;
      }
      if ( !asked( f, op ) ) {
        fixed.add( label );
      } else {
        String control = Json.text( p, "control", "" );
        JsonNode rules = p.path( "validation" );
        boolean checked = rules.path( "required" ).asBoolean( false ) || !Json.text( rules, "min", "" ).isEmpty()
          || !Json.text( rules, "max", "" ).isEmpty() || !Json.text( rules, "pattern", "" ).isEmpty();
        if ( !"text".equals( control ) && !"textarea".equals( control ) || p.path( "dependsOn" ).size() > 0 || checked ) {
          plain.add( label );
        }
      }
      if ( computed ) {
        formula.add( label );
      }
    }
    if ( !dropped.isEmpty() ) {
      out.add( "Prompts without a saved value are left out, with their filters: " + list( dropped )
        + ". To keep one, give it a value in the Quick report and save it first." );
    }
    if ( !fixed.isEmpty() ) {
      out.add( "These prompts become fixed filters with their saved value: " + list( fixed ) + "." );
    }
    if ( !plain.isEmpty() ) {
      out.add( "These prompts ask with a plain box, without a list of choices or checks: " + list( plain ) + "." );
    }
    if ( !formula.isEmpty() ) {
      out.add( "The default worked out by a formula becomes today's value: " + list( formula ) + "." );
    }
  }

  /** Whether the compiler makes a report parameter of the prompt (see MetadataResource.buildQuery). */
  private static boolean asked( JsonNode f, String op ) {
    String type = Json.text( f, "dataType", "" );
    boolean total = !"NONE".equals( Json.text( f, "aggregation", "NONE" ) );
    return ( total || "STRING".equals( type ) || "NUMERIC".equals( type ) ) && MqlFormula.buildParam( "x", op, Json.text( f, "id", "" ) ) != null;
  }

  private static JsonNode savedValues( JsonNode file, JsonNode f ) {
    for ( JsonNode q : file.path( "exec" ).path( "query" ).path( "filters" ) ) {
      if ( Json.text( f, "id", "" ).equals( Json.text( q, "param", null ) ) ) {
        return q.path( "values" );
      }
    }
    return f.path( "values" );
  }

  private static void fixedText( JsonNode bands, List<String> out ) {
    Set<String> used = new HashSet<>();
    for ( String band : new String[] { "header", "footer" } ) {
      for ( String side : new String[] { "left", "center", "right" } ) {
        used.add( Json.text( bands.path( band ).path( side ), "token", "none" ) );
      }
    }
    List<String> what = new ArrayList<>();
    if ( used.contains( "date" ) || used.contains( "datetime" ) ) {
      what.add( "the date" );
    }
    if ( used.contains( "user" ) ) {
      what.add( "the user's name" );
    }
    if ( used.contains( "filters" ) ) {
      what.add( "the filters" );
    }
    if ( !what.isEmpty() ) {
      out.add( "In the page header and footer, " + String.join( " and ", what ) + ( what.size() == 1 && !used.contains( "filters" ) ? " becomes" : " become" )
        + " fixed text from the moment you convert." );
    }
  }

  private static String caption( JsonNode n ) {
    String c = Json.text( n, "caption", "" );
    return c.isBlank() ? Json.text( n, "column", "" ) : c;
  }

  private static String list( List<String> names ) {
    return String.join( ", ", names );
  }
}
