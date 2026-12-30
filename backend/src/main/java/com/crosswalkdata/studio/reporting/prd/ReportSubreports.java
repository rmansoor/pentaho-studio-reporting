/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.function.ItemCountFunction;
import org.pentaho.reporting.engine.classic.core.style.BandStyleKeys;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sub-reports (CWBA-102): a saved Studio report embedded per detail row, or in a group's header or footer, with its
 * filters fed from the parent row (master-detail: invoices, statements). Defined in {@code spec.subreports}:
 * <pre>
 * {"id": "lines", "target": "/home/admin/Order lines.xtable", "group": 0, "band": "header",   // or "footer" | "detail"
 *  "params": [{"name": "<child filter id>", "field": "<parent field>"}], "pageBreak": "none" | "before" | "after"}
 * </pre>
 * The child is compiled like any Studio report and becomes an engine {@link SubReport}: its query is added to the
 * parent's metadata data source under its own name (so the child must use the parent's data model, and the .prpt
 * embeds one XMI), its prompts become input parameters mapped from parent fields, and its column header row moves
 * from the page header (inline sub-reports have none) to the top of the sub-report. It renders in every format
 * and opens in Report Designer as an ordinary sub-report.
 */
final class ReportSubreports {
  static final int MAX_SUBREPORTS = 5;

  private ReportSubreports() {
  }

  /** A compiled child: its report (layout and expressions), its query name and MQL, its parameter names. */
  static final class Child {
    final MasterReport report;
    final String queryName;
    final String mql;
    final Set<String> params;

    Child( MasterReport report, String queryName, String mql, Set<String> params ) {
      this.report = report;
      this.queryName = queryName;
      this.mql = mql;
      this.params = params;
    }
  }

  /** Builds a child from its definition (its saved file is loaded by the caller). */
  interface Builder {
    Child build( JsonNode def, String queryName ) throws Exception;
  }

  /** Puts a query into the parent's data source (a PmdDataFactory, or any factory a test supplies). */
  interface QuerySink {
    void add( String name, String query );
  }

  static void attach( MasterReport report, JsonNode file, Builder builder, QuerySink sink ) throws Exception {
    JsonNode subs = file.path( "subreports" );
    if ( subs.size() == 0 ) {
      return;
    }
    if ( subs.size() > MAX_SUBREPORTS ) {
      throw new Json.BadRequest( "A report can have at most " + MAX_SUBREPORTS + " sub-reports" );
    }
    if ( ReportCrosstab.isCrosstab( file ) ) {
      throw new Json.BadRequest( "A crosstab report cannot hold sub-reports" );
    }
    Set<String> fields = CalcColumns.allFields( file );
    Set<String> ids = new HashSet<>();
    int groups = file.path( "groups" ).size();
    for ( JsonNode def : subs ) {
      String id = Json.required( def, "id" ).replaceAll( "[^A-Za-z0-9_]", "_" );
      if ( !ids.add( id ) ) {
        throw new Json.BadRequest( "Two sub-reports have the id " + id );
      }
      String band = Json.text( def, "band", "header" );
      int group = def.path( "group" ).asInt( -1 );
      if ( !"detail".equals( band ) && ( group < 0 || group >= groups ) ) {
        throw new Json.BadRequest( "Sub-report " + id + ": the report has no such group" );
      }
      Child child = builder.build( def, "studio_sub_" + id );
      sink.add( child.queryName, child.mql );

      SubReport sub = new SubReport();
      sub.setName( "studio-sub-" + id );
      sub.setQuery( child.queryName );
      sub.setQueryLimit( child.report.getQueryLimit() );
      move( child.report, sub );
      for ( JsonNode p : def.path( "params" ) ) {
        String name = Json.required( p, "name" );
        String field = Json.required( p, "field" );
        if ( !child.params.contains( name ) ) {
          throw new Json.BadRequest( "Sub-report " + id + ": the child report has no filter " + name + " to set" );
        }
        if ( !fields.contains( field ) ) {
          throw new Json.BadRequest( "Sub-report " + id + ": " + field + " is not a field of this report" );
        }
        sub.addInputParameter( field, name );
      }
      pageBreak( report, sub, Json.text( def, "pageBreak", "none" ), id );

      Band target;
      if ( "detail".equals( band ) ) {
        target = report.getItemBand();
      } else {
        RelationalGroup g = (RelationalGroup) report.getGroup( group );
        target = "footer".equals( band ) ? g.getFooter() : g.getHeader();
      }
      target.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
      target.addElement( sub );
    }
  }

