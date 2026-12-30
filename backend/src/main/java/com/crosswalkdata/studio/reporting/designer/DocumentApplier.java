/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.Band;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.core.metadata.ElementTypeRegistry;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.AttributeMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ElementMetaData;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.PieSparklineType;
import org.pentaho.reporting.engine.classic.extensions.modules.sparklines.SparklineStyleKeys;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;

/**
 * Applies an edited designer document to the report it was read from (RD-0.2, CWBA-224). The document is compared
 * with a fresh read of the stored report ({@link DocumentReader}), element by element by {@code id}, and only what
 * differs is changed in the model; everything else (values the JSON can't express, data sources, bundle entries) is
 * left exactly as parsed, so the bundle writer keeps it.
 * <p>
 * What a save can change: element names, attribute values (converted to the type the engine's metadata declares),
 * own styles (set or removed), attribute and style expressions (set, changed, removed), and the children of bands
 * (RD-0.5, CWBA-227): elements inserted (an {@code id} starting with {@code new:} and a type), deleted (left out) or
 * moved (an existing {@code id} under another band, or at another position). Groups can be added, removed, reordered
 * and nested, and their fields changed (RD-5.1, {@link GroupChains}); sub-reports, inline and banded, can be added
 * (with their skeleton) and removed (RD-6.1); the rest of the fixed structure (the report's bands, group bodies and
 * the details) can't change, nor can an existing sub-report move to another band; changes to values only
 * shown as structured or opaque, and expressions that run scripts (see {@link DesignerMetadata}), are refused.
 */
public final class DocumentApplier {
  /** A document change the save can't apply; the message is for the author. */
  public static final class Refused extends RuntimeException {
    public Refused( String message ) {
      super( message );
    }
  }

  /** New elements are given ids starting with this by the designer; the server assigns tree positions again on read. */
  public static final String NEW = "new:";
  /** Report Designer's own attributes: guide lines (RD-1.5), hiding a band or element in the designer (RD-1.8). */
  static final String DESIGNER_NS = "http://reporting.pentaho.org/namespaces/report-designer/2.0";
  static final String HIDE_IN_DESIGNER = "hideInLayoutGUI";
  private final Map<String, Element> byId = new HashMap<>();
  /** Bands whose children change, with their children in the new order (applied once the whole tree is checked). */
  private final Map<Band, java.util.List<Element>> newChildren = new java.util.LinkedHashMap<>();
  /** RD-6.1, RD-9.1: bands that gain or lose a sub-report or crosstab, with their sub-reports in order. */
  private final Map<org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand, java.util.List<SubReport>> newSubReports = new java.util.LinkedHashMap<>();
  /** The report and sub-reports around the element being applied, innermost first. */
  private final java.util.Deque<org.pentaho.reporting.engine.classic.core.AbstractReportDefinition> around = new java.util.ArrayDeque<>();
  private final java.util.Set<String> seen = new java.util.HashSet<>();
  private int changes;
  /** Each element the document names, with the id the document gives it (the designer's ids, new: ones included). */
  private final Map<Element, String> clientIds = new java.util.IdentityHashMap<>();

  /** The report being changed (its resource manager makes embedded images' keys, its bundle has their entries). */
  private final MasterReport report;

  private DocumentApplier( MasterReport report ) {
    this.report = report;
  }

  /** @return the number of changes applied (0: nothing to save). */
  public static int apply( MasterReport report, JsonNode stored, JsonNode edited ) {
    return apply( report, stored, edited, null );
  }

  /**
   * As {@link #apply(MasterReport, JsonNode, JsonNode)}; also fills {@code idsOut} with each element and the id the
   * edited document gives it, so a layout of the edited report can answer in the designer's ids (RD-1.2).
   */
  public static int apply( MasterReport report, JsonNode stored, JsonNode edited, Map<Element, String> idsOut ) {
    if ( edited.path( "version" ).asInt() != DocumentReader.VERSION ) {
      throw new Refused( "This document was made by a different version of the designer; reopen the report" );
    }
    DocumentApplier a = new DocumentApplier( report );
    // RD-10.2: the report's own files first, so that elements can name a file added in the same save
    BundleResources.Changes files = edited.has( BundleResources.FIELD )
      ? BundleResources.apply( report, stored.path( BundleResources.FIELD ), edited.get( BundleResources.FIELD ) )
      : BundleResources.Changes.NONE;
    a.changes += files.count();
    a.index( report, "r" );
    Map<String, JsonNode> storedNodes = new HashMap<>();
    indexJson( stored.get( "report" ), storedNodes );
    a.element( storedNodes, edited.get( "report" ) );
    // RD-4.1: the master report's parameters
    if ( edited.has( "parameters" ) ) {
      a.changes += ParameterSources.apply( report, stored.path( "parameters" ), edited.get( "parameters" ) );
    }
    // RD-2.6: the report's own settings (properties, encodings)
    if ( edited.has( "properties" ) ) {
      a.changes += ReportSettings.apply( report, stored.path( "properties" ), edited.get( "properties" ) );
    }
    // RD-10.1: the stylesheet's rules and the style file it uses (after the files: it can name one added now)
    if ( edited.has( StyleSheets.FIELD ) ) {
      a.changes += StyleSheets.apply( report, stored.path( StyleSheets.FIELD ), edited.get( StyleSheets.FIELD ) );
    }
    if ( idsOut != null ) {
      idsOut.putAll( a.clientIds );
    }
    // RD-5.1: groups added, removed, reordered or nested (the chain is rebuilt before the bands' contents)
    Map<String, Element> elements = new HashMap<>();
    a.clientIds.forEach( ( el, cid ) -> elements.put( cid, el ) );
    a.changes += GroupChains.apply( edited.get( "report" ), storedNodes, elements );
    // bands are rebuilt only after the whole document is checked, cleared first so moves between bands work
    for ( Band b : a.newChildren.keySet() ) {
      b.clear();
    }
    for ( Map.Entry<Band, java.util.List<Element>> e : a.newChildren.entrySet() ) {
      for ( Element c : e.getValue() ) {
        e.getKey().addElement( c );
      }
    }
    a.newSubReports.forEach( ( band, reports ) -> {
      for ( SubReport r : band.getSubReports() ) {
        band.removeSubreport( r );
      }
      reports.forEach( band::addSubReport );
    } );
    files.checkUnused( report );
    return a.changes;
  }

