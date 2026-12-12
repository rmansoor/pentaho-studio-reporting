/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Hitachi Vantara, LLC : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2029-07-20
 ******************************************************************************/
package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.GroupBody;
import org.pentaho.reporting.engine.classic.core.GroupDataBody;
import org.pentaho.reporting.engine.classic.core.GroupFooter;
import org.pentaho.reporting.engine.classic.core.GroupHeader;
import org.pentaho.reporting.engine.classic.core.RelationalGroup;
import org.pentaho.reporting.engine.classic.core.SubGroupBody;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * RD-5.1 (CWBA-254): a report's relational groups added, removed, reordered or nested. In the engine they are a chain
 * (the report's root group, its sub-group body holding the next group, and so on down to the details, the group data
 * body); the document gives the chain as it should be, and it is rebuilt from the innermost group outwards with the
 * groups, headers and footers the document names (existing or new), the report's own details kept. A removed group's
 * header and footer go with it, as in Report Designer. Crosstabs aren't regrouped here.
 */
final class GroupChains {
  /** More nesting than anyone designs; it bounds the work a document can ask for. */
  static final int MAX_GROUPS = 64;
  static final int ROOT_GROUP = 2; // a report definition's children: page header, report header, root group, ...

  private GroupChains() {
  }

  /** A report definition's chain: its groups' ids (group, header, footer), outermost first, and the details' id. */
  static final class Chain {
    final List<String[]> groups = new ArrayList<>();
    String details;
    /** False when the root is a crosstab (or anything but relational groups down to the details). */
    boolean relational = true;
    final List<String> signature = new ArrayList<>();
  }

  /** Rebuilds the chain of each report definition whose groups the document changes; returns how many changed. */
  static int apply( JsonNode edited, Map<String, JsonNode> storedNodes, Map<String, Element> elements ) {
    List<JsonNode> reports = new ArrayList<>();
    definitions( edited, reports );
    int changes = 0;
    for ( JsonNode r : reports ) {
      String id = r.path( "id" ).asText();
      JsonNode stored = storedNodes.get( id );
      if ( stored == null ) {
        continue; // the applier refuses unknown reports before this
      }
      Chain before = chain( stored, false );
      Chain after = chain( r, true );
      if ( before.signature.equals( after.signature ) ) {
        continue;
      }
      if ( !before.relational || !after.relational ) {
        throw new DocumentApplier.Refused( "Element " + id + ": a crosstab's groups can't be changed on the web yet; edit them in Report Designer" );
      }
      if ( !before.details.equals( after.details ) ) {
        throw new DocumentApplier.Refused( "Element " + id + ": the report's details (its group data body) stay inside the innermost group" );
      }
      Element report = elements.get( id );
      if ( !( report instanceof AbstractReportDefinition ) ) {
        throw new DocumentApplier.Refused( "Element " + id + " isn't a report" );
      }
      GroupBody body = as( elements, after.details, GroupDataBody.class );
      RelationalGroup g = null;
      for ( int i = after.groups.size() - 1; i >= 0; i-- ) {
        String[] ids = after.groups.get( i );
        g = as( elements, ids[ 0 ], RelationalGroup.class );
        g.setHeader( as( elements, ids[ 1 ], GroupHeader.class ) );
        g.setFooter( as( elements, ids[ 2 ], GroupFooter.class ) );
        g.setBody( body );
        if ( i > 0 ) {
          SubGroupBody sub = new SubGroupBody();
          sub.setGroup( g );
          body = sub;
        }
      }
      ( (AbstractReportDefinition) report ).setRootGroup( g );
      changes++;
    }
    return changes;
  }

  private static void definitions( JsonNode n, List<JsonNode> out ) {
    String type = n.path( "type" ).asText();
    if ( "master-report".equals( type ) || "sub-report".equals( type ) ) {
      out.add( n );
    }
    n.path( "children" ).forEach( c -> definitions( c, out ) );
    n.path( "subreports" ).forEach( c -> definitions( c, out ) );
  }

  /** The chain a report definition's document gives; {@code strict}: shapes the engine can't hold are refused. */
  static Chain chain( JsonNode report, boolean strict ) {
    Chain c = new Chain();
    JsonNode kids = report.path( "children" );
    String rid = report.path( "id" ).asText();
    if ( kids.size() != 6 ) {
      if ( strict ) {
        throw new DocumentApplier.Refused( "Element " + rid + ": a report has a page header, report header, group, report footer, page footer and watermark" );
      }
      c.relational = false;
      kids.forEach( k -> c.signature.add( k.path( "id" ).asText() ) );
      return c;
    }
    JsonNode g = kids.get( ROOT_GROUP );
    while ( true ) {
      String gid = g.path( "id" ).asText();
      if ( !"relational-group".equals( g.path( "type" ).asText() ) ) {
        c.relational = false;
        c.signature.add( gid );
        return c;
      }
      if ( c.groups.size() == MAX_GROUPS ) {
        throw new DocumentApplier.Refused( "Element " + rid + ": a report can nest at most " + MAX_GROUPS + " groups" );
      }
      JsonNode k = g.path( "children" );
      if ( k.size() != 3 || !"group-header".equals( k.get( 0 ).path( "type" ).asText() )
        || !"group-footer".equals( k.get( 2 ).path( "type" ).asText() ) ) {
        throw new DocumentApplier.Refused( "Group " + gid + " needs a header, a body and a footer, in that order" );
      }
      String[] ids = { gid, k.get( 0 ).path( "id" ).asText(), k.get( 2 ).path( "id" ).asText() };
      c.groups.add( ids );
      c.signature.add( String.join( "/", ids ) );
      JsonNode body = k.get( 1 );
      String type = body.path( "type" ).asText();
      if ( "sub-group-body".equals( type ) ) {
        if ( body.path( "children" ).size() != 1 ) {
          throw new DocumentApplier.Refused( "Group " + gid + ": a nested group's body holds exactly one group" );
        }
        g = body.path( "children" ).get( 0 );
      } else if ( "group-data-body".equals( type ) ) {
        c.details = body.path( "id" ).asText();
        c.signature.add( c.details );
        return c;
      } else {
        throw new DocumentApplier.Refused( "Group " + gid + ": its body is a nested group or the details, not a " + type );
      }
    }
  }

  private static <T> T as( Map<String, Element> elements, String id, Class<T> type ) {
    Element e = elements.get( id );
    if ( !type.isInstance( e ) ) {
      throw new DocumentApplier.Refused( "Element " + id + " isn't a " + type.getSimpleName() + " where the groups need one" );
    }
    return type.cast( e );
  }
}
