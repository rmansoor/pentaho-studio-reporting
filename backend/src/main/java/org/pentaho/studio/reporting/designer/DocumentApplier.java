package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.function.Expression;
import org.pentaho.reporting.engine.classic.core.metadata.AttributeMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ElementMetaData;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.util.beans.BeanUtility;
import org.pentaho.reporting.engine.classic.core.util.beans.ConverterRegistry;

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
 * What a save can change today: element names, attribute values (converted to the type the engine's metadata
 * declares), own styles (set or removed), and attribute and style expressions (set, changed, removed). Structural
 * edits (inserting, deleting, moving elements) come with RD-0.5's operations and are refused here; so are changes to
 * values only shown as structured or opaque, and expressions that run scripts (see {@link DesignerMetadata}).
 */
public final class DocumentApplier {
  /** A document change the save can't apply; the message is for the author. */
  public static final class Refused extends RuntimeException {
    public Refused( String message ) {
      super( message );
    }
  }

  private final Map<String, Element> byId = new HashMap<>();
  private int changes;

  private DocumentApplier() {
  }

  /** @return the number of changes applied (0: nothing to save). */
  public static int apply( MasterReport report, JsonNode stored, JsonNode edited ) {
    if ( edited.path( "version" ).asInt() != DocumentReader.VERSION ) {
      throw new Refused( "This document was made by a different version of the designer; reopen the report" );
    }
    DocumentApplier a = new DocumentApplier();
    a.index( report, "r" );
    a.element( stored.get( "report" ), edited.get( "report" ) );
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

  private void element( JsonNode before, JsonNode after ) {
    if ( after == null || !after.isObject() ) {
      throw new Refused( "The document has no report" );
    }
    String id = after.path( "id" ).asText();
    Element e = byId.get( id );
    if ( e == null || before == null || !id.equals( before.path( "id" ).asText() ) ) {
      throw new Refused( "Element " + id + " isn't in the stored report; adding and moving elements isn't supported yet" );
    }
    if ( !Objects.equals( before.path( "type" ).asText(), after.path( "type" ).asText() ) ) {
      throw new Refused( "Element " + id + " changed type; that isn't supported yet" );
    }
    if ( !Objects.equals( text( before, "name" ), text( after, "name" ) ) ) {
      e.setName( text( after, "name" ) );
      changes++;
    }
    attributes( e, id, before.path( "attributes" ), after.path( "attributes" ) );
    styles( e, id, before.path( "styles" ), after.path( "styles" ) );
    attributeExpressions( e, id, before.path( "attributeExpressions" ), after.path( "attributeExpressions" ) );
    styleExpressions( e, id, before.path( "styleExpressions" ), after.path( "styleExpressions" ) );
    children( id, before.path( "children" ), after.path( "children" ) );
    children( id, before.path( "subreports" ), after.path( "subreports" ) );
  }

  private void children( String id, JsonNode before, JsonNode after ) {
    if ( before.size() != after.size() ) {
      throw new Refused( "Element " + id + " has a different number of children; adding and deleting elements isn't supported yet" );
    }
    for ( int i = 0; i < after.size(); i++ ) {
      element( before.get( i ), after.get( i ) );
    }
  }

  private void attributes( Element e, String id, JsonNode before, JsonNode after ) {
    ElementMetaData md = e.getMetaData();
    for ( String ns : union( before, after ) ) {
      JsonNode b = before.path( ns );
      JsonNode a = after.path( ns );
      for ( String name : union( b, a ) ) {
        JsonNode bv = b.get( name );
        JsonNode av = a.get( name );
        if ( same( bv, av ) ) {
          continue;
        }
        if ( ( bv != null && !bv.isTextual() ) || ( av != null && !av.isTextual() ) ) {
          throw new Refused( id + ": " + name + " can't be edited in the web designer yet" );
        }
        Class<?> type = String.class;
        AttributeMetaData am = md == null ? null : md.getAttributeDescription( ns, name );
        if ( am != null && am.getTargetType() != null ) {
          type = am.getTargetType();
        }
        e.setAttribute( ns, name, av == null ? null : convert( av.asText(), type, id + ": " + name ) );
        changes++;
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
      e.getStyle().setStyleProperty( key, av == null ? null : convert( av.asText(), key.getValueType(), id + ": " + name ) );
      changes++;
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
        e.setAttributeExpression( ns, name, a.get( name ) == null ? null : expression( a.get( name ), id + ": " + name ) );
        changes++;
      }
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
      e.setStyleExpression( key, after.get( name ) == null ? null : expression( after.get( name ), id + ": " + name ) );
      changes++;
    }
  }

  /**
   * An expression from its JSON (class and properties as strings). A save is author input, so the class is never
   * loaded by name (review of #34): only expression types the engine's ExpressionRegistry lists are built, through the
   * registry, and not the restricted ones (scripts, PDI) or hidden ones. Nothing else is loaded or initialised.
   */
  static Expression expression( JsonNode n, String where ) {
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
    try {
      org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData md = registry.getExpressionMetaData( cls );
      if ( md.isHidden() ) {
        throw new Refused( where + ": " + cls + " isn't offered in the designer" );
      }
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
        b.setPropertyAsString( p.getKey(), p.getValue().asText() );
      }
    } catch ( Refused r ) {
      throw r;
    } catch ( Exception ex ) {
      throw new Refused( where + ": " + ex.getMessage() );
    }
    return x;
  }

  private static Object convert( String value, Class<?> type, String where ) {
    if ( type == String.class || type == Object.class ) {
      return value;
    }
    try {
      return ConverterRegistry.toPropertyValue( value, type );
    } catch ( Exception ex ) {
      throw new Refused( where + ": '" + value + "' isn't a valid " + type.getSimpleName() );
    }
  }

  private static java.util.Set<String> union( JsonNode a, JsonNode b ) {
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