  private void index( Element e, String id ) {
    byId.put( id, e );
    if ( e instanceof Section ) {
      Section s = (Section) e;
      for ( int i = 0; i < s.getElementCount(); i++ ) {
        index( s.getElement( i ), id + "." + i );
      }
    }
    if ( e instanceof RootLevelBand ) {
      RootLevelBand rl = (RootLevelBand) e;
      for ( int i = 0; i < rl.getSubReportCount(); i++ ) {
        index( rl.getSubReport( i ), id + ".s" + i );
      }
    }
  }

  /** A read-only subtree's ids, so a copy of one elsewhere in the document is still caught as a duplicate. */
  private void markSeen( JsonNode n ) {
    n.path( "children" ).forEach( c -> {
      if ( !seen.add( c.path( "id" ).asText() ) ) {
        throw new Refused( "Element " + c.path( "id" ).asText() + " appears twice in the document" );
      }
      markSeen( c );
    } );
    n.path( "subreports" ).forEach( this::markSeen );
  }

  private static void indexJson( JsonNode n, Map<String, JsonNode> out ) {
    out.put( n.path( "id" ).asText(), n );
    n.path( "children" ).forEach( c -> indexJson( c, out ) );
    n.path( "subreports" ).forEach( c -> indexJson( c, out ) );
  }

  private static final JsonNode EMPTY = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();

  /** Applies one edited element (and its subtree) and returns the engine element it stands for. */
  private Element element( Map<String, JsonNode> storedNodes, JsonNode after ) {
    if ( after == null || !after.isObject() ) {
      throw new Refused( "The document has no report" );
    }
    String id = after.path( "id" ).asText();
    if ( !seen.add( id ) ) {
      throw new Refused( "Element " + id + " appears twice in the document" );
    }
    Element e;
    JsonNode before;
    boolean morphed = false;
    if ( id.startsWith( NEW ) ) {
      String readOnly = WebEditable.elementReason( after.path( "type" ).asText() );
      if ( readOnly != null && !after.path( "type" ).asText().isBlank() ) {
        throw new Refused( "Element " + id + ": a " + after.path( "type" ).asText() + " can't be added on the web yet. " + readOnly );
      }
      e = create( after.path( "type" ).asText(), id );
      ChartSources.checkNew( after, "Element " + id );
      before = EMPTY;
      changes++;
    } else {
      e = byId.get( id );
      before = storedNodes.get( id );
      if ( e == null || before == null ) {
        throw new Refused( "Element " + id + " isn't in the stored report; reopen the report" );
      }
      if ( !Objects.equals( before.path( "type" ).asText(), after.path( "type" ).asText() ) ) {
        morph( e, id, before.path( "type" ).asText(), after.path( "type" ).asText() );
        morphed = true;
      }
      // RD-0.6: what the designer can't edit yet stays exactly as it was (it may still be moved or deleted whole)
      if ( Crosstabs.TYPE.equals( before.path( "type" ).asText() ) ) {
        crosstab( storedNodes, (SubReport) e, id, before, after );
        return e;
      }
      if ( !inCrosstab && WebEditable.elementReason( before.path( "type" ).asText() ) != null ) {
        if ( !same( before, after ) ) {
          throw new Refused( "Element " + id + " (" + before.path( "type" ).asText() + ") can't be edited on the web yet; edit it in Report Designer" );
        }
        markSeen( after );
        clientIds.put( e, id );
        return e;
      }
    }
    if ( !Objects.equals( text( before, "name" ), text( after, "name" ) ) ) {
      e.setName( text( after, "name" ) );
      changes++;
    }
    if ( e instanceof org.pentaho.reporting.engine.classic.core.RelationalGroup && after.has( "fields" ) ) {
      groupFields( (org.pentaho.reporting.engine.classic.core.RelationalGroup) e, id, before.path( "fields" ), after.get( "fields" ) );
    }
    attributes( e, id, before.path( "attributes" ), after.path( "attributes" ), morphed );
    richText( id, after.path( "type" ).asText(), before.path( "attributes" ), after.path( "attributes" ), after.path( "attributeExpressions" ) );
    styles( e, id, before.path( "styles" ), after.path( "styles" ) );
    attributeExpressions( e, id, before.path( "attributeExpressions" ), after.path( "attributeExpressions" ) );
    styleExpressions( e, id, before.path( "styleExpressions" ), after.path( "styleExpressions" ) );
    // RD-3.1: data sources and the active query
    if ( TocIndex.TYPES.contains( after.path( "type" ).asText() ) ) {
      TocIndex.keepData( (org.pentaho.reporting.engine.classic.core.AbstractReportDefinition) e, id, before, after ); // RD-11.1
    } else if ( e instanceof org.pentaho.reporting.engine.classic.core.AbstractReportDefinition ) {
      changes += ReportData.apply( (org.pentaho.reporting.engine.classic.core.AbstractReportDefinition) e, id, before, after );
    }
    // RD-6.2: what a sub-report imports from its parent and exports to it
    if ( e instanceof SubReport ) {
      changes += SubReportParameters.apply( (SubReport) e, id, before, after );
    }
    if ( e instanceof org.pentaho.reporting.engine.classic.core.AbstractReportDefinition && after.has( "expressions" ) ) {
      reportFunctions( (org.pentaho.reporting.engine.classic.core.AbstractReportDefinition) e, id, before.path( "expressions" ), after.path( "expressions" ) );
    }
    boolean report = e instanceof org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
    if ( report ) {
      around.push( (org.pentaho.reporting.engine.classic.core.AbstractReportDefinition) e );
    }
    if ( e instanceof SubReport && id.startsWith( NEW ) ) {
      // RD-6.1: a new sub-report comes with its skeleton (bands, its one group, the details); the engine's own
      // default parts take the skeleton's ids, and what the bands hold is added as in any band
      java.util.List<Element> parts = new java.util.ArrayList<>();
      for ( int i = 0; i < ( (SubReport) e ).getElementCount(); i++ ) {
        parts.add( ( (SubReport) e ).getElement( i ) );
      }
      adopt( storedNodes, id, parts, after.path( "children" ) );
    } else {
      children( storedNodes, e, id, before.path( "children" ), after.path( "children" ) );
    }
    subReports( storedNodes, e, id, before.path( "subreports" ), after.path( "subreports" ) );
    if ( report ) {
      around.pop();
    }
    clientIds.put( e, id );
    return e;
  }

