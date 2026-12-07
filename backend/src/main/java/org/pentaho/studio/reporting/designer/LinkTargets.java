package org.pentaho.studio.reporting.designer;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Link targets the web designer accepts (review of #49): the engine writes an element's href-target into the HTML
 * output as it is, so a javascript: (or vbscript:, data:, file:) link would run in the viewer on the Pentaho origin.
 * Allowed: http, https and mailto addresses, relative paths and #anchors.
 * <p>
 * The scheme is read the way a browser would: after HTML character references are decoded (&amp;#106;, &amp;colon;,
 * &amp;Tab;...) and whitespace, control and invisible characters are removed, case-insensitively.
 */
public final class LinkTargets {
  static final Set<String> ALLOWED = Set.of( "http", "https", "mailto" );
  /** Style keys holding a link. */
  static final Set<String> KEYS = Set.of( "href-target" );
  private static final Pattern SCHEME = Pattern.compile( "^([a-zA-Z][a-zA-Z0-9+.\\-]*):" );
  private static final Pattern NUMERIC = Pattern.compile( "&#(?:[xX]([0-9a-fA-F]+)|([0-9]+));?" );
  private static final Pattern NAMED = Pattern.compile( "&(colon|tab|newline|nbsp|lpar|rpar|sol|period|comma);?", Pattern.CASE_INSENSITIVE );

  private LinkTargets() {
  }

  /** Why a link target is refused, or null when it is allowed. */
  public static String reason( String target ) {
    if ( target == null ) {
      return null;
    }
    String plain = strip( decode( target ) );
    if ( plain.isEmpty() ) {
      return null;
    }
    Matcher m = SCHEME.matcher( plain );
    if ( !m.find() ) {
      return null; // a relative path, ?query or #anchor
    }
    String scheme = m.group( 1 ).toLowerCase( Locale.ROOT );
    return ALLOWED.contains( scheme ) ? null
      : "a link is a web address (http or https), a mailto: address, a path in the server or a #anchor; " + scheme + ": links aren't allowed";
  }

  private static final Pattern URL_ATTR = Pattern.compile( "(?i)(?:href|src|action|formaction|xlink:href)\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)" );

  /**
   * Why HTML rich text is refused, or null: the engine's HTML output drops scripts and event handlers from rich text
   * but keeps its links, so every href and src in it must be an allowed link target (found by the review of #49).
   */
  public static String richTextReason( String html ) {
    if ( html == null ) {
      return null;
    }
    // attributes are found in the HTML as written (a browser doesn't decode references in names or delimiters);
    // each value is then decoded and checked by reason()
    Matcher m = URL_ATTR.matcher( html );
    while ( m.find() ) {
      String v = m.group( 1 );
      if ( v.length() >= 2 && ( v.charAt( 0 ) == '"' || v.charAt( 0 ) == '\'' ) ) {
        v = v.substring( 1, v.length() - 1 );
      }
      String why = reason( v );
      if ( why != null ) {
        return "a link in the HTML text isn't allowed: " + why;
      }
    }
    return null;
  }

  /** Fixed starts that decide a link's kind whatever follows: a safe scheme, a server path, a query or an anchor. */
  private static final Pattern SAFE_START = Pattern.compile( "(?i)^(https?://|mailto:|/|#|\\?|\\./|\\.\\./)" );

  /**
   * Why a formula computing a link target is refused, or null (RD-2.3; review of #49). Its value is only known when the
   * report runs, so the formula must begin with fixed text that already decides the link's kind: ="https://x/?id=" &amp;
   * [ID], =CONCATENATE("/pentaho/..."; [P]). Nothing appended after "https://" or "/" can turn it into javascript:.
   * Anything else (a field, IF, OPENINMANTLETAB's javascript: link...) is refused on the web.
   */
  public static String formulaReason( String formula ) {
    String why = "a link computed by a formula must start with fixed text such as \"https://\", \"mailto:\", \"/\" or \"#\" "
      + "(=\"https://example.com/?id=\" & [ID]); this formula can't be checked";
    if ( formula == null ) {
      return why;
    }
    String body = formula.startsWith( "=" ) ? formula.substring( 1 ) : formula.regionMatches( true, 0, "openformula:", 0, 12 ) ? formula.substring( 12 ) : formula;
    try {
      String first = firstLiteral( new org.pentaho.reporting.libraries.formula.parser.FormulaParser().parse( body ) );
      if ( first == null ) {
        return why;
      }
      String plain = strip( decode( first ) );
      return SAFE_START.matcher( plain ).find() && reason( plain ) == null ? null : why;
    } catch ( Exception e ) {
      return why;
    }
  }

  /** The fixed text a formula's result starts with: a text literal, or the first part of an &amp; or CONCATENATE chain. */
  private static String firstLiteral( org.pentaho.reporting.libraries.formula.lvalues.LValue v ) {
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.StaticValue ) {
      Object o = ( (org.pentaho.reporting.libraries.formula.lvalues.StaticValue) v ).getValue();
      return o instanceof String ? (String) o : null;
    }
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.Term ) {
      org.pentaho.reporting.libraries.formula.lvalues.Term t = (org.pentaho.reporting.libraries.formula.lvalues.Term) v;
      for ( org.pentaho.reporting.libraries.formula.operators.InfixOperator op : t.getOperators() ) {
        if ( !( op instanceof org.pentaho.reporting.libraries.formula.operators.ConcatOperator ) ) {
          return null;
        }
      }
      return firstLiteral( t.getHeadValue() );
    }
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction
      && "CONCATENATE".equalsIgnoreCase( ( (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) v ).getFunctionName() ) ) {
      org.pentaho.reporting.libraries.formula.lvalues.LValue[] kids = v.getChildValues();
      return kids != null && kids.length > 0 ? firstLiteral( kids[ 0 ] ) : null;
    }
    return null;
  }

  /** HTML character references a browser would decode in an href (numeric, and the named ones that build schemes). */
  static String decode( String s ) {
    String out = s;
    for ( int pass = 0; pass < 3 && out.indexOf( '&' ) >= 0; pass++ ) { // &amp;#106; and the like, a few levels deep
      Matcher n = NUMERIC.matcher( out );
      StringBuilder b = new StringBuilder();
      while ( n.find() ) {
        int cp;
        try {
          cp = n.group( 1 ) != null ? Integer.parseInt( n.group( 1 ), 16 ) : Integer.parseInt( n.group( 2 ) );
        } catch ( NumberFormatException e ) {
          cp = 0;
        }
        n.appendReplacement( b, Matcher.quoteReplacement( Character.isValidCodePoint( cp ) ? new String( Character.toChars( cp ) ) : "" ) );
      }
      n.appendTail( b );
      Matcher m = NAMED.matcher( b.toString().replaceAll( "(?i)&amp;", "&" ) );
      StringBuilder c = new StringBuilder();
      while ( m.find() ) {
        String r;
        switch ( m.group( 1 ).toLowerCase( Locale.ROOT ) ) {
          case "colon": r = ":"; break;
          case "tab": r = "\t"; break;
          case "newline": r = "\n"; break;
          case "lpar": r = "("; break;
          case "rpar": r = ")"; break;
          case "sol": r = "/"; break;
          case "period": r = "."; break;
          case "comma": r = ","; break;
          default: r = " ";
        }
        m.appendReplacement( c, Matcher.quoteReplacement( r ) );
      }
      m.appendTail( c );
      if ( c.toString().equals( out ) ) {
        break;
      }
      out = c.toString();
    }
    return out;
  }

  /** Without whitespace, control and invisible characters (browsers drop them inside a scheme). */
  static String strip( String s ) {
    StringBuilder b = new StringBuilder( s.length() );
    s.codePoints().forEach( c -> {
      boolean drop = c <= 0x20 || ( c >= 0x7f && c <= 0x9f ) || c == 0xad || ( c >= 0x200b && c <= 0x200f )
        || c == 0x2028 || c == 0x2029 || ( c >= 0x2060 && c <= 0x2064 ) || c == 0xfeff || Character.isWhitespace( c )
        || Character.getType( c ) == Character.FORMAT;
      if ( !drop ) {
        b.appendCodePoint( c );
      }
    } );
    return b.toString();
  }
}