  /**
   * Moves the child's content into the sub-report: report header (title band), the column header row (from the page
   * header; inline sub-reports print no page bands), groups, details, report footer, and its expressions.
   */
  static void move( MasterReport child, SubReport sub ) {
    Band header = sub.getReportHeader();
    header.getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    List<Element> top = new ArrayList<>();
    for ( Element e : child.getReportHeader().getElementArray() ) {
      top.add( e );
    }
    boolean hasColumnCopy = top.stream().anyMatch( e -> "studio-column-header".equals( e.getName() ) );
    for ( Element e : top ) {
      child.getReportHeader().removeElement( e );
      header.addElement( e );
    }
    if ( !hasColumnCopy ) {
      for ( Element e : child.getPageHeader().getElementArray() ) {
        if ( "studio-column-header".equals( e.getName() ) ) {
          child.getPageHeader().removeElement( e );
          e.setStyleExpression( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.VISIBLE, null );
          header.addElement( e );
        }
      }
    } else {
      // the copy shows on page 1 of the child only; inside a sub-report it always shows
      for ( Element e : header.getElementArray() ) {
        if ( "studio-column-header".equals( e.getName() ) ) {
          e.setStyleExpression( org.pentaho.reporting.engine.classic.core.style.ElementStyleKeys.VISIBLE, null );
        }
      }
    }
    // the detail row: moved explicitly (moving the root group alone leaves the sub-report's item band empty)
    Element[] details = child.getItemBand().getElementArray();
    boolean detailsVisible = child.getItemBand().isVisible();
    for ( Element e : details ) {
      child.getItemBand().removeElement( e );
    }
    sub.setRootGroup( child.getRootGroup() );
    for ( Element e : details ) {
      sub.getItemBand().addElement( e );
    }
    sub.getItemBand().setVisible( detailsVisible );
    for ( Element e : child.getReportFooter().getElementArray() ) {
      child.getReportFooter().removeElement( e );
      sub.getReportFooter().addElement( e );
    }
    sub.getReportFooter().getStyle().setStyleProperty( BandStyleKeys.LAYOUT, BandStyleKeys.LAYOUT_BLOCK );
    for ( Expression x : child.getExpressions().getExpressions() ) {
      sub.addExpression( x );
    }
    // the child's report-level style (template font, size, colour) applies inside the sub-report too
    for ( org.pentaho.reporting.engine.classic.core.style.StyleKey k : child.getStyle().getDefinedPropertyNamesArray() ) {
      if ( k != null ) { // a sparse array: undefined keys are null
        sub.getStyle().setStyleProperty( k, child.getStyle().getStyleProperty( k ) );
      }
    }
  }

  /** Page break before (not before the first parent) or after each instance. */
  static void pageBreak( MasterReport report, SubReport sub, String mode, String id ) {
    if ( "after".equals( mode ) ) {
      sub.getStyle().setStyleProperty( BandStyleKeys.PAGEBREAK_AFTER, Boolean.TRUE );
    } else if ( "before".equals( mode ) ) {
      String count = "studio_sub_" + id + "_n";
      ItemCountFunction n = new ItemCountFunction();
      n.setName( count );
      report.addExpression( n );
      FormulaExpression f = new FormulaExpression();
      f.setFormula( "=[" + count + "]>1" );
      sub.setStyleExpression( BandStyleKeys.PAGEBREAK_BEFORE, f );
    } else if ( !"none".equals( mode ) ) {
      throw new Json.BadRequest( "Page break must be none, before or after" );
    }
  }
}