  /** RD-9.1: of a stored crosstab, its definition, query and name change; everything else stays as it was. */
  private void crosstab( Map<String, JsonNode> storedNodes, SubReport e, String id, JsonNode before, JsonNode after ) {
    if ( !same( rest( before ), rest( after ) ) ) {
      throw new Refused( "Element " + id + ": of a crosstab, only its fields, measures, totals, query, name and how its headers and cells look change on the web; edit the rest in Report Designer" );
    }
    // first how its headers and cells look, by their stored places; then the definition, which takes them along
    JsonNode was = before.path( "children" );
    JsonNode now = after.path( "children" );
    if ( now.size() != was.size() ) {
      throw new Refused( "Element " + id + ": a crosstab's parts are made from its definition" );
    }
    for ( int i = 0; i < now.size(); i++ ) {
      if ( same( was.get( i ), now.get( i ) ) ) {
        markSeen( now.get( i ) );
      } else {
        if ( !"crosstab".equals( was.get( i ).path( "type" ).asText() ) || before.path( "crosstab" ).has( "readOnly" ) ) {
          throw new Refused( "Element " + was.get( i ).path( "id" ).asText() + " is a part of a crosstab that can't be edited on the web; edit it in Report Designer" );
        }
        Crosstabs.looks( was.get( i ), now.get( i ) );
        inCrosstab = true;
        element( storedNodes, now.get( i ) );
        inCrosstab = false;
      }
    }
    if ( !Objects.equals( text( before, "name" ), text( after, "name" ) ) ) {
      e.setName( text( after, "name" ) );
      changes++;
    }
    changes += Crosstabs.apply( e, before, after, "Element " + id, report, around.peek() );
    clientIds.put( e, id );
  }

  private static JsonNode rest( JsonNode crosstab ) {
    com.fasterxml.jackson.databind.node.ObjectNode n = ( (com.fasterxml.jackson.databind.node.ObjectNode) crosstab ).objectNode();
    crosstab.fields().forEachRemaining( f -> {
      if ( !java.util.Set.of( "crosstab", "query", "name", "children" ).contains( f.getKey() ) ) {
        n.set( f.getKey(), f.getValue() );
      }
    } );
    return n;
  }

  /** The bands that can hold a crosstab: those the report's flow prints, once or repeated. */
  private static final java.util.Set<String> CROSSTAB_BANDS =
    java.util.Set.of( "report-header", "report-footer", "group-header", "group-footer", "itemband", "no-data-band" );
  /** The most crosstabs one save may add. */
  static final int MAX_NEW_CROSSTABS = 20;
  private int newCrosstabs;
  /** Inside a stored crosstab, whose headers and cells are edited though such parts can't be elsewhere. */
  private boolean inCrosstab;

  /**
   * A band's sub-reports. New ones are added: a crosstab (RD-9.1) made here from its definition, a plain banded
   * sub-report (RD-6.1) made with its skeleton. Any stored one may be removed; the others keep their order, and none
   * comes here from another band.
   */
  private void subReports( Map<String, JsonNode> storedNodes, Element e, String id, JsonNode before, JsonNode after ) {
    java.util.List<SubReport> reports = new java.util.ArrayList<>();
    java.util.List<String> kept = new java.util.ArrayList<>();
    for ( JsonNode s : after ) {
      String sid = s.path( "id" ).asText();
      if ( sid.startsWith( NEW ) && Crosstabs.TYPE.equals( s.path( "type" ).asText() ) ) {
        if ( !( e instanceof org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand ) || !CROSSTAB_BANDS.contains( e.getElementTypeName() ) ) {
          throw new Refused( "Element " + id + ": a crosstab goes into a report or group header or footer, the details or the no-data band" );
        }
        if ( !seen.add( sid ) ) {
          throw new Refused( "Element " + sid + " appears twice in the document" );
        }
        if ( ++newCrosstabs > MAX_NEW_CROSSTABS ) {
          throw new Refused( "At most " + MAX_NEW_CROSSTABS + " crosstabs can be added at once" );
        }
        SubReport made = Crosstabs.create( s, "Element " + sid, report, around.peek() );
        clientIds.put( made, sid );
        reports.add( made );
      } else if ( sid.startsWith( NEW ) ) {
        // RD-6.1: a new banded sub-report, made with its skeleton by element()
        if ( !( e instanceof org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand ) ) {
          throw new Refused( "Element " + id + " can't hold banded sub-reports" );
        }
        Element made = element( storedNodes, s );
        if ( !( made instanceof SubReport ) ) {
          throw new Refused( "Element " + sid + " isn't a sub-report" );
        }
        reports.add( (SubReport) made );
      } else {
        kept.add( sid );
      }
    }
    // the stored ones stay in their order; any of them may be removed (RD-6.1), none moved here from elsewhere
    java.util.List<String> had = ids( before );
    int from = 0;
    for ( String k : kept ) {
      int at = had.subList( from, had.size() ).indexOf( k );
      if ( at < 0 ) {
        throw new Refused( "Element " + id + ": moving a sub-report, or putting sub-reports in another order, isn't supported yet" );
      }
      from += at + 1;
    }
    int at = 0;
    for ( JsonNode s : after ) {
      if ( kept.contains( s.path( "id" ).asText() ) ) {
        reports.add( at, (SubReport) element( storedNodes, s ) );
      }
      at++;
    }
    if ( !ids( before ).equals( ids( after ) ) ) {
      newSubReports.put( (org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand) e, reports );
      changes++;
    }
  }

  private void children( Map<String, JsonNode> storedNodes, Element e, String id, JsonNode before, JsonNode after ) {
    java.util.List<Element> kids = new java.util.ArrayList<>();
    for ( JsonNode c : after ) {
      kids.add( element( storedNodes, c ) );
    }
    if ( ids( before ).equals( ids( after ) ) ) {
      return;
    }
    // RD-5.1: a group chain's links change; GroupChains checks the new chain and rebuilds it
    if ( e instanceof org.pentaho.reporting.engine.classic.core.RelationalGroup || e instanceof org.pentaho.reporting.engine.classic.core.SubGroupBody ) {
      return;
    }
    if ( e instanceof org.pentaho.reporting.engine.classic.core.AbstractReportDefinition ) {
      java.util.List<String> b = ids( before );
      java.util.List<String> a = ids( after );
      boolean onlyTheGroup = b.size() == a.size() && b.size() > GroupChains.ROOT_GROUP;
      for ( int i = 0; onlyTheGroup && i < b.size(); i++ ) {
        onlyTheGroup = i == GroupChains.ROOT_GROUP || b.get( i ).equals( a.get( i ) );
      }
      if ( onlyTheGroup ) {
        return;
      }
    }
    if ( !( e instanceof Band ) || e instanceof SubReport ) {
      throw new Refused( "Element " + id + " (" + e.getElementTypeName() + ") has a fixed structure; only bands' contents can change" );
    }
    // a sub-report (an inline one, or a table of contents or index) may stay in its band while the band's other
    // contents change; one new to the band (added, or moved from another band) isn't supported yet
    java.util.List<String> had = ids( before );
    int i = 0;
    for ( JsonNode c : after ) {
      // RD-6.1: a new inline sub-report may be added; an existing one can't move here from elsewhere
      if ( kids.get( i++ ) instanceof SubReport && !had.contains( c.path( "id" ).asText() ) && !c.path( "id" ).asText().startsWith( NEW ) ) {
        throw new Refused( "Element " + id + ": moving a sub-report to another band isn't supported yet" );
      }
    }
    newChildren.put( (Band) e, kids );
    changes++;
  }

