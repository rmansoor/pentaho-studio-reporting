/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.reporting.engine.classic.core.AttributeNames;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportElement;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.StyleDefinitionWriter;
import org.pentaho.reporting.engine.classic.core.style.ElementStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.style.css.CSSParseException;
import org.pentaho.reporting.engine.classic.core.style.css.DefaultDocumentContext;
import org.pentaho.reporting.engine.classic.core.style.css.ElementStyleDefinition;
import org.pentaho.reporting.engine.classic.core.style.css.ElementStyleRule;
import org.pentaho.reporting.engine.classic.core.style.css.SimpleStyleRuleMatcher;
import org.pentaho.reporting.engine.classic.core.style.css.StyleRuleMatcher;
import org.pentaho.reporting.engine.classic.core.style.css.StyleSheetParserUtil;
import org.pentaho.reporting.engine.classic.core.style.css.namespaces.NamespaceCollection;
import org.pentaho.reporting.engine.classic.core.style.css.selector.CSSSelector;
import org.pentaho.reporting.engine.classic.core.style.css.selector.SelectorWeight;
import org.pentaho.reporting.libraries.docbundle.DocumentBundle;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;
import org.w3c.css.sac.SelectorList;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The report's stylesheet (RD-10.1, CWBA-267): style rules that give elements styles by a selector, as Report
 * Designer's style definition editor makes them. Elements choose a rule by their type ({@code label}), their style
 * class ({@code .header1}, the {@code style-class} attribute), their attributes ({@code text-field[field="X"]}) and
 * the bands around them ({@code report-header label}).
 * <p>
 * The document gives {@value #FIELD}: {@code {rules: [{id, selectors, styles}], reference, referenceKept?}}:
 * <ul>
 * <li>{@code rules}: the report's own rules (styles.xml), in order. A rule's {@code id} is its position as stored; a
 * new rule has none. {@code selectors} is the selector text ({@code "a, b"} for several), checked by the engine's
 * parser; {@code styles} are style keys and values as an element's are.</li>
 * <li>{@code reference}: the style file the report also uses (the {@code style-sheet-reference} attribute), or null. A
 * save can name only a {@code .prptstyle} file the report holds (its files, {@link BundleResources}); a reference to
 * anything else that the file already had is kept as it is ({@code referenceKept}), never loaded here
 * ({@link DocumentIO}), and can be removed.</li>
 * </ul>
 * A style file the report holds is listed with its files and carries the same {@code rules}; it is written back with
 * the engine's style definition writer.
 */
public final class StyleSheets {
  static final String FIELD = "stylesheet";
  /** The master report's attributes this replaces in the document. */
  static final Set<String> ATTRIBUTES = Set.of( AttributeNames.Core.STYLE_SHEET, AttributeNames.Core.STYLE_SHEET_REFERENCE );
  static final String EXTENSION = ".prptstyle";
  static final int MAX_RULES = 500;
  static final int MAX_SELECTOR = 1000;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  private StyleSheets() {
  }

  static ObjectNode read( MasterReport report ) {
    ObjectNode n = F.objectNode();
    ElementStyleDefinition d = report.getStyleDefinition();
    n.set( "rules", rules( d ) );
    Object ref = report.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.STYLE_SHEET_REFERENCE );
    String name = reference( ref );
    if ( ref == null ) {
      n.putNull( "reference" );
    } else if ( name == null ) {
      // several files, or one the document can't name: kept as it is
      n.put( "reference", String.valueOf( ref instanceof Object[] ? ( (Object[]) ref ).length + " files" : ref ) );
      n.put( "referenceKept", true );
      n.put( "referenceFixed", true );
    } else {
      n.put( "reference", name );
      if ( !held( report.getBundle(), name ) ) {
        n.put( "referenceKept", true );
      }
    }
    return n;
  }

  /** The rules of a definition as the document gives them. */
  static ArrayNode rules( ElementStyleDefinition d ) {
    ArrayNode a = F.arrayNode();
    if ( d == null ) {
      return a;
    }
    NamespaceCollection nc = StyleSheetParserUtil.getInstance().getNamespaceCollection();
    for ( int i = 0; i < d.getRuleCount(); i++ ) {
      ElementStyleSheet r = d.getRule( i );
      ObjectNode o = a.addObject().put( "id", String.valueOf( i ) );
      if ( r instanceof ElementStyleRule ) {
        o.put( "selectors", selectors( (ElementStyleRule) r, nc ) );
      } else {
        o.put( "readOnly", "This kind of rule is edited in Report Designer" );
      }
      o.set( "styles", DocumentReader.stylesOf( r ) );
    }
    return a;
  }

  private static String selectors( ElementStyleRule r, NamespaceCollection nc ) {
    StringBuilder b = new StringBuilder();
    for ( int i = 0; i < r.getSelectorCount(); i++ ) {
      if ( i > 0 ) {
        b.append( ", " );
      }
      b.append( r.getSelector( i ).print( nc ) );
    }
    return b.toString();
  }

  /** @return the number of changes */
  static int apply( MasterReport report, JsonNode stored, JsonNode edited ) {
    if ( !edited.isObject() ) {
      throw new Refused( "The stylesheet must be an object" );
    }
    int changes = 0;
    JsonNode rules = edited.path( "rules" );
    if ( !DocumentApplier.same( stored.path( "rules" ), rules ) ) {
      ElementStyleDefinition old = report.getStyleDefinition();
      ElementStyleDefinition made = rules( old, rules, "The report's stylesheet" );
      report.setStyleDefinition( made.getRuleCount() == 0 && made.getStyleSheetCount() == 0 ? null : made );
      changes++;
    }
    JsonNode ref = edited.path( "reference" );
    if ( edited.has( "reference" ) && !DocumentApplier.same( stored.path( "reference" ), ref ) ) {
      if ( stored.path( "referenceFixed" ).asBoolean() ) {
        throw new Refused( "The report uses several style files; change them in Report Designer" );
      }
      if ( ref.isNull() || ref.isMissingNode() || ref.asText().isEmpty() ) {
        report.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.STYLE_SHEET_REFERENCE, null );
      } else if ( !ref.isTextual() || !ref.asText().endsWith( EXTENSION ) || !held( report.getBundle(), ref.asText() ) ) {
        throw new Refused( "A report can use only a style file (" + EXTENSION + ") it holds; add the file to the report first" );
      } else {
        report.setAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.STYLE_SHEET_REFERENCE, ref.asText() );
      }
      changes++;
    }
    return changes;
  }

  /**
   * A definition with the edited rules: a stored rule (by {@code id}) keeps what the document doesn't show and changes
   * what differs; a new rule is made. Style files the definition imports are kept.
   */
  static ElementStyleDefinition rules( ElementStyleDefinition old, JsonNode rules, String where ) {
    if ( !rules.isArray() ) {
      throw new Refused( where + ": the rules must be a list" );
    }
    if ( rules.size() > MAX_RULES ) {
      throw new Refused( where + ": a stylesheet can have at most " + MAX_RULES + " rules" );
    }
    ArrayNode before = rules( old );
    ElementStyleDefinition made = old == null ? new ElementStyleDefinition() : old.clone();
    made.clearRules();
    NamespaceCollection nc = StyleSheetParserUtil.getInstance().getNamespaceCollection();
    java.util.Set<Integer> used = new java.util.HashSet<>();
    int n = 0;
    for ( JsonNode r : rules ) {
      n++;
      String at = where + ", rule " + n;
      String id = r.path( "id" ).asText( "" );
      JsonNode was = null;
      ElementStyleSheet rule;
      if ( !id.isEmpty() ) {
        int i;
        try {
          i = Integer.parseInt( id );
        } catch ( NumberFormatException e ) {
          i = -1;
        }
        if ( old == null || i < 0 || i >= old.getRuleCount() || !used.add( i ) ) {
          throw new Refused( at + ": the stylesheet has no rule " + id );
        }
        was = before.get( i );
        rule = old.getRule( i ).derive( false );
        if ( was.has( "readOnly" ) && !DocumentApplier.same( was, r ) ) {
          throw new Refused( at + ": " + was.get( "readOnly" ).asText() );
        }
      } else {
        rule = new ElementStyleRule();
      }
      if ( rule instanceof ElementStyleRule ) {
        String text = r.path( "selectors" ).asText( "" ).trim();
        if ( was == null || !text.equals( was.path( "selectors" ).asText() ) ) {
          selectors( (ElementStyleRule) rule, text, nc, at );
        }
      }
      styles( rule, was == null ? F.objectNode() : was.path( "styles" ), r.path( "styles" ), at );
      made.addRule( rule );
    }
    return made;
  }

  private static void selectors( ElementStyleRule rule, String text, NamespaceCollection nc, String where ) {
    if ( text.isEmpty() ) {
      throw new Refused( where + ": a rule needs a selector, such as label or .header" );
    }
    if ( text.length() > MAX_SELECTOR ) {
      throw new Refused( where + ": a selector can be at most " + MAX_SELECTOR + " characters" );
    }
    SelectorList list;
    try {
      list = StyleSheetParserUtil.getInstance().parseSelector( nc, text );
    } catch ( CSSParseException | RuntimeException e ) {
      list = null;
    }
    if ( list == null || list.getLength() == 0 ) {
      throw new Refused( where + ": '" + text + "' isn't a selector the report engine reads" );
    }
    rule.clearSelectors();
    for ( int i = 0; i < list.getLength(); i++ ) {
      if ( !( list.item( i ) instanceof CSSSelector ) ) {
        throw new Refused( where + ": '" + text + "' isn't a selector the report engine reads" );
      }
      rule.addSelector( (CSSSelector) list.item( i ) );
    }
  }

  private static void styles( ElementStyleSheet rule, JsonNode before, JsonNode after, String where ) {
    if ( !after.isObject() ) {
      throw new Refused( where + ": the styles must be an object" );
    }
    for ( String name : DocumentApplier.union( before, after ) ) {
      JsonNode bv = before.get( name );
      JsonNode av = after.get( name );
      if ( DocumentApplier.same( bv, av ) ) {
        continue;
      }
      StyleKey key = StyleKey.getStyleKey( name );
      if ( key == null ) {
        throw new Refused( where + ": " + name + " isn't a style the engine knows" );
      }
      if ( ( bv != null && !bv.isTextual() ) || ( av != null && !av.isTextual() ) ) {
        throw new Refused( where + ": the style " + name + " can't be edited in the web designer yet" );
      }
      if ( av != null && LinkTargets.KEYS.contains( name ) ) {
        String why = LinkTargets.reason( av.asText() );
        if ( why != null ) {
          throw new Refused( where + ": " + why );
        }
      }
      rule.setStyleProperty( key, av == null ? null : DocumentApplier.convert( av.asText(), key.getValueType(), where + ": " + name ) );
    }
  }

  // --- style files the report holds ---

  /** A style file's rules, or null when it doesn't read as one. */
  static ElementStyleDefinition parse( MasterReport report, byte[] bytes ) {
    try {
      Object o = report.getResourceManager().createDirectly( bytes, ElementStyleDefinition.class ).getResource();
      return o instanceof ElementStyleDefinition ? (ElementStyleDefinition) o : null;
    } catch ( Exception | StackOverflowError e ) {
      return null;
    }
  }

  static byte[] write( ElementStyleDefinition d ) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      new StyleDefinitionWriter().write( out, d );
    } catch ( IOException e ) {
      throw new Refused( "The style file couldn't be written" );
    }
    return out.toByteArray();
  }

  /** The reference as the document names it: one file by its name; null for several or a value it can't name. */
  private static String reference( Object ref ) {
    if ( ref instanceof String ) {
      return (String) ref;
    }
    if ( ref instanceof ResourceKey && ( (ResourceKey) ref ).getIdentifier() instanceof String ) {
      return (String) ( (ResourceKey) ref ).getIdentifier();
    }
    return null;
  }

  private static boolean held( DocumentBundle b, String path ) {
    return b != null && path.endsWith( EXTENSION ) && b.isEntryExists( path ) && b.isEntryReadable( path );
  }

  // --- what rules give each element (the canvas and the property sheet) ---

  /**
   * The styles each element gets from the stylesheet's rules, with the rule that gives each: {element: {style: {value,
   * rule}}}. The rules are the report's and its style file's when the report holds it; the winner is chosen as the
   * engine's style resolver chooses it (CSSStyleResolver.performSelectionStep), so the canvas shows what a run prints.
   */
  public static ObjectNode ruled( MasterReport report, Map<? extends ReportElement, String> elements ) {
    ObjectNode out = F.objectNode();
    ElementStyleDefinition all = effective( report );
    if ( all == null ) {
      return out;
    }
    SimpleStyleRuleMatcher m = new SimpleStyleRuleMatcher();
    m.initialize( new DefaultDocumentContext( StyleSheetParserUtil.getInstance().getNamespaceCollection(),
      report.getResourceManager(), report.getContentBase(), null, all ) );
    NamespaceCollection nc = StyleSheetParserUtil.getInstance().getNamespaceCollection();
    for ( Map.Entry<? extends ReportElement, String> e : elements.entrySet() ) {
      StyleRuleMatcher.MatcherResult[] hits = m.getMatchingRules( e.getKey() );
      if ( hits.length == 0 ) {
        continue;
      }
      Map<StyleKey, Object[]> won = new LinkedHashMap<>();
      // as the engine weighs them: per style key (a rule's defined keys are indexed by the key's identifier)
      SelectorWeight[] weights = new SelectorWeight[ StyleKey.getDefinedStyleKeyCount() ];
      for ( StyleRuleMatcher.MatcherResult hit : hits ) {
        ElementStyleRule rule = hit.getRule();
        StyleKey[] keys = rule.getDefinedPropertyNamesArray();
        for ( int j = 0; j < keys.length && j < weights.length; j++ ) {
          if ( keys[ j ] == null ) {
            continue;
          }
          if ( weights[ j ] == null || weights[ j ].compareTo( hit.getWeight() ) > 0 ) {
            Object v = rule.getStyleProperty( keys[ j ] );
            if ( v != null ) {
              won.put( keys[ j ], new Object[] { v, selectors( rule, nc ) } );
              weights[ j ] = hit.getWeight();
            }
          }
        }
      }
      ObjectNode el = F.objectNode();
      for ( Map.Entry<StyleKey, Object[]> w : won.entrySet() ) {
        ElementStyleRule holder = new ElementStyleRule();
        holder.setStyleProperty( w.getKey(), w.getValue()[ 0 ] );
        JsonNode v = DocumentReader.stylesOf( holder ).get( w.getKey().getName() );
        if ( v != null ) {
          el.putObject( w.getKey().getName() ).put( "rule", (String) w.getValue()[ 1 ] ).set( "value", v );
        }
      }
      if ( el.size() > 0 ) {
        out.set( e.getValue(), el );
      }
    }
    return out;
  }

  /** The report's rules and its held style file's, as the engine adds them; null when there are none. */
  private static ElementStyleDefinition effective( MasterReport report ) {
    ElementStyleDefinition own = report.getStyleDefinition();
    ElementStyleDefinition all = own == null ? new ElementStyleDefinition() : own.clone();
    String ref = reference( report.getAttribute( AttributeNames.Core.NAMESPACE, AttributeNames.Core.STYLE_SHEET_REFERENCE ) );
    DocumentBundle b = report.getBundle();
    if ( ref != null && held( b, ref ) ) {
      try ( InputStream in = b.getEntryAsStream( ref ) ) {
        ElementStyleDefinition file = parse( report, in.readNBytes( BundleResources.MAX_PROPERTIES_BYTES + 1 ) );
        if ( file != null ) {
          all.addStyleSheet( file );
        }
      } catch ( IOException ignored ) {
        // the file isn't readable: its rules aren't shown, as a run wouldn't use them
      }
    }
    return all.getRuleCount() == 0 && all.getStyleSheetCount() == 0 ? null : all;
  }
}
