/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.PageDefinition;
import org.pentaho.reporting.engine.classic.core.SimplePageDefinition;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.docbundle.DocumentMetaData;
import org.pentaho.reporting.libraries.docbundle.MemoryDocumentBundle;
import org.pentaho.reporting.libraries.docbundle.ODFMetaAttributeNames;
import org.pentaho.reporting.libraries.docbundle.WriteableDocumentBundle;

import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.util.Locale;
import java.util.Set;

/**
 * The report's own settings (RD-2.6, CWBA-244), as Report Designer keeps them: the title, author, description,
 * subject and keywords in the bundle's metadata (Dublin Core, as its Report Properties dialog), the HTML and CSV
 * encodings in the report's configuration, and the page setup (the page definition). Every value is checked: text
 * lengths, encodings from a list, and page sizes and margins within bounds (review of the RD-2 epic).
 */
public final class ReportSettings {
  private static final JsonNodeFactory F = JsonNodeFactory.instance;
  static final String HTML_ENCODING = "org.pentaho.reporting.engine.classic.core.modules.output.table.html.Encoding";
  static final String CSV_ENCODING = "org.pentaho.reporting.engine.classic.core.modules.output.table.csv.Encoding";
  static final Set<String> ENCODINGS = Set.of( "UTF-8", "UTF-16", "ISO-8859-1", "ISO-8859-15", "windows-1250", "windows-1251", "windows-1252",
    "US-ASCII", "Shift_JIS", "EUC-JP", "GB2312", "GBK", "Big5", "EUC-KR" );
  /** Text lengths: title, author, subject and keywords; description. */
  static final int MAX_SHORT = 500;
  static final int MAX_LONG = 10_000;
  /** Page bounds in points: 1 inch to 200 inches a side; a printable area of at least half an inch. */
  static final double MIN_SIDE = 72;
  static final double MAX_SIDE = 14_400;
  static final double MIN_AREA = 36;

  private static final String[][] META = {
    { "title", ODFMetaAttributeNames.DublinCore.NAMESPACE, ODFMetaAttributeNames.DublinCore.TITLE },
    { "author", ODFMetaAttributeNames.DublinCore.NAMESPACE, ODFMetaAttributeNames.DublinCore.CREATOR },
    { "description", ODFMetaAttributeNames.DublinCore.NAMESPACE, ODFMetaAttributeNames.DublinCore.DESCRIPTION },
    { "subject", ODFMetaAttributeNames.DublinCore.NAMESPACE, ODFMetaAttributeNames.DublinCore.SUBJECT },
    { "keywords", ODFMetaAttributeNames.Meta.NAMESPACE, ODFMetaAttributeNames.Meta.KEYWORDS } };

  private ReportSettings() {
  }

  /** The settings as the document gives them ("properties"). */
  static ObjectNode read( MasterReport report ) {
    ObjectNode n = F.objectNode();
    DocumentBundle b = report.getBundle();
    DocumentMetaData md = b == null ? null : b.getMetaData();
    for ( String[] m : META ) {
      Object v = md == null ? null : md.getBundleAttribute( m[ 1 ], m[ 2 ] );
      if ( v != null ) {
        n.put( m[ 0 ], String.valueOf( v ) );
      }
    }
    String html = report.getReportConfiguration().getConfigProperty( HTML_ENCODING );
    String csv = report.getReportConfiguration().getConfigProperty( CSV_ENCODING );
    if ( html != null ) {
      n.put( "htmlEncoding", html );
    }
    if ( csv != null ) {
      n.put( "csvEncoding", csv );
    }
    return n;
  }

