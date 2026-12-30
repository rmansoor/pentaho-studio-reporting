/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.ResourceBundleFactory;
import org.pentaho.reporting.engine.classic.core.filter.types.ElementTypeUtils;
import org.pentaho.reporting.engine.classic.core.function.ExpressionRuntime;
import org.pentaho.reporting.engine.classic.core.imagemap.ImageMap;
import org.pentaho.reporting.engine.classic.core.style.StyleSheet;
import org.pentaho.reporting.engine.classic.core.util.ReportDrawable;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.BarcodeDrawable;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.BarcodeWrapper;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.SimpleBarcodesAttributeNames;
import org.pentaho.reporting.engine.classic.extensions.modules.sbarcodes.SimpleBarcodesType;
import org.pentaho.reporting.libraries.base.config.Configuration;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Barcodes in a preview (RD-8.3, CWBA-265). A barcode's value is only known when the report runs (a field, a formula),
 * and the engine leaves one it can't make out of the page, or draws a part of it, without a
 * word. A preview shows a message in the barcode's place instead, and names it in the notes; everything else
 * in the report shows as usual. Only the preview's own copy of the report is changed.
 */
final class PreviewBarcodes {
  private static final Log LOG = LogFactory.getLog( PreviewBarcodes.class );
  /** The most barcodes (elements, not rows) the notes name, and the values they show of each. */
  static final int MAX_NAMED = 10;
  static final int MAX_VALUES = 3;
  private static final int MAX_TEXT = 40;

  /** The values shown of one element, and whether there were others. */
  private static final class Bad {
    final Set<String> values = new LinkedHashSet<>();
    boolean more;
  }

  private final Map<String, Bad> bad = new LinkedHashMap<>();
  private boolean others;
  private boolean incomplete;

  private PreviewBarcodes() {
  }

  /** Whether an attribute is a barcode's type. */
  static boolean type( String namespace, String name ) {
    return SimpleBarcodesAttributeNames.NAMESPACE.equals( namespace ) && SimpleBarcodesAttributeNames.TYPE_ATTRIBUTE.equals( name );
  }

  static PreviewBarcodes watch( MasterReport report ) {
    PreviewBarcodes all = new PreviewBarcodes();
    List<Element> found = new ArrayList<>();
    PreviewRules.walk( report, e -> {
      if ( e.getElementType() instanceof SimpleBarcodesType ) {
        found.add( e );
      }
    } );
    found.forEach( e -> e.setElementType( new Checked( all ) ) );
    return all;
  }

  List<String> notes() {
    List<String> out = new ArrayList<>();
    bad.forEach( ( what, b ) -> out.add( what + ": " + String.join( ", ", b.values ) + ( b.more ? " and other values" : "" ) ) );
    if ( others ) {
      out.add( "Other barcodes in this report have values that aren't valid either" );
    }
    if ( incomplete ) {
      out.add( "This server lacks a part of its barcode library (avalon-framework), so some barcode types can't be drawn, and running the report fails" );
    }
    return out;
  }

  private String report( ReportElement e, String type, Object value ) {
    String name = e.getName() == null || e.getName().isBlank() || e.getName().startsWith( "anonymous" ) ? "A barcode" : "The barcode " + e.getName();
    String shown = quoted( value );
    String what = type == null ? name + " has no barcode type, so it isn't drawn when the report runs" : name + " has values that aren't valid for its type, " + type + hint( type )
      + ". They come out empty or unreadable when the report runs";
    Bad b = bad.get( what );
    if ( b == null && bad.size() < MAX_NAMED ) {
      bad.put( what, b = new Bad() );
    }
    if ( b == null ) {
      others = true;
    } else if ( !b.values.contains( shown ) ) {
      if ( b.values.size() < MAX_VALUES ) {
        b.values.add( shown );
      } else {
        b.more = true;
      }
    }
    return type == null ? "No barcode type" : "Not valid for " + type + ": " + shown;
  }

  private String missing() {
    incomplete = true;
    return "This server can't draw this barcode type";
  }

  private static String quoted( Object value ) {
    String s = String.valueOf( value ).replaceAll( "\\p{Cntrl}+", " " );
    if ( s.length() > MAX_TEXT ) {
      s = s.substring( 0, Character.isHighSurrogate( s.charAt( MAX_TEXT - 1 ) ) ? MAX_TEXT - 1 : MAX_TEXT ) + "…";
    }
    return '"' + s + '"';
  }

  /** What a type's values look like, when that is short to say. */
  private static String hint( String type ) {
    String h = HINTS.get( type );
    return h == null ? "" : " (" + h + ")";
  }

  static final Map<String, String> HINTS = Map.ofEntries(
    Map.entry( "2of5", "digits" ),
    Map.entry( "2of5int", "digits: an odd number of them with checksum on, an even number with it off" ),
    Map.entry( "codabar", "digits and - $ : / . +" ),
    Map.entry( "code39", "digits, capital letters, spaces and - . $ / + %" ),
    Map.entry( "ean13", "12 digits, without the check digit, which is added" ),
    Map.entry( "ean8", "7 digits, or 8 with the right check digit" ),
    Map.entry( "isbn", "10 digits" ),
    Map.entry( "postnet", "digits" ),
    Map.entry( "royalmail", "digits and capital letters" ),
    Map.entry( "upca", "11 digits, without the check digit, which is added" ),
    Map.entry( "upce", "7 digits that start with 0 or 1, or 8 with the right check digit" ),
    Map.entry( "uspsintelligentmail", "20, 25, 29 or 31 digits" ) );

  /** The engine's barcode, with a message where it would leave one out or fail. */
  private static final class Checked extends SimpleBarcodesType {
    private static final long serialVersionUID = 1L;
    private final transient PreviewBarcodes all;