  /**
   * RD-6.1: a new sub-report's skeleton laid onto the engine's default parts, in order: each part keeps the
   * skeleton's id, takes its name, attributes and styles, and a band's contents are added as in any band. The default
   * has one group and the details; a skeleton with more (or other parts) is refused: save the new sub-report first.
   */
  private void adopt( Map<String, JsonNode> storedNodes, String owner, java.util.List<Element> parts, JsonNode skeleton ) {
    if ( skeleton.size() != parts.size() ) {
      throw new Refused( "Element " + owner + ": a new sub-report's parts are its bands, one group and the details, in order; "
        + "save it before adding groups" );
    }
    for ( int i = 0; i < parts.size(); i++ ) {
      Element e = parts.get( i );
      JsonNode n = skeleton.get( i );
      String id = n.path( "id" ).asText();
      if ( !id.startsWith( NEW ) || !seen.add( id ) ) {
        throw new Refused( "Element " + id + ": a new sub-report's parts are new too, once each" );
      }
      if ( !e.getElementTypeName().equals( n.path( "type" ).asText() ) ) {
        throw new Refused( "Element " + owner + ": expected its " + e.getElementTypeName() + " where the document has a " + n.path( "type" ).asText()
          + "; save the new sub-report before adding groups" );
      }
      if ( text( n, "name" ) != null ) {
        e.setName( text( n, "name" ) );
      }
      attributes( e, id, EMPTY, n.path( "attributes" ), false );
      styles( e, id, EMPTY, n.path( "styles" ) );
      attributeExpressions( e, id, EMPTY, n.path( "attributeExpressions" ) );
      styleExpressions( e, id, EMPTY, n.path( "styleExpressions" ) );
      if ( e instanceof org.pentaho.reporting.engine.classic.core.RelationalGroup && n.has( "fields" ) ) {
        groupFields( (org.pentaho.reporting.engine.classic.core.RelationalGroup) e, id, EMPTY, n.get( "fields" ) );
      }
      if ( e instanceof Band ) {
        java.util.List<Element> kids = new java.util.ArrayList<>();
        for ( JsonNode c : n.path( "children" ) ) {
          kids.add( element( storedNodes, c ) );
        }
        if ( !kids.isEmpty() ) {
          newChildren.put( (Band) e, kids );
        }
        // banded sub-reports in a new sub-report's bands: new ones only
        java.util.List<SubReport> subs = new java.util.ArrayList<>();
        for ( JsonNode sn : n.path( "subreports" ) ) {
          if ( !sn.path( "id" ).asText().startsWith( NEW ) ) {
            throw new Refused( "Element " + id + ": moving a sub-report to another band isn't supported yet" );
          }
          subs.add( (SubReport) element( storedNodes, sn ) );
        }
        if ( !subs.isEmpty() && e instanceof org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand ) {
          newSubReports.put( (org.pentaho.reporting.engine.classic.core.AbstractRootLevelBand) e, subs );
        }
      } else if ( e instanceof Section ) {
        java.util.List<Element> inner = new java.util.ArrayList<>();
        for ( int k = 0; k < ( (Section) e ).getElementCount(); k++ ) {
          inner.add( ( (Section) e ).getElement( k ) );
        }
        adopt( storedNodes, id, inner, n.path( "children" ) );
      }
      clientIds.put( e, id );
    }
  }

  /** RD-5.1: the fields a group breaks on (the query sorts; the engine only compares). */
  private void groupFields( org.pentaho.reporting.engine.classic.core.RelationalGroup g, String id, JsonNode before, JsonNode after ) {
    if ( after.equals( before ) ) {
      return;
    }
    if ( !after.isArray() || after.size() > GroupChains.MAX_GROUPS ) {
      throw new Refused( "Group " + id + ": its fields are a list of at most " + GroupChains.MAX_GROUPS + " names" );
    }
    java.util.List<String> fields = new java.util.ArrayList<>();
    for ( JsonNode f : after ) {
      String name = f.isTextual() ? f.asText().trim() : "";
      if ( name.isEmpty() || name.length() > 256 ) {
        throw new Refused( "Group " + id + ": a field name is empty or too long" );
      }
      if ( fields.contains( name ) ) {
        throw new Refused( "Group " + id + ": " + name + " is listed twice" );
      }
      fields.add( name );
    }
    g.setFieldsArray( fields.toArray( new String[ 0 ] ) );
    changes++;
  }

  private static java.util.List<String> ids( JsonNode list ) {
    java.util.List<String> out = new java.util.ArrayList<>();
    list.forEach( n -> out.add( n.path( "id" ).asText() ) );
    return out;
  }

