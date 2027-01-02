/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.crosswalkdata.platform.access.PlatformAccess;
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
      + "(=\"https://example.com/?id=\" & [ID]), or be a drill-down to a report; this formula can't be checked";
    if ( formula == null ) {
      return why;
    }
    String body = formula.startsWith( "=" ) ? formula.substring( 1 ) : formula.regionMatches( true, 0, "openformula:", 0, 12 ) ? formula.substring( 12 ) : formula;
    try {
      org.pentaho.reporting.libraries.formula.lvalues.LValue parsed = new org.pentaho.reporting.libraries.formula.parser.FormulaParser().parse( body );
      if ( parsed instanceof org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction
        && "DRILLDOWN".equalsIgnoreCase( ( (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) parsed ).getFunctionName() ) ) {
        return drilldownReason( (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) parsed );
      }
      String first = firstLiteral( parsed );
      if ( first == null ) {
        return why;
      }
      String plain = strip( decode( first ) );
      return SAFE_START.matcher( plain ).find() && reason( plain ) == null ? null : why;
    } catch ( Exception e ) {
      return why;
    }
  }

  /**
   * RD-7.3 (CWBA-261): drill-down profiles a link may use: the engine builds their links from the server's own address
   * (ENV("pentahoBaseURL")), so the result is always a link into this server; generic-url takes its address as given,
   * which must then be an allowed link.
   */
  static final Set<String> DRILLDOWN_PROFILES = Set.of( "local-sugar", "local-sugar-no-parameter", "local-prpt", "local-prpt-no-parameter",
    "generic-url" );
  /** What a drill-down may open on this server: reports, Studio content. */
  static final Set<String> DRILLDOWN_TYPES = Set.of( "prpt", "xtable", "xboard", "xview" );
  /** Whether the signed-in author can open a repository file (tests replace it). */
  static java.util.function.Predicate<String> readable = LinkTargets::readableInRepository;

  private static boolean readableInRepository( String path ) {
    org.pentaho.platform.api.repository2.unified.IUnifiedRepository repo =
      PlatformAccess.get( org.pentaho.platform.api.repository2.unified.IUnifiedRepository.class );
    if ( repo == null ) {
      return false;
    }
    // the repository answers as the signed-in user: a file they can't read isn't there for them
    org.pentaho.platform.api.repository2.unified.RepositoryFile f = repo.getFile( path );
    return f != null && !f.isFolder();
  }

  /** Entry names that pick a drill-down's target: each must be fixed text and given once. */
  private static final Set<String> TARGET_NAMES = Set.of( "::pentaho-path", "solution", "path", "name", "action" );

  /**
   * Why a DRILLDOWN(profile; path; {name; value | ...}) link is refused, or null. The target is read the way the
   * engine's profile reads it (review of #81):
   * <ul>
   *   <li>local-sugar, local-sugar-no-parameter: the "::pentaho-path" entry (api/repos/&lt;path&gt;/viewer);</li>
   *   <li>local-prpt, local-prpt-no-parameter: the solution / path / name entries (Report Designer 3.x);</li>
   *   <li>generic-url: the address argument: a fixed allowed address, or ENV("pentahoBaseURL") &amp; "api/repos/..."
   *   (what Quick reports' links become, CWBA-101).</li>
   * </ul>
   * A target on this server must be a report or Studio content the author can open. Every entry's name must be fixed
   * text and the entries a written-out array, and a target entry fixed text given once: otherwise what the engine opens
   * isn't what was checked. Parameter values may be any expression: the engine encodes them into the link.
   */
  static String drilldownReason( org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction f ) {
    org.pentaho.reporting.libraries.formula.lvalues.LValue[] args = f.getChildValues();
    String profile = args != null && args.length > 0 ? staticText( args[ 0 ] ) : null;
    if ( profile == null || !DRILLDOWN_PROFILES.contains( profile ) ) {
      return "a drill-down link goes to a report or page on this server, or to a web address (profiles "
        + String.join( ", ", new java.util.TreeSet<>( DRILLDOWN_PROFILES ) ) + ")" + ( profile == null ? "" : "; " + profile + " isn't one of them" );
    }
    if ( args.length != 3 ) {
      return "a drill-down has a profile, a target and its parameters";
    }
    java.util.Map<String, String> targets = new java.util.HashMap<>();
    String bad = entries( args[ 2 ], targets );
    if ( bad != null ) {
      return bad;
    }
    String path;
    switch ( profile ) {
      case "generic-url": {
        String plain = staticText( args[ 1 ] );
        if ( plain != null ) {
          plain = strip( decode( plain ) );
          return SAFE_START.matcher( plain ).find() && reason( plain ) == null ? null
            : "a drill-down to a web address needs a fixed address starting with https://, http:// or /";
        }
        path = serverPath( args[ 1 ] );
        if ( path == null ) {
          return "a drill-down to a web address needs a fixed address starting with https://, http:// or /";
        }
        break;
      }
      case "local-prpt":
      case "local-prpt-no-parameter":
        if ( targets.containsKey( "::pentaho-path" ) || !targets.containsKey( "name" ) ) {
          return "a " + profile + " drill-down names its report by its solution, path and name entries";
        }
        path = "/" + String.join( "/", java.util.stream.Stream.of( targets.get( "solution" ), targets.get( "path" ), targets.get( "name" ) )
          .filter( x -> x != null && !x.isBlank() ).map( x -> x.replaceAll( "^/+|/+$", "" ) ).toList() );
        break;
      default: // local-sugar, local-sugar-no-parameter
        if ( !targets.containsKey( "::pentaho-path" ) ) {
          return "a " + profile + " drill-down names its target in a \"::pentaho-path\" entry";
        }
        path = repositoryPath( targets.get( "::pentaho-path" ) );
    }
    if ( path == null || !path.startsWith( "/" ) || path.contains( "/../" ) || path.endsWith( "/.." ) || path.matches( ".*[?#\\\\].*" ) ) {
      return "a drill-down to this server needs a fixed target, a report or Studio content chosen by its path";
    }
    String ext = path.contains( "." ) ? path.substring( path.lastIndexOf( '.' ) + 1 ).toLowerCase( Locale.ROOT ) : "";
    if ( !DRILLDOWN_TYPES.contains( ext ) ) {
      return "a drill-down opens a report (.prpt) or Studio content (.xtable, .xboard, .xview); " + path + " isn't one";
    }
    if ( DraftStore.inDraftsFolder( path ) ) {
      // CWBA-832: an unsaved report is its author's alone and goes away at its first Save
      return "the drill-down target " + path + ": " + DraftStore.REFUSED_LINK;
    }
    return readable.test( path ) ? null : "the drill-down target " + path + " isn't a report you can open; choose it again";
  }

  /**
   * Reads a drill-down's entries: NA() (none) or a written-out {name; value | ...} array whose names are fixed text.
   * Target entries (::pentaho-path, solution, path, name, action) must be fixed text, each given once; they go in
   * {@code targets}. Answers why the entries are refused, or null.
   */
  private static String entries( org.pentaho.reporting.libraries.formula.lvalues.LValue v, java.util.Map<String, String> targets ) {
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction
      && "NA".equalsIgnoreCase( ( (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) v ).getFunctionName() ) ) {
      return null;
    }
    if ( !( v instanceof org.pentaho.reporting.libraries.formula.lvalues.DefaultDataTable ) ) {
      return "a drill-down's parameters are written out as {\"name\"; value | ...}, not computed";
    }
    org.pentaho.reporting.libraries.formula.lvalues.DefaultDataTable t = (org.pentaho.reporting.libraries.formula.lvalues.DefaultDataTable) v;
    if ( t.getRowCount() > 0 && t.getColumnCount() != 2 ) {
      return "each drill-down parameter is a name and a value";
    }
    for ( int r = 0; r < t.getRowCount(); r++ ) {
      String name = staticText( t.getValueAt( r, 0 ) );
      if ( name == null ) {
        return "a drill-down parameter's name must be fixed text";
      }
      if ( TARGET_NAMES.contains( name ) ) {
        String value = staticText( t.getValueAt( r, 1 ) );
        if ( value == null ) {
          return "the drill-down's \"" + name + "\" entry must be fixed text: its target can't be computed";
        }
        if ( targets.put( name, value ) != null ) {
          return "the drill-down's \"" + name + "\" entry is given twice";
        }
      }
    }
    return null;
  }

  /** ":public:Steel%20Wheels:x.prpt" or "/public/..." as a repository path ("/public/Steel Wheels/x.prpt"), or null. */
  static String repositoryPath( String value ) {
    try {
      String p = java.net.URLDecoder.decode( value.replace( "+", "%2B" ), java.nio.charset.StandardCharsets.UTF_8 ).replace( ':', '/' );
      return p.startsWith( "/" ) ? p : null;
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }

  /** ENV("pentahoBaseURL") &amp; "api/repos/:a:b.xtable/xtable.view" (or /viewer): the repository path, or null. */
  private static String serverPath( org.pentaho.reporting.libraries.formula.lvalues.LValue v ) {
    if ( !( v instanceof org.pentaho.reporting.libraries.formula.lvalues.Term ) ) {
      return null;
    }
    org.pentaho.reporting.libraries.formula.lvalues.Term t = (org.pentaho.reporting.libraries.formula.lvalues.Term) v;
    org.pentaho.reporting.libraries.formula.operators.InfixOperator[] ops = t.getOperators();
    org.pentaho.reporting.libraries.formula.lvalues.LValue[] operands = t.getOperands();
    if ( ops.length != 1 || operands.length != 1 || !( ops[ 0 ] instanceof org.pentaho.reporting.libraries.formula.operators.ConcatOperator )
      || !( t.getHeadValue() instanceof org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction ) ) {
      return null;
    }
    org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction env = (org.pentaho.reporting.libraries.formula.lvalues.FormulaFunction) t.getHeadValue();
    org.pentaho.reporting.libraries.formula.lvalues.LValue[] envArgs = env.getChildValues();
    String rest = staticText( operands[ 0 ] );
    if ( !"ENV".equalsIgnoreCase( env.getFunctionName() ) || envArgs == null || envArgs.length != 1
      || !"pentahoBaseURL".equals( staticText( envArgs[ 0 ] ) ) || rest == null ) {
      return null;
    }
    Matcher m = Pattern.compile( "api/repos/(:[^/?#]+)/(?:viewer|(prpt|xtable|xboard|xview)\\.view)" ).matcher( rest );
    if ( !m.matches() ) {
      return null;
    }
    String path = repositoryPath( m.group( 1 ) );
    String ext = path == null ? null : path.substring( path.lastIndexOf( '.' ) + 1 ).toLowerCase( Locale.ROOT );
    return m.group( 2 ) == null || m.group( 2 ).equals( ext ) ? path : null;
  }

  /** A fixed text value (a literal), or null. */
  private static String staticText( org.pentaho.reporting.libraries.formula.lvalues.LValue v ) {
    if ( v instanceof org.pentaho.reporting.libraries.formula.lvalues.StaticValue ) {
      Object o = ( (org.pentaho.reporting.libraries.formula.lvalues.StaticValue) v ).getValue();
      return o instanceof String ? (String) o : null;
    }
    return null;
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