    Checked( PreviewBarcodes all ) {
      this.all = all;
    }

    @Override
    public Object getValue( ExpressionRuntime runtime, ReportElement element ) {
      Object value = ElementTypeUtils.queryFieldOrValue( runtime, element );
      Object out;
      try {
        out = super.getValue( runtime, element );
      } catch ( RuntimeException e ) {
        LOG.debug( "A barcode in a preview failed", e );
        out = null;
      } catch ( LinkageError e ) {
        LOG.warn( "This server's barcode library is incomplete", e );
        return new Message( all.missing() );
      }
      if ( value == null ) {
        return out;
      }
      Object type = element.getAttribute( SimpleBarcodesAttributeNames.NAMESPACE, SimpleBarcodesAttributeNames.TYPE_ATTRIBUTE );
      String t = type == null ? null : String.valueOf( type );
      // some types only find out that a value isn't valid while they are measured or drawn
      Supplier<String> failed = () -> all.report( element, t, value );
      if ( out instanceof BarcodeWrapper ) {
        return new Sized( (BarcodeWrapper) out, failed );
      }
      if ( out instanceof BarcodeDrawable ) {
        return new Guarded( (BarcodeDrawable) out, failed );
      }
      return new Message( failed.get() );
    }
  }

  /** Draws the message when the barcode can't be drawn. Public: the engine calls drawables by reflection. */
  public static class Guarded extends Message {
    private final ReportDrawable barcode;
    private final Supplier<String> failed;

    Guarded( ReportDrawable barcode, Supplier<String> failed ) {
      super( "" );
      this.barcode = barcode;
      this.failed = failed;
    }

    @Override
    public void draw( Graphics2D g, Rectangle2D bounds ) {
      Graphics2D own = (Graphics2D) g.create();
      try {
        barcode.draw( own, bounds );
      } catch ( RuntimeException e ) {
        LOG.debug( "A barcode in a preview couldn't be drawn", e );
        write( g, bounds, failed.get() );
      } finally {
        own.dispose();
      }
    }

    @Override
    public void setConfiguration( Configuration config ) {
      barcode.setConfiguration( config );
    }

    @Override
    public void setStyleSheet( StyleSheet style ) {
      barcode.setStyleSheet( style );
    }

    @Override
    public void setResourceBundleFactory( ResourceBundleFactory factory ) {
      barcode.setResourceBundleFactory( factory );
    }
  }

  /** A barcode that tells its size, which the engine reads by these methods' names. */
  public static final class Sized extends Guarded {
    private final BarcodeWrapper barcode;

    Sized( BarcodeWrapper barcode, Supplier<String> failed ) {
      super( barcode, failed );
      this.barcode = barcode;
    }

    public Dimension getPreferredSize() {
      try {
        return barcode.getPreferredSize();
      } catch ( RuntimeException e ) {
        LOG.debug( "A barcode in a preview couldn't be measured", e );
        return new Dimension( 100, 20 ); // drawing it fails too, and shows the message
      }
    }

    public boolean isPreserveAspectRatio() {
      return barcode.isPreserveAspectRatio();
    }
  }

  /** A framed message in the element's place. */
  public static class Message implements ReportDrawable {
    private static final Color INK = new Color( 0xb4, 0x23, 0x18 );
    private final String text;

    Message( String text ) {
      this.text = text;
    }

    @Override
    public void draw( Graphics2D g, Rectangle2D bounds ) {
      write( g, bounds, text );
    }

    static void write( Graphics2D graphics, Rectangle2D b, String text ) {
      Graphics2D g = (Graphics2D) graphics.create();
      try {
        g.clip( b );
        g.setColor( new Color( 0xfe, 0xf3, 0xf2 ) );
        g.fill( b );
        g.setColor( INK );
        g.draw( new Rectangle2D.Double( b.getX() + 0.5, b.getY() + 0.5, Math.max( 0, b.getWidth() - 2 ), Math.max( 0, b.getHeight() - 2 ) ) );
        // the largest size at which all of it fits; the notes have the text when none does
        for ( int size = 9; size >= 5; size-- ) {
          g.setFont( new Font( Font.SANS_SERIF, Font.PLAIN, size ) );
          FontMetrics m = g.getFontMetrics();
          List<String> lines = wrap( text, m, b.getWidth() - 6 );
          if ( size == 5 || lines.size() * m.getHeight() <= b.getHeight() - 2 ) {
            float y = (float) b.getY() + 1 + m.getAscent();
            for ( String l : lines ) {
              g.drawString( l, (float) b.getX() + 3, y );
              y += m.getHeight();
            }
            return;
          }
        }
      } finally {
        g.dispose();
      }
    }

    private static List<String> wrap( String text, FontMetrics m, double width ) {
      List<String> lines = new ArrayList<>();
      StringBuilder line = new StringBuilder();
      for ( String word : text.split( " " ) ) {
        if ( line.length() > 0 && m.stringWidth( line + " " + word ) > width ) {
          lines.add( line.toString() );
          line.setLength( 0 );
        }
        line.append( line.length() == 0 ? "" : " " ).append( word );
      }
      lines.add( line.toString() );
      return lines;
    }

    @Override
    public void setConfiguration( Configuration config ) {
      // drawn the same everywhere
    }

    @Override
    public void setStyleSheet( StyleSheet style ) {
      // not in the report's colours: it isn't part of the report
    }

    @Override
    public void setResourceBundleFactory( ResourceBundleFactory factory ) {
      // English, like the rest of the designer
    }

    @Override
    public ImageMap getImageMap( Rectangle2D bounds ) {
      return null;
    }
  }
}
