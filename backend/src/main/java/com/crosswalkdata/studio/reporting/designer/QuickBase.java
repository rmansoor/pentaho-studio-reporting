/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.AbstractReportDefinition;
import org.pentaho.reporting.engine.classic.core.Element;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.RootLevelBand;
import org.pentaho.reporting.engine.classic.core.Section;
import org.pentaho.reporting.engine.classic.core.SubReport;
import com.crosswalkdata.studio.reporting.designer.layout.ReportCache;
import com.crosswalkdata.studio.reporting.prd.QuickIds;
import com.crosswalkdata.studio.reporting.prd.QuickReportConversion;
import com.crosswalkdata.studio.reporting.sources.Access;
import org.pentaho.studio.util.Json;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Quick changes in a report that isn't saved yet (CWBA-384). The browser holds the document, the Quick settings and
 * whether the layout was rebuilt; nothing is stored here. A document is applied to a report made here from the stored
 * file and the settings sent: what Quick makes of them, with the hand edits of the file. That is done as for a stored
 * report ({@link DocumentApplier}), with the same checks, and nothing the browser says about the comparison is used.
 * <p>
 * The ids of such a document aren't places in the file, which a save changes, but say what an element stands for:
 * {@code q:} and its id in the Quick settings ({@link QuickIds}), or {@code h:} and a mark that stays in the file for an
 * element made by hand. So a step of the browser's undo history can still be used after a save: what it has and the
 * file hasn't any more is made anew from the document.
 */
public final class QuickBase {
  private static final String QUICK = "q:";
  private static final String HAND = "h:";
  private static final String FUNCTION = "f:";
  /** The attribute with the mark of an element that Quick didn't make. */
  private static final String MARK = "hand";
  /** In the document: {@link QuickMade}. */
  private static final String MADE = "made";
  private static final String MARKS = "[A-Za-z0-9-]{1,64}";
  private static final int MAX_CACHED = 32;
  private static final int MAX_CACHED_BYTES = 2 * 1024 * 1024;
  private static final long KEEP_MS = 30L * 60 * 1000;

  interface Maker {
    byte[] make( JsonNode file ) throws Exception;
  }

  /** Makes a report with its Quick settings (tests replace it). */
  static Maker maker = QuickReportConversion::convert;
  static Supplier<Boolean> enabled = QuickSettings::enabled;
  static Supplier<Boolean> mayWriteQueries = Access::canWriteQueries;

  private record Made( byte[] prpt, long at ) {
  }

  private static final Map<String, Made> CACHE = new LinkedHashMap<>( 16, 0.75f, true ) {
    @Override
    protected boolean removeEldestEntry( Map.Entry<String, Made> e ) {
      return size() > MAX_CACHED;
    }
  };

  private QuickBase() {
  }

  static void clear() {
    synchronized ( CACHE ) {
      CACHE.clear();
    }
  }

  // --------------------------------------------------------------------------------------- for the Designer's calls

  /** Whether a request's document belongs to Quick settings. */
  public static boolean in( JsonNode req ) {
    return req != null && req.hasNonNull( "settings" );
  }

  /** The report that the request's document belongs to: the stored one, or the one made for its settings. */
  public static byte[] of( byte[] stored, JsonNode req ) throws Exception {
    return in( req ) ? DocumentWriter.write( base( stored, req.get( "settings" ), req.path( "rebuilt" ).asBoolean( false ), false ).report ) : stored;
  }

  /**
   * Applies the request's document to the report it belongs to ({@link #of}).
   *
   * @param read the document of that report
   * @param ids filled with each element and the id the browser gave it; may be null
   */
  public static int apply( MasterReport report, JsonNode read, JsonNode req, Map<Element, String> ids ) {
    if ( !in( req ) ) {
      return DocumentApplier.apply( report, read, req.get( "document" ), ids );
    }
    Map<String, String> client = new HashMap<>();
    JsonNode doc = places( report, read, req.get( "document" ), client );
    Map<Element, String> applied = new IdentityHashMap<>();
    int changes = DocumentApplier.apply( report, read, doc, applied );
    applied.forEach( ( e, id ) -> {
      String given = client.getOrDefault( id, id );
      if ( id.startsWith( DocumentApplier.NEW ) ) {
        remember( e, given );
      }
      if ( ids != null ) {
        ids.put( e, given );
      }
    } );
    if ( ids != null ) {
      rest( report, ids );
    }
    return changes;
  }