  /**
   * Morph (RD-1.6, CWBA-235): an element becomes another basic type in place, as Report Designer's MorphAction does:
   * the attributes (and attribute expressions) the new type doesn't have are removed, the element type is replaced;
   * the document then sets the new type's values. Only between the basic palette types (not bands or sub-reports).
   */
  private void morph( Element e, String id, String from, String to ) {
    if ( !WebEditable.MORPHABLE.contains( from ) || !WebEditable.MORPHABLE.contains( to ) ) {
      throw new Refused( "Element " + id + " can't change from " + from + " to " + to );
    }
    ElementMetaData target;
    try {
      target = ElementTypeRegistry.getInstance().getElementType( to );
      ElementMetaData source = e.getMetaData();
      for ( AttributeMetaData a : source.getAttributeDescriptions() ) {
        if ( target.getAttributeDescription( a.getNameSpace(), a.getName() ) == null ) {
          e.setAttribute( a.getNameSpace(), a.getName(), null );
          e.setAttributeExpression( a.getNameSpace(), a.getName(), null );
        }
      }
      e.setElementType( target.create() );
      // review of #52: a formula kept on what becomes a Resource attribute (a label's text turning into an image's
      // source) would be fetched unchecked
      for ( AttributeMetaData a : target.getAttributeDescriptions() ) {
        if ( ImageValues.fetched( target, a.getNameSpace(), a.getName() ) && e.getAttributeExpression( a.getNameSpace(), a.getName() ) != null ) {
          throw new Refused( "Element " + id + ": its " + a.getName() + " formula would become an image source computed when the report runs; "
            + "remove the formula before changing it to a " + to );
        }
      }
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( "Element " + id + ": " + to + " isn't an element type the engine knows" );
    }
    changes++;
  }

  /** A new element of a palette type (RD-1.3): a band, or an element of that type. */
  private static Element create( String type, String id ) {
    if ( "band".equals( type ) ) {
      return new Band();
    }
    // RD-5.1: a new group and its parts
    switch ( type ) {
      case "relational-group":
        return new org.pentaho.reporting.engine.classic.core.RelationalGroup();
      case "group-header":
        return new org.pentaho.reporting.engine.classic.core.GroupHeader();
      case "group-footer":
        return new org.pentaho.reporting.engine.classic.core.GroupFooter();
      case "sub-group-body":
        return new org.pentaho.reporting.engine.classic.core.SubGroupBody();
      case "group-data-body":
        throw new Refused( "Element " + id + ": a report has one details body; it can't be added" );
      default:
        break;
    }
    if ( type.isBlank() ) {
      throw new Refused( "Element " + id + ": a new element needs a type" );
    }
    if ( "sub-report".equals( type ) ) {
      return new SubReport(); // RD-6.1: its own data comes later; without a data source it uses its parent's
    }
    if ( TocIndex.TYPES.contains( type ) ) {
      return TocIndex.create( type, "Element " + id ); // RD-11.1: with the data the engine fills it from
    }
    if ( !WebEditable.PALETTE.contains( type ) ) {
      // a report, a band of a report... has its place in the report's structure
      throw new Refused( "Element " + id + ": a " + type + " can't be added to a band" );
    }
    try {
      Element e = new Element();
      e.setElementType( ElementTypeRegistry.getInstance().getElementType( type ).create() );
      return e;
    } catch ( Exception ex ) {
      throw new Refused( "Element " + id + ": " + type + " isn't an element type the engine knows" );
    }
  }

  /**
   * @param recheck after a morph (review of #44): every value the element keeps is applied again as if new, through the
   *                converters and {@link ImageValues}, since a value that was harmless as one type's attribute (a label's
   *                text) can mean something else to the new type (an image's source)
   */
  private void attributes( Element e, String id, JsonNode before, JsonNode after, boolean recheck ) {
    ElementMetaData md = e.getMetaData();
    for ( String ns : union( before, after ) ) {
      JsonNode b = before.path( ns );
      JsonNode a = after.path( ns );
      for ( String name : union( b, a ) ) {
        JsonNode bv = b.get( name );
        JsonNode av = a.get( name );
        AttributeMetaData am = md == null ? null : md.getAttributeDescription( ns, name );
        // CWBA-807: a group's fields are its document's "fields" (groupFields); the same list read back as an attribute
        // isn't applied, since a group added in the browser has no such attribute and the next save would clear them
        if ( e instanceof org.pentaho.reporting.engine.classic.core.RelationalGroup && CORE_NS.equals( ns ) && GROUP_FIELDS.equals( name ) ) {
          continue;
        }
        // RD-2.6: page setup, within bounds
        if ( CORE_NS.equals( ns ) && "page-definition".equals( name ) && !same( bv, av ) ) {
          if ( !( e instanceof MasterReport ) || av == null || !av.has( "$page" ) ) {
            throw new Refused( id + ": the page setup is set on the report as one page format" );
          }
          ( (MasterReport) e ).setPageDefinition( ReportSettings.page( av, id + ": page setup" ) );
          changes++;
          continue;
        }
        // RD-10.1: the stylesheet and its file change only as the document's "stylesheet" (StyleSheets checks them)
        if ( CORE_NS.equals( ns ) && StyleSheets.ATTRIBUTES.contains( name ) && !same( bv, av ) ) {
          throw new Refused( id + ": the stylesheet is changed with Styles…" );
        }
        // RD-2.1: raw HTML and script attributes stay as they are (a report from Report Designer keeps its own)
        String restricted = WebEditable.attributeReason( ns, name );
        if ( restricted != null && !same( bv, av ) ) {
          throw new Refused( id + ": " + name + " can't be changed on the web. " + restricted );
        }
        // RD-8.1: a chart's data collectors
        if ( ChartSources.collector( e, ns, name ) ) {
          if ( !same( bv, av ) ) {
            e.setAttribute( ns, name, ChartSources.collector( e.getAttribute( ns, name ), bv, av, id + ": " + name, chartEdits ) );
            changes++;
          }
          continue;
        }
        boolean resource = ImageValues.fetched( md, ns, name );
        if ( same( bv, av ) && !( recheck && av != null && ( av.isTextual() || resource ) ) ) {
          continue;
        }
        // RD-1.7: an embedded image is only ever kept where it is (its bytes aren't in the document)
        if ( av != null && av.has( DocumentReader.EMBEDDED ) ) {
          throw new Refused( id + ": an image embedded in a report can't be copied or moved to another element; add it again from the palette" );
        }
        // RD-1.3: an image (or any other resource) is a web address, a file in the report, or an embedded upload;
        // RD-10.2: an image embedded in the report can be replaced by one of those too
        if ( resource && ( ImageValues.editable( bv ) || ImageValues.embedded( bv ) ) && ImageValues.editable( av ) ) {
          e.setAttribute( ns, name, av == null ? null : ImageValues.toValue( report, av, id + ": " + name ) );
          changes++;
          continue;
        }
        if ( ( bv != null && !bv.isTextual() ) || ( av != null && !av.isTextual() ) ) {
          throw new Refused( id + ": " + name + " can't be edited in the web designer yet" );
        }
        // RD-11.1: a formula the engine runs (a table of contents' titles, an index's entries) is checked as any formula
        if ( av != null && am != null && "Formula".equalsIgnoreCase( am.getValueRole() ) ) {
          String why = DesignerFormulas.problem( av.asText() );
          if ( why != null ) {
            throw new Refused( id + ": " + name + ": " + why );
          }
        }
        Class<?> type = String.class;
        if ( am != null && am.getTargetType() != null ) {
          type = am.getTargetType();
        } else if ( DESIGNER_NS.equals( ns ) && HIDE_IN_DESIGNER.equals( name ) ) {
          type = Boolean.class; // Report Designer reads it as a Boolean (ModelUtility.isHideInLayoutGui)
        }
        Object value = av == null ? null : convert( av.asText(), type, id + ": " + name );
        if ( value instanceof String[] && TocIndex.TYPES.contains( e.getElementTypeName() ) ) {
          value = TocIndex.fields( (String[]) value, id + ": " + name ); // RD-11.1: a table of contents' levels
        }
        e.setAttribute( ns, name, value );
        changes++;
      }
    }
  }