  /** Applies changed settings; returns how many changed. */
  static int apply( MasterReport report, JsonNode before, JsonNode after ) {
    int changes = 0;
    WriteableDocumentBundle w = null;
    for ( String[] m : META ) {
      JsonNode a = after.get( m[ 0 ] );
      if ( DocumentApplier.same( before.get( m[ 0 ] ), a ) ) {
        continue;
      }
      String v = a == null || a.isNull() ? null : a.asText();
      int max = "description".equals( m[ 0 ] ) ? MAX_LONG : MAX_SHORT;
      if ( v != null && v.length() > max ) {
        throw new DocumentApplier.Refused( "The report's " + m[ 0 ] + " is at most " + max + " characters" );
      }
      if ( w == null ) {
        w = writeable( report );
      }
      w.getWriteableDocumentMetaData().setBundleAttribute( m[ 1 ], m[ 2 ], v == null || v.isEmpty() ? null : v );
      changes++;
    }
    for ( String[] k : new String[][] { { "htmlEncoding", HTML_ENCODING }, { "csvEncoding", CSV_ENCODING } } ) {
      JsonNode a = after.get( k[ 0 ] );
      if ( DocumentApplier.same( before.get( k[ 0 ] ), a ) ) {
        continue;
      }
      String v = a == null || a.isNull() || a.asText().isEmpty() ? null : a.asText();
      if ( v != null && !ENCODINGS.contains( v ) ) {
        throw new DocumentApplier.Refused( "The encoding " + v + " isn't one the web designer offers" );
      }
      report.getReportConfiguration().setConfigProperty( k[ 1 ], v );
      changes++;
    }
    return changes;
  }

  /** The report's bundle, copied into a writeable one when it was read from a file. */
  static WriteableDocumentBundle writeable( MasterReport report ) {
    DocumentBundle b = report.getBundle();
    if ( b instanceof WriteableDocumentBundle ) {
      return (WriteableDocumentBundle) b;
    }
    MemoryDocumentBundle m = new MemoryDocumentBundle( report.getContentBase() == null ? null : report.getContentBase().getParent() );
    if ( b != null ) {
      try {
        BundleUtilities.copyInto( m, b );
      } catch ( Exception e ) {
        throw new DocumentApplier.Refused( "The report's properties can't be changed: its file couldn't be copied" );
      }
    }
    report.setBundle( m );
    return m;
  }

  /**
   * A page definition from the document's {"$page": {pages: [{width, height, imageableX, imageableY, imageableWidth,
   * imageableHeight, orientation}]}}: one page format, within bounds (paper 1 to 200 inches a side, margins not
   * negative, a printable area of at least half an inch inside the paper).
   */
  static PageDefinition page( JsonNode n, String where ) {
    JsonNode pages = n.path( "$page" ).path( "pages" );
    if ( !pages.isArray() || pages.size() != 1 ) {
      throw new DocumentApplier.Refused( where + ": the web designer sets one page format; edit multi-page setups in Report Designer" );
    }
    JsonNode p = pages.get( 0 );
    double w = num( p, "width", where );
    double h = num( p, "height", where );
    double x = num( p, "imageableX", where );
    double y = num( p, "imageableY", where );
    double iw = num( p, "imageableWidth", where );
    double ih = num( p, "imageableHeight", where );
    if ( w < MIN_SIDE || h < MIN_SIDE || w > MAX_SIDE || h > MAX_SIDE ) {
      throw new DocumentApplier.Refused( where + ": the paper is 1 to 200 inches (72 to 14400 points) a side" );
    }
    if ( x < 0 || y < 0 || iw < MIN_AREA || ih < MIN_AREA || x + iw > w + 0.01 || y + ih > h + 0.01 ) {
      throw new DocumentApplier.Refused( where + ": the margins must not be negative and leave at least half an inch to print on" );
    }
    Paper paper = new Paper();
    paper.setSize( w, h );
    paper.setImageableArea( x, y, iw, ih );
    PageFormat f = new PageFormat();
    f.setPaper( paper );
    String o = p.path( "orientation" ).asText( "portrait" ).toLowerCase( Locale.ROOT );
    f.setOrientation( "landscape".equals( o ) ? PageFormat.LANDSCAPE : "reverse-landscape".equals( o ) ? PageFormat.REVERSE_LANDSCAPE : PageFormat.PORTRAIT );
    return new SimplePageDefinition( f );
  }

  private static double num( JsonNode p, String k, String where ) {
    JsonNode v = p.get( k );
    if ( v == null || !( v.isNumber() || v.isTextual() ) ) {
      throw new DocumentApplier.Refused( where + ": the page's " + k + " is missing" );
    }
    double d;
    try {
      d = v.isNumber() ? v.asDouble() : Double.parseDouble( v.asText() );
    } catch ( NumberFormatException e ) {
      throw new DocumentApplier.Refused( where + ": the page's " + k + " isn't a number" );
    }
    if ( !Double.isFinite( d ) ) {
      throw new DocumentApplier.Refused( where + ": the page's " + k + " isn't a number" );
    }
    return d;
  }
}