  /** The ids of what was kept as a whole, such as the cells of a crosstab. */
  private static void rest( Section s, Map<Element, String> ids ) {
    for ( Element e : children( s ) ) {
      if ( id( e ) != null ) {
        ids.putIfAbsent( e, id( e ) );
      }
      if ( e instanceof Section ) {
        rest( (Section) e, ids );
      }
    }
  }

  /**
   * The report a request is about, parsed once per user, file version and settings. Settings that aren't saved may ask
   * for other data than the file does, so they need the right to save them, as the preview of a changed document does.
   */
  public static MasterReport report( IUnifiedRepository repo, RepositoryFile f, String user, JsonNode req ) throws Exception {
    check( repo, f, req );
    return ReportCache.get( key( user, f, req ), () -> {
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        byte[] bytes = of( in.readNBytes( DocumentIO.MAX_BYTES + 1 ), req );
        return new ReportCache.Parsed( DocumentIO.parse( bytes ), bytes.length );
      }
    } );
  }

  /** The key of {@link #report} in its cache. */
  public static String key( String user, RepositoryFile f, JsonNode req ) {
    return ReportCache.key( user, f.getPath(), in( req ) ? version( f ) + " " + QuickPrint.sum( req.get( "settings" ) ) + req.path( "rebuilt" ).asBoolean( false ) : version( f ) );
  }

  public static String version( RepositoryFile f ) {
    return f.getVersionId() != null ? String.valueOf( f.getVersionId() )
      : String.valueOf( f.getLastModifiedDate() == null ? 0 : f.getLastModifiedDate().getTime() );
  }

  public static void check( IUnifiedRepository repo, RepositoryFile f, JsonNode req ) {
    if ( in( req ) && !repo.hasAccess( f.getPath(), EnumSet.of( RepositoryFilePermission.WRITE ) ) ) {
      throw new SecurityException( "You can't save changes to this report" );
    }
  }

  /** The .prpt with the request's document, or null when nothing differs from the stored one. */
  static byte[] edited( byte[] stored, JsonNode req ) throws Exception {
    if ( !in( req ) ) {
      return DocumentSave.save( stored, req.get( "document" ) );
    }
    int[] changes = new int[ 1 ];
    MasterReport report = applied( stored, req, changes );
    if ( changes[ 0 ] == 0 && !req.path( "rebuilt" ).asBoolean( false ) ) {
      MasterReport file = DocumentIO.parse( stored );
      if ( same( req.get( "settings" ), file, QuickSettings.open( file ) ) ) {
        return null;
      }
    }
    QuickSettings.dropStale( report );
    return DocumentWriter.write( report );
  }

  /** The place in the report ({@link #of}) of the element with this id, for the calls that name a sub-report of a report without a document. */
  public static String place( MasterReport report, JsonNode req, String id ) {
    if ( !in( req ) || id == null ) {
      return id;
    }
    JsonNode at = byId( report, DocumentReader.read( report, Locale.US ) ).get( id );
    return at == null ? id : at.path( "id" ).asText();
  }

  /** The report with the request's document, with what Quick made in it brought up to date ({@link QuickMade}). */
  private static MasterReport applied( byte[] stored, JsonNode req, int[] changes ) throws Exception {
    String made = Json.text( req.path( "document" ), MADE, null );
    for ( boolean again : new boolean[] { false, true } ) {
      Base b = base( stored, req.get( "settings" ), req.path( "rebuilt" ).asBoolean( false ), again );
      MasterReport report = DocumentIO.parse( DocumentWriter.write( b.report ) );
      // made again: the file has something by hand that the document hasn't, so it differs from the file
      changes[ 0 ] = apply( report, DocumentReader.read( report, Locale.US ), req, null ) + ( again ? 1 : 0 );
      report = DocumentIO.parse( DocumentWriter.write( report ) );
      QuickSettings.Opened o = QuickSettings.open( report );
      if ( o.edits == null || QuickMade.refresh( report, made, DocumentIO.parse( b.fresh ), o.edits.base() ) ) {
        return report;
      }
    }
    throw new IllegalStateException( "What Quick makes differs from its own checksums" );
  }

  // -------------------------------------------------------------------------------------------------------- the base

  /** @param fresh has what Quick makes of the settings in every place the author left alone */
  private record Base( MasterReport report, byte[] fresh ) {
  }

  private static void on() {
    if ( !Boolean.TRUE.equals( enabled.get() ) ) {
      throw new DocumentApplier.Refused( "Quick settings in Report Designer files aren't turned on" );
    }
  }

  /** Whether the report was made from these settings. Its query isn't in the stored ones but in its data source. */
  private static boolean same( JsonNode settings, MasterReport file, QuickSettings.Opened o ) {
    if ( o.settings == null || !QuickPrint.sum( QuickSettings.stored( settings ) ).equals( QuickPrint.sum( o.settings ) ) ) {
      return false;
    }
    String query = Json.text( settings.path( "source" ), "query", "" );
    return query.isBlank() || query.equals( Json.text( QuickSettings.full( file, o.settings ).path( "source" ), "query", "" ) );
  }

  /** @param again make it again, though the file was made from these settings */
  private static Base base( byte[] stored, JsonNode settings, boolean rebuilt, boolean again ) throws Exception {
    on();
    MasterReport file = marked( stored );
    QuickSettings.Opened o = QuickSettings.open( file );
    boolean usable = o.settings != null && !o.edits.dataChanged();
    if ( usable && !rebuilt && !again && same( settings, file, o ) ) {
      return new Base( file, stored );
    }
    byte[] made = make( settings, file, o );
    if ( !usable ) {
      return new Base( DocumentIO.parse( made ), made ); // a step from before the data source was changed: all else is in its document
    }
    if ( !rebuilt && !o.quick() ) {
      try {
        limited( o, file, DocumentIO.parse( made ) );
        return new Base( file, made );
      } catch ( DocumentApplier.Refused needsPlaces ) {
        file = marked( stored ); // a step from before the layout was edited by hand: its document has the places
      }
    }
    MasterReport next = DocumentIO.parse( made );
    QuickSettings.open( file ).edits.putBack( file, next );
    return new Base( next, made );
  }

  private static QuickEdits.Result limited( QuickSettings.Opened o, MasterReport mine, MasterReport next ) throws Exception {
    QuickEdits.Result r = QuickLimited.apply( o.edits.base(), mine, next );
    QuickSettings.copy( next, mine );
    if ( !QuickPrint.of( DocumentIO.parse( DocumentWriter.write( mine ) ) ).data.equals( QuickPrint.of( next ).data ) ) {
      throw new DocumentApplier.Refused( "A sub-report of this report was changed since. Rebuild the layout to use Quick" );
    }
    return r;
  }

  private static QuickSettings.Opened usable( MasterReport r ) {
    QuickSettings.Opened o = QuickSettings.open( r );
    if ( o.settings == null ) {
      throw new DocumentApplier.Refused( "This report has no Quick settings that can be used" );
    }
    if ( o.edits.dataChanged() ) {
      throw new DocumentApplier.Refused( "The data source or query was changed, so this report can't be changed in Quick any more" );
    }
    return o;
  }

  /** What Quick makes of the settings. Kept for a while: every call of the Designer needs it, and it may run the query. */
  private static byte[] make( JsonNode settings, MasterReport file, QuickSettings.Opened o ) throws Exception {
    return make( settings, o.settings == null || o.edits.dataChanged() ? Json.MAPPER.createObjectNode() : QuickSettings.full( file, o.settings ) );
  }

  /**
   * A new report from Quick settings alone (CWBA-383, New › Report): made the way a Quick change makes it, with no file
   * whose query or hand edits count. Nothing is saved here.
   */
  static byte[] fresh( JsonNode settings ) throws Exception {
    on();
    return make( settings, Json.MAPPER.createObjectNode() );
  }

  /** @param own the query the report has now ({} for none): without the right to write queries, only it may run */
  private static byte[] make( JsonNode settings, JsonNode own ) throws Exception {
    if ( !settings.path( "exec" ).isObject() ) {
      // without it, calculated columns and filters would silently be left out
      throw new DocumentApplier.Refused( "The Quick settings need their exec, as a Quick report has it" );
    }
    if ( QuickSettings.parse( settings.toString().getBytes( StandardCharsets.UTF_8 ) ) == null ) {
      throw new DocumentApplier.Refused( "The Quick settings are too large, or aren't settings" );
    }
    JsonNode allowed = source( settings, own.path( "source" ), Boolean.TRUE.equals( mayWriteQueries.get() ) );
    String key = DesignerResource.currentUser() + '\n'
      + HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( allowed.toString().getBytes( StandardCharsets.UTF_8 ) ) );
    long now = System.currentTimeMillis();
    synchronized ( CACHE ) {
      Made m = CACHE.get( key );
      if ( m != null && now - m.at < KEEP_MS ) {
        return m.prpt;
      }
    }
    byte[] made = maker.make( allowed );
    if ( QuickSettings.open( DocumentIO.parse( made ) ).settings == null ) {
      throw new DocumentApplier.Refused( "The report would be too large for Quick" );
    }
    if ( made.length <= MAX_CACHED_BYTES ) {
      synchronized ( CACHE ) {
        CACHE.put( key, new Made( made, now ) );
      }
    }
    return made;
  }

  /** The settings with a query they may run: without the permission to write queries, only the report's own. */
  static JsonNode source( JsonNode settings, JsonNode own, boolean mayWrite ) {
    if ( !settings.hasNonNull( "source" ) ) {
      return settings;
    }
    JsonNode s = settings.get( "source" );
    String query = Json.text( s, "query", "" );
    if ( mayWrite && !query.isBlank() ) {
      return settings;
    }
    if ( !own.isObject() || !query.isBlank() && !query.equals( Json.text( own, "query", "" ) )
      || !Json.text( s, "type", "" ).equals( Json.text( own, "type", "" ) ) || !Json.text( s, "name", "" ).equals( Json.text( own, "name", "" ) ) ) {
      throw new SecurityException( "Writing report queries needs the Write Report Queries permission" );
    }
    ObjectNode out = settings.deepCopy();
    out.set( "source", own );
    return out;
  }

  // ------------------------------------------------------------------------------------------------------ a change

  /**
   * A Quick change ({@code change}: the new settings), or the layout made again ({@code change} null). Nothing is saved.
   *
   * @return {document, settings, rebuilt, quick, kept, both, lost}: the new state and what became of the hand edits;
   * and before, the state sent with ids that can be used from now on, when its ids were still places in the file
   */
  static ObjectNode change( byte[] stored, JsonNode req, JsonNode change, Locale locale ) throws Exception {
    on();
    boolean rebuild = change == null;
    boolean rebuilt = req.path( "rebuilt" ).asBoolean( false );
    MasterReport file = marked( stored );
    QuickSettings.Opened onFile = QuickSettings.open( file );
    JsonNode sent = req.path( "settings" );
    if ( !sent.isObject() || !rebuild && !change.isObject() ) {
      throw new DocumentApplier.Refused( "settings are required" );
    }
    // the report as the author sees it now; before the first Quick change its ids are places in the file
    boolean first = req.at( "/document/report/children/0/id" ).asText().startsWith( "r." );
    MasterReport mine;
    if ( first ) {
      usable( file );
      if ( !same( sent, file, onFile ) || rebuilt ) {
        throw new DocumentApplier.Refused( "These Quick settings aren't the report's; reopen the report" );
      }
      mine = marked( stored );
      DocumentApplier.apply( mine, DocumentReader.read( mine, Locale.US ), req.get( "document" ) );
    } else {
      mine = applied( stored, req, new int[ 1 ] );
    }
    mark( mine, new HashSet<>(), "n" + QuickPrint.sum( req.get( "document" ) ), new int[ 1 ] );
    mine = DocumentIO.parse( DocumentWriter.write( mine ) );
    QuickSettings.Opened o = usable( mine );
    JsonNode settings = rebuild ? sent : change;
    ObjectNode out = Json.MAPPER.createObjectNode();
    if ( first ) {
      ObjectNode before = out.putObject( "before" );
      before.set( "document", document( mine, locale ) );
      before.set( "settings", sent );
    }
    MasterReport next = DocumentIO.parse( make( settings, file, onFile ) );
    QuickEdits.Result r;
    MasterReport result;
    if ( rebuild || o.quick() ) {
      r = o.edits.putBack( mine, next );
      result = next;
      rebuilt |= rebuild || !onFile.quick(); // hand edits of the file that were all taken back count as rebuilt too
    } else {
      r = limited( o, mine, next );
      result = mine;
    }
    ObjectNode doc = document( DocumentIO.parse( DocumentWriter.write( result ) ), locale );
    out.set( "document", doc );
    out.set( "settings", settings );
    out.put( "rebuilt", rebuilt );
    // what the browser gets must be what it can preview and save
    byte[] saved = edited( stored, out );
    out.set( "quick", QuickSettings.mode( DocumentIO.parse( saved == null ? stored : saved ) ) );
    QuickSettings.changes( r.kept, o.settings, out.putArray( "kept" ) );
    QuickSettings.changes( r.both, o.settings, out.putArray( "both" ) );
    ArrayNode lost = out.putArray( "lost" );
    if ( rebuild ) {
      QuickSettings.reasons( o.reasons, o.settings, lost );
    }
    QuickSettings.changes( r.lost, o.settings, lost );
    return out;
  }

  // ----------------------------------------------------------------------------------------------------------- ids

  private static MasterReport marked( byte[] prpt ) throws Exception {
    MasterReport r = DocumentIO.parse( prpt );
    // the same marks each time for the same file
    mark( r, new HashSet<>(), "s" + HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( prpt ), 0, 8 ), new int[ 1 ] );
    return r;
  }

  /** Marks every element that Quick didn't make and that has no mark yet; a copy loses what it has from its original. */
  private static void mark( Section s, Set<String> seen, String prefix, int[] n ) {
    for ( Element e : children( s ) ) {
      String id = id( e );
      if ( id == null || !seen.add( id ) ) {
        e.setAttribute( QuickIds.NAMESPACE, QuickIds.ID, null );
        e.setAttribute( QuickIds.NAMESPACE, MARK, prefix + "-" + ++n[ 0 ] );
      }
      if ( e instanceof Section ) {
        mark( (Section) e, seen, prefix, n );
      }
    }
  }

  private static List<Element> children( Section s ) {
    List<Element> out = new ArrayList<>();
    for ( int i = 0; i < s.getElementCount(); i++ ) {
      out.add( s.getElement( i ) );
    }
    if ( s instanceof RootLevelBand ) {
      for ( int i = 0; i < ( (RootLevelBand) s ).getSubReportCount(); i++ ) {
        out.add( ( (RootLevelBand) s ).getSubReport( i ) );
      }
    }
    return out;
  }

  private static JsonNode child( JsonNode n, Section s, int i ) {
    return i < s.getElementCount() ? n.path( "children" ).path( i ) : n.path( "subreports" ).path( i - s.getElementCount() );
  }

  /** The id an element has in a document with Quick settings, or null. */
  private static String id( Element e ) {
    if ( e instanceof MasterReport ) {
      return "r";
    }
    String id = QuickIds.of( e );
    Object mark = e.getAttribute( QuickIds.NAMESPACE, MARK );
    return id != null ? QUICK + id : mark instanceof String && ( (String) mark ).matches( MARKS ) ? HAND + mark : null;
  }

  /** Gives an element just made for a document the id the document has for it. It only says what to compare it with. */
  private static void remember( Element e, String given ) {
    if ( given.startsWith( QUICK ) ) {
      String id = given.substring( QUICK.length() );
      if ( !id.isEmpty() && id.length() <= 1000 && id.chars().noneMatch( Character::isISOControl ) ) {
        e.setAttribute( QuickIds.NAMESPACE, QuickIds.ID, id );
      }
    } else {
      String mark = given.substring( given.indexOf( ':' ) + 1 );
      if ( mark.matches( MARKS ) ) {
        e.setAttribute( QuickIds.NAMESPACE, MARK, mark );
      }
    }
  }

  private static Map<String, JsonNode> byId( MasterReport report, JsonNode read ) {
    Map<String, JsonNode> out = new HashMap<>();
    byId( report, read.get( "report" ), out );
    return out;
  }

  private static void byId( Element e, JsonNode n, Map<String, JsonNode> out ) {
    if ( id( e ) != null ) {
      out.putIfAbsent( id( e ), n );
    }
    if ( e instanceof Section ) {
      int i = 0;
      for ( Element c : children( (Section) e ) ) {
        byId( c, child( n, (Section) e, i++ ), out );
      }
    }
  }

  private static String functionId( JsonNode x, int at ) {
    return FUNCTION + ( x.hasNonNull( "name" ) ? x.get( "name" ).asText() : "#" + at );
  }

  /** The document with ids that stay over a save. */
  private static ObjectNode document( MasterReport report, Locale locale ) {
    ObjectNode doc = DocumentReader.read( report, locale );
    ids( report, (ObjectNode) doc.get( "report" ) );
    doc.put( MADE, QuickMade.of( QuickSettings.open( report ).edits.base() ) );
    return doc;
  }

  private static void ids( Element e, ObjectNode n ) {
    n.put( "id", id( e ) );
    if ( e instanceof AbstractReportDefinition ) {
      int at = 0;
      for ( JsonNode x : n.path( "expressions" ) ) {
        ( (ObjectNode) x ).put( "id", functionId( x, at++ ) );
      }
    }
    if ( e instanceof Section ) {
      int i = 0;
      for ( Element c : children( (Section) e ) ) {
        ids( c, (ObjectNode) child( n, (Section) e, i++ ) );
      }
    }
  }

  /**
   * The document with the places in {@code report} as ids, as {@link DocumentApplier} takes it. What the report doesn't
   * have gets a new id.
   *
   * @param client filled with the id the document had for each of them
   */
  private static JsonNode places( MasterReport report, JsonNode read, JsonNode document, Map<String, String> client ) {
    if ( document == null || !document.path( "report" ).isObject() ) {
      throw new DocumentApplier.Refused( "The document has no report" );
    }
    ObjectNode out = document.deepCopy();
    places( (ObjectNode) out.get( "report" ), byId( report, read ), client, false );
    return out;
  }

  private static void places( ObjectNode n, Map<String, JsonNode> stored, Map<String, String> client, boolean allNew ) {
    String given = n.path( "id" ).asText();
    boolean fresh = given.startsWith( DocumentApplier.NEW );
    if ( !fresh && !given.startsWith( QUICK ) && !given.startsWith( HAND ) && !"r".equals( given ) ) {
      throw new DocumentApplier.Refused( "Element " + given + " doesn't belong to these Quick settings; reopen the report" );
    }
    JsonNode at = allNew ? null : stored.get( fresh ? HAND + given.substring( DocumentApplier.NEW.length() ) : given );
    if ( at != null && at.path( "type" ).asText().equals( n.path( "type" ).asText() ) || at != null && !at.has( "children" ) ) {
      n.set( "id", at.get( "id" ) );
    } else {
      at = null;
      n.put( "id", fresh ? given : DocumentApplier.NEW + given );
    }
    client.put( n.get( "id" ).asText(), given );
    if ( n.has( "expressions" ) ) {
      functions( n.path( "expressions" ), at == null ? Json.MAPPER.createArrayNode() : at.path( "expressions" ) );
    }
    boolean inside = allNew || at == null && n.has( "dataSources" ); // a new sub-report: all in it is new
    for ( String list : new String[] { "children", "subreports" } ) {
      for ( JsonNode c : n.path( list ) ) {
        if ( c.isObject() ) {
          places( (ObjectNode) c, stored, client, inside );
        }
      }
    }
  }

  private static void functions( JsonNode list, JsonNode stored ) {
    Map<String, String> places = new HashMap<>();
    int i = 0;
    for ( JsonNode x : stored ) {
      places.put( functionId( x, i++ ), x.path( "id" ).asText() );
    }
    int n = 0;
    for ( JsonNode x : list ) {
      if ( x.isObject() ) {
        String id = places.remove( x.path( "id" ).asText() );
        // renamed and saved since: it has its new name in the file
        id = id != null ? id : places.remove( functionId( x, n ) );
        ( (ObjectNode) x ).put( "id", id != null ? id : DocumentApplier.NEW + "f" + n );
        n++;
      }
    }
  }
}