  private static final String CORE_NS = "http://reporting.pentaho.org/namespaces/engine/attributes/core";
  private static final String GROUP_FIELDS = "group-fields";

  /**
   * HTML rich text (rich-text-type text/html): its links reach the HTML output, so they are checked like link targets
   * whenever the text or the rich text type changes (review of #49).
   */
  private static void richText( String id, String type, JsonNode before, JsonNode after, JsonNode expressions ) {
    JsonNode a = after.path( CORE_NS );
    if ( !"text/html".equalsIgnoreCase( a.path( "rich-text-type" ).asText( "" ).trim() ) ) {
      return;
    }
    JsonNode b = before.path( CORE_NS );
    boolean typeChanged = !same( b.get( "rich-text-type" ), a.get( "rich-text-type" ) );
    // RD-2.3: HTML whose text comes from data or a formula reaches the output unchecked (its links included), so the
    // web designer sets HTML rich text only on labels, whose fixed text is checked here
    if ( typeChanged && !"label".equals( type ) ) {
      throw new Refused( id + ": HTML rich text can only be set on a label from the web; a " + type
        + "'s text comes from the report's data, and links in it can't be checked" );
    }
    JsonNode ex = expressions.path( CORE_NS );
    if ( typeChanged && ( ex.has( "value" ) || ex.has( "null-value" ) ) ) {
      throw new Refused( id + ": HTML rich text can't be set on an element whose text is computed by a formula" );
    }
    for ( String name : new String[] { "value", "null-value" } ) {
      JsonNode v = a.get( name );
      if ( v != null && v.isTextual() && ( typeChanged || !same( b.get( name ), v ) ) ) {
        String why = LinkTargets.richTextReason( v.asText() );
        if ( why != null ) {
          throw new Refused( id + ": " + why );
        }
      }
    }
  }

  private void styles( Element e, String id, JsonNode before, JsonNode after ) {
    for ( String name : union( before, after ) ) {
      JsonNode bv = before.get( name );
      JsonNode av = after.get( name );
      if ( same( bv, av ) ) {
        continue;
      }
      StyleKey key = StyleKey.getStyleKey( name );
      if ( key == null ) {
        throw new Refused( id + ": " + name + " isn't a style the engine knows" );
      }
      if ( ( bv != null && !bv.isTextual() ) || ( av != null && !av.isTextual() ) ) {
        throw new Refused( id + ": the style " + name + " can't be edited in the web designer yet" );
      }
      // review of #49: the engine writes a link into the HTML output as it is
      if ( av != null && LinkTargets.KEYS.contains( name ) ) {
        String why = LinkTargets.reason( av.asText() );
        if ( why != null ) {
          throw new Refused( id + ": " + why );
        }
      }
      e.getStyle().setStyleProperty( key, av == null ? null : convert( av.asText(), key.getValueType(), id + ": " + name ) );
      changes++;
    }
    keepPieColors( e );
  }

  /**
   * RD-8.3: the engine reads a sparkline's low and medium colours back from a report file only when the file also has a
   * last colour (SparklineStylesReadHandler). A pie doesn't draw that one, so it gets one to keep the others.
   */
  private static void keepPieColors( Element e ) {
    if ( e.getElementType() instanceof PieSparklineType && e.getStyle().getStyleProperty( SparklineStyleKeys.LAST_COLOR ) == null ) {
      Object low = e.getStyle().getStyleProperty( SparklineStyleKeys.LOW_COLOR );
      Object color = low != null ? low : e.getStyle().getStyleProperty( SparklineStyleKeys.MEDIUM_COLOR );
      if ( color != null ) {
        e.getStyle().setStyleProperty( SparklineStyleKeys.LAST_COLOR, color );
      }
    }
  }

  private void attributeExpressions( Element e, String id, JsonNode before, JsonNode after ) {
    for ( String ns : union( before, after ) ) {
      JsonNode b = before.path( ns );
      JsonNode a = after.path( ns );
      for ( String name : union( b, a ) ) {
        if ( same( b.get( name ), a.get( name ) ) ) {
          continue;
        }
        // RD-8.1: the chart itself
        if ( ChartSources.chart( e, ns, name ) ) {
          e.setAttributeExpression( ns, name, ChartSources.chart( e.getAttributeExpression( ns, name ), b.get( name ), a.get( name ), id + ": chart", chartEdits ) );
          changes++;
          continue;
        }
        if ( a.get( name ) != null ) {
          attributeExpressionAllowed( e, id, ns, name );
        }
        e.setAttributeExpression( ns, name, a.get( name ) == null ? null : expression( a.get( name ), id + ": " + name ) );
        changes++;
      }
    }
  }

  /**
   * The report's functions (RD-5.2, CWBA-255): the document's list as it should be, in order. A function the report
   * already has carries its id (its place in the stored list, {@link DocumentReader}); one without is new. One left out
   * is removed. An unchanged function stays exactly as stored, whatever it holds; a changed one may be renamed and
   * have its text values (and lists of text) changed, but not its type, nor values the web can't express. New ones are
   * built through the expression registry with the same refusals as any expression (RD-2.5). Names are unique.
   */
  /** The most report functions one save may add (review of #54). */
  static final int MAX_NEW_FUNCTIONS = 50;
  /** The most functions a report may have after a save. */
  static final int MAX_FUNCTIONS = 1000;

  private void reportFunctions( org.pentaho.reporting.engine.classic.core.AbstractReportDefinition report, String id, JsonNode before, JsonNode after ) {
    if ( !after.isArray() || same( before, after ) ) {
      return;
    }
    if ( after.size() > MAX_FUNCTIONS ) {
      throw new Refused( id + ": a report can have at most " + MAX_FUNCTIONS + " functions" );
    }
    org.pentaho.reporting.engine.classic.core.function.ExpressionCollection stored = report.getExpressions();
    Map<String, Integer> storedIds = new HashMap<>();
    for ( int i = 0; i < before.size(); i++ ) {
      storedIds.put( before.get( i ).path( "id" ).asText( "f" + i ), i );
    }
    java.util.Set<String> names = new java.util.HashSet<>();
    java.util.Set<Integer> used = new java.util.HashSet<>();
    java.util.List<Expression> list = new java.util.ArrayList<>();
    int added = 0;
    for ( JsonNode n : after ) {
      String name = n.path( "name" ).asText( "" ).trim();
      Integer at = n.hasNonNull( "id" ) ? storedIds.get( n.get( "id" ).asText() ) : null;
      if ( n.hasNonNull( "id" ) && !n.get( "id" ).asText().startsWith( NEW ) && at == null ) {
        throw new Refused( id + ": the function " + n.get( "id" ).asText() + " isn't in the stored report; reopen the report" );
      }
      if ( at != null && !used.add( at ) ) {
        throw new Refused( id + ": the function " + n.get( "id" ).asText() + " appears twice" );
      }
      if ( !name.isEmpty() && !names.add( name ) ) {
        throw new Refused( id + ": two functions are named " + name + "; give each a name of its own" );
      }
      if ( at == null || !name.equals( before.get( at ).path( "name" ).asText( "" ).trim() ) ) {
        SystemValues.free( name, id + ": a function" );
      }
      if ( at == null ) {
        if ( name.isEmpty() ) {
          throw new Refused( id + ": a new report function needs a name" );
        }
        if ( ++added > MAX_NEW_FUNCTIONS ) {
          throw new Refused( id + ": at most " + MAX_NEW_FUNCTIONS + " report functions can be added at once" );
        }
        list.add( expression( n, id + ": function " + name ) );
        continue;
      }
      JsonNode was = before.get( at );
      Expression x = stored.getExpression( at );
      if ( !same( was, n ) ) {
        editFunction( x, id + ": function " + ( name.isEmpty() ? n.get( "id" ).asText() : name ), was, n );
      }
      list.add( x );
    }
    org.pentaho.reporting.engine.classic.core.function.ExpressionCollection next = new org.pentaho.reporting.engine.classic.core.function.ExpressionCollection();
    for ( Expression x : list ) {
      next.add( x );
    }
    report.setExpressions( next );
    changes++;
  }

  /** RD-8.1: how a chart's expressions are made and edited. */
  private final ChartSources.Edits chartEdits = new ChartSources.Edits() {
    @Override
    public Expression create( JsonNode type, String where ) {
      // only the type: the values follow as edits, which also take lists
      return expression( com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put( "class", type.path( "class" ).asText() ), where );
    }

    @Override
    public void change( Expression x, String where, JsonNode was, JsonNode now ) {
      editValues( x, where, was, now );
    }
  };

  /** RD-5.2: an existing function's name and the values that changed. */
  private void editFunction( Expression x, String where, JsonNode was, JsonNode now ) {
    if ( !was.path( "class" ).asText().equals( now.path( "class" ).asText() ) ) {
      throw new Refused( where + ": a function can't change its type; add a new one instead" );
    }
    String why = DesignerMetadata.restriction( x.getClass().getName() );
    if ( why != null ) {
      throw new Refused( where + " can't be edited on the web: " + why );
    }
    if ( !same( was.path( "name" ), now.path( "name" ) ) ) {
      String name = now.path( "name" ).asText( "" ).trim();
      x.setName( name.isEmpty() ? null : name );
    }
    editValues( x, where, was, now );
  }

  /** The property values of an expression that differ between two documents, with {@link ExpressionRules}. */
  private void editValues( Expression x, String where, JsonNode was, JsonNode now ) {
    org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData meta;
    try {
      meta = org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry.getInstance().getExpressionMetaData( x.getClass().getName() );
    } catch ( Exception e ) {
      meta = null;
    }
    JsonNode b = was.path( "properties" );
    JsonNode a = now.path( "properties" );
    try {
      BeanUtility bean = new BeanUtility( x );
      for ( String p : union( b, a ) ) {
        if ( same( b.get( p ), a.get( p ) ) ) {
          continue;
        }
        if ( DocumentReader.OPAQUE.equals( p ) || "name".equals( p ) || "class".equals( p ) ) {
          throw new Refused( where + ": its values can't be edited on the web; edit it in Report Designer" );
        }
        // RD-8.4: a chart's properties worked out by formulas
        if ( ChartSources.FORMULAS.equals( p ) && x instanceof org.pentaho.plugin.jfreereport.reportcharts.ChartExpression ) {
          ChartSources.formulas( x, b.get( p ), a.get( p ), where );
          continue;
        }
        JsonNode v = a.get( p );
        java.beans.PropertyDescriptor pd = null;
        for ( java.beans.PropertyDescriptor d : bean.getPropertyInfos() ) {
          if ( d.getName().equals( p ) && d.getWriteMethod() != null ) {
            pd = d;
          }
        }
        if ( pd == null ) {
          throw new Refused( where + " has no property " + p );
        }
        Class<?> type = pd.getPropertyType();
        if ( v == null || v.isNull() ) {
          if ( type.isPrimitive() ) {
            throw new Refused( where + ": " + p + " needs a value" );
          }
          bean.setProperty( p, null );
        } else if ( v.isTextual() ) {
          ExpressionRules.check( report, meta, p, v.asText(), where );
          if ( type == Boolean.class || type == boolean.class ) {
            convert( v.asText(), Boolean.class, where + ": " + p );
          }
          bean.setPropertyAsString( p, v.asText() );
        } else if ( v.has( "$array" ) && type.isArray() && type.getComponentType() == String.class ) {
          java.util.List<String> items = new java.util.ArrayList<>();
          for ( JsonNode i : v.get( "$array" ) ) {
            if ( !i.isTextual() ) {
              throw new Refused( where + ": " + p + " is a list of text" );
            }
            items.add( i.asText() );
          }
          bean.setProperty( p, items.toArray( new String[ 0 ] ) );
        } else {
          throw new Refused( where + ": its " + p + " can't be edited on the web yet; edit it in Report Designer" );
        }
      }
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( where + ": " + ex.getMessage() );
    }
  }

  /**
   * Attributes a formula may not compute from the web (RD-2.3): html outside its allow-list (raw markup), the rich text
   * type (it could switch text to HTML when the report runs), and the text of an HTML element (links from data).
   */
  private static void attributeExpressionAllowed( Element e, String id, String ns, String name ) {
    // review of #52: a Resource attribute (an image's source...) is fetched by the server when the report runs; a value
    // computed then can't go through ImageValues, so formulas on them wait for a fetch-time check (RD-7.1)
    if ( ImageValues.fetched( e.getMetaData(), ns, name ) ) {
      throw new Refused( id + ": a formula can't compute " + name + ": the server fetches it when the report runs, and an address "
        + "computed then can't be checked; set a fixed image (web address or upload) instead" );
    }
    String restricted = WebEditable.attributeReason( ns, name );
    if ( restricted != null ) {
      throw new Refused( id + ": a formula can't compute " + name + ". " + restricted );
    }
    if ( CORE_NS.equals( ns ) && "rich-text-type".equals( name ) ) {
      throw new Refused( id + ": a formula can't switch the rich text type; it could turn text from data into HTML" );
    }
    Object richType = e.getAttribute( CORE_NS, "rich-text-type" );
    if ( CORE_NS.equals( ns ) && ( "value".equals( name ) || "null-value".equals( name ) ) && "text/html".equals( richType ) ) {
      throw new Refused( id + ": a formula can't compute the text of an HTML element; links in it couldn't be checked" );
    }
  }

  private void styleExpressions( Element e, String id, JsonNode before, JsonNode after ) {
    for ( String name : union( before, after ) ) {
      if ( same( before.get( name ), after.get( name ) ) ) {
        continue;
      }
      StyleKey key = StyleKey.getStyleKey( name );
      if ( key == null ) {
        throw new Refused( id + ": " + name + " isn't a style the engine knows" );
      }
      // RD-2.3: a link computed when the report runs must start with fixed text that decides its kind
      if ( after.get( name ) != null && LinkTargets.KEYS.contains( name ) ) {
        String why = LinkTargets.formulaReason( after.get( name ).path( "properties" ).path( "formula" ).asText( null ) );
        if ( why != null ) {
          throw new Refused( id + ": " + why );
        }
      }
      e.setStyleExpression( key, after.get( name ) == null ? null : expression( after.get( name ), id + ": " + name ) );
      changes++;
    }
  }

  /**
   * An expression from its JSON (class and properties as strings). A save is author input, so the class is never
   * loaded by name (review of #34): only expression types the engine's ExpressionRegistry lists are built, through the
   * registry, and not the restricted ones (scripts, PDI) or hidden ones. Nothing else is loaded or initialised.
   */
  private Expression expression( JsonNode n, String where ) {
    String cls = n.path( "class" ).asText();
    if ( DesignerMetadata.restriction( cls ) != null ) {
      throw new Refused( where + ": " + DesignerMetadata.restriction( cls ) );
    }
    org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry registry =
      org.pentaho.reporting.engine.classic.core.metadata.ExpressionRegistry.getInstance();
    if ( cls.isBlank() || !registry.isExpressionRegistered( cls ) ) {
      throw new Refused( where + ": " + ( cls.isBlank() ? "an expression needs a type" : cls + " isn't an expression type the engine offers" ) );
    }
    Object o;
    final org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData meta;
    try {
      org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData md = registry.getExpressionMetaData( cls );
      if ( md.isHidden() ) {
        throw new Refused( where + ": " + cls + " isn't offered in the designer" );
      }
      meta = md;
      o = md.create();
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( where + ": the expression type " + cls + " isn't available" );
    }
    if ( !( o instanceof Expression ) ) {
      throw new Refused( where + ": " + cls + " isn't an expression" );
    }
    Expression x = (Expression) o;
    if ( n.hasNonNull( "name" ) ) {
      x.setName( n.get( "name" ).asText() );
    }
    try {
      BeanUtility b = new BeanUtility( x );
      for ( Iterator<Map.Entry<String, JsonNode>> it = n.path( "properties" ).fields(); it.hasNext(); ) {
        Map.Entry<String, JsonNode> p = it.next();
        if ( !p.getValue().isTextual() ) {
          throw new Refused( where + ": the property " + p.getKey() + " can't be edited in the web designer yet" );
        }
        // RD-2.2 and CWBA-263: formulas, scripts and images have rules of their own
        ExpressionRules.check( report, meta, p.getKey(), p.getValue().asText(), where );
        b.setPropertyAsString( p.getKey(), p.getValue().asText() );
      }
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( where + ": " + ex.getMessage() );
    }
    return x;
  }

  static Object convert( String value, Class<?> type, String where ) {
    if ( type == String.class || type == Object.class ) {
      return value;
    }
    // RD-2.1: the engine's converter reads anything but "true" as false; a value that is neither is a mistake
    if ( type == Boolean.class && !"true".equalsIgnoreCase( value.trim() ) && !"false".equalsIgnoreCase( value.trim() ) ) {
      throw new Refused( where + ": '" + value + "' isn't true or false" );
    }
    try {
      return ConverterRegistry.toPropertyValue( value, type );
    } catch ( Exception ex ) {
      throw new Refused( where + ": '" + value + "' isn't a valid " + type.getSimpleName() );
    }
  }

  static java.util.Set<String> union( JsonNode a, JsonNode b ) {
    java.util.Set<String> s = new java.util.LinkedHashSet<>();
    a.fieldNames().forEachRemaining( s::add );
    b.fieldNames().forEachRemaining( s::add );
    return s;
  }

  /**
   * Whether two document values are the same. Numbers compare by value: a browser's JSON writes 612.0 as 612, and a
   * value that only lost its ".0" on the way is not an edit (found by the live check on :8090).
   */
  static boolean same( JsonNode a, JsonNode b ) {
    if ( a == null || b == null ) {
      return a == b;
    }
    return a.equals( ( x, y ) -> {
      if ( x.isNumber() && y.isNumber() ) {
        return Double.compare( x.asDouble(), y.asDouble() );
      }
      return x.equals( y ) ? 0 : 1;
    }, b );
  }

  private static String text( JsonNode n, String field ) {
    return n.hasNonNull( field ) ? n.get( field ).asText() : null;
  }
}
