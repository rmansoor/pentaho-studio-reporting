package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IUserRoleListService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Data-access's transformation policy (review of data-access #31), applied to the web Report Designer's PDI data
 * sources (RD-13.1, CWBA-274) exactly as datasets apply it:
 * <ol>
 * <li>the transformation is in the folder administrators chose for datasets' transformations;</li>
 * <li>no one but administrators can change it (its permissions or a folder's it inherits);</li>
 * <li>it is the version an administrator approved (here: when an administrator last saved the data source);</li>
 * <li>steps that run code are refused unless administrators allowed them.</li>
 * </ol>
 * The settings are data-access's own ({@value #SETTINGS}), read here and never written, and used only while they and
 * their folder are administrator-only; otherwise the defaults apply (the default folder, code steps refused).
 *
 * <p>The plugins have separate class loaders, so this is a copy of data-access's checks, from
 * data-access master 9f29682b (core/src/main/java/org/pentaho/platform/dataaccess/dataset/source/TransformationPolicy.java,
 * TransformationSettings.java, TransformationFiles.java, RemoteFiles.climbs and dataset/SecureFiles.java). CWBA-695
 * moves the policy into a library both use.
 */
final class PdiPolicy {
  private static final Log LOG = LogFactory.getLog( PdiPolicy.class );
  /** data-access's SecureFiles.FOLDER and TransformationSettings.InRepository.NAME. */
  static final String SECURE_FOLDER = "/etc/datasets/secure";
  static final String SETTINGS = SECURE_FOLDER + "/transformations.json";
  /** data-access's TransformationSettings.DEFAULT_FOLDER. */
  static final String DEFAULT_FOLDER = "/public/datasets/transformations";
  static final int MAX_BYTES = 10 * 1024 * 1024;

  /**
   * Kettle step type ids that run code or other content. Copied from data-access master 9f29682b,
   * core/src/main/java/org/pentaho/platform/dataaccess/dataset/source/TransformationPolicy.java (CODE_STEPS); keep the
   * two the same until CWBA-695.
   */
  static final Set<String> CODE_STEPS = Set.of(
    "ExecProcess",          // Execute a process
    "UserDefinedJavaClass", // User Defined Java Class
    "Janino",               // User Defined Java Expression
    "ScriptValueMod",       // Modified JavaScript Value
    "ScriptValuesModDummy",
    "SCRIPT",               // Script (JSR-223)
    "SSH",                  // Run SSH commands
    "XSLT",                 // XSL transformation (extension functions can call Java)
    "RuleExecutor", "RuleAccumulator", // Drools rules
    "MetaInject", "TransExecutor", "JobExecutor", "Mapping", "SimpleMapping", "SingleThreader" // other transformations, jobs
  );

  /** The settings: {folder, allowCodeSteps}. */
  static final class Settings {
    final String folder;
    final boolean allowCodeSteps;

    Settings( String folder, boolean allowCodeSteps ) {
      this.folder = folder;
      this.allowCodeSteps = allowCodeSteps;
    }

    /** Whether a path is inside the folder (not the folder itself); data-access's TransformationSettings.holds. */
    boolean holds( String path ) {
      String f = folder == null ? "" : folder.trim().replaceAll( "/+$", "" );
      return !f.isEmpty() && path != null && path.startsWith( f + "/" ) && !climbs( path );
    }
  }

  /** What the server knows of a transformation file, read as the system (data-access's TransformationFiles). */
  interface Files {
    /** Its version (version id and when it last changed); null when there's no such file. */
    String stamp( String path );

    /** Who other than administrators could change the file; null when no one. */
    String writableByOthers( String path );
  }

  static Supplier<Settings> settings = PdiPolicy::fromRepository;
  static Files files = new InRepository();
  /** The file's content, read as the signed-in user; null when they can't read it. */
  static Function<String, byte[]> content = PdiPolicy::readAsUser;

  private PdiPolicy() {
  }

  /** Why the transformation at a path won't run (rules 1 to 3), or null; the stamp is the approved one. */
  static String fileReason( String path, String approved ) {
    Settings s = settings.get();
    if ( !s.holds( path ) ) {
      return "it isn't in " + s.folder + ", the folder administrators chose for transformations";
    }
    String others = files.writableByOthers( path );
    if ( others != null ) {
      return others + ". Only administrators may be able to change what the server runs";
    }
    String now = files.stamp( path );
    if ( now == null ) {
      return "there is no such file";
    }
    if ( approved == null || !now.equals( approved ) ) {
      return "it changed since an administrator saved this data source. An administrator reviews it and saves the data source again";
    }
    return null;
  }

  /** Why a transformation's content won't run (rule 4), or null. */
  static String codeReason( byte[] ktr ) throws IOException {
    if ( settings.get().allowCodeSteps ) {
      return null;
    }
    List<String> code = codeSteps( ktr );
    return code.isEmpty() ? null : "its steps " + String.join( ", ", code ) + " run code, which administrators haven't allowed";
  }

  /** The steps of a {@code .ktr} that run code, as "name (type)"; empty when none (data-access's codeSteps). */
  static List<String> codeSteps( byte[] ktr ) throws IOException {
    List<String> found = new ArrayList<>();
    NodeList steps = parse( ktr ).getElementsByTagName( "step" );
    for ( int i = 0; i < steps.getLength(); i++ ) {
      Element step = (Element) steps.item( i );
      String type = child( step, "type" );
      if ( type != null && CODE_STEPS.contains( type.trim() ) ) {
        found.add( child( step, "name" ) + " (" + type.trim() + ")" );
      }
    }
    return found;
  }

  private static String child( Element e, String tag ) {
    for ( org.w3c.dom.Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && tag.equals( n.getNodeName() ) ) {
        return n.getTextContent();
      }
    }
    return null;
  }

  /** XML without DTDs or external entities. */
  static Document parse( byte[] ktr ) throws IOException {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setXIncludeAware( false );
      f.setExpandEntityReferences( false );
      javax.xml.parsers.DocumentBuilder b = f.newDocumentBuilder();
      b.setErrorHandler( new org.xml.sax.helpers.DefaultHandler() {
        @Override
        public void fatalError( org.xml.sax.SAXParseException e ) throws org.xml.sax.SAXParseException {
          throw e;
        }
      } );
      return b.parse( new ByteArrayInputStream( ktr ) );
    } catch ( Exception e ) {
      throw new IOException( "The transformation couldn't be read: " + e.getMessage(), e );
    }
  }

  /** Whether a path climbs out of where it starts: a {@code ..} segment (either slash); data-access's RemoteFiles.climbs. */
  static boolean climbs( String path ) {
    if ( path == null ) {
      return false;
    }
    for ( String segment : path.replace( '\\', '/' ).split( "/" ) ) {
      if ( segment.trim().equals( ".." ) ) {
        return true;
      }
    }
    return false;
  }

  // ---- data-access's settings, read only

  private static Settings fromRepository() {
    try {
      return system( () -> read( PentahoSystem.get( IUnifiedRepository.class ) ) );
    } catch ( RuntimeException e ) {
      LOG.warn( "The transformation settings couldn't be read; the defaults apply (code steps refused)", e );
      return new Settings( DEFAULT_FOLDER, false );
    }
  }

  /** The settings as data-access keeps them, or the defaults when there are none or they aren't administrator-only. */
  static Settings read( IUnifiedRepository repo ) throws IOException {
    RepositoryFile f = repo.getFile( SETTINGS );
    if ( f == null ) {
      return new Settings( DEFAULT_FOLDER, false );
    }
    RepositoryFile folder = repo.getFile( SECURE_FOLDER );
    String role = adminRole();
    if ( !isAdminOnly( repo.getAcl( f.getId() ), role ) || folder == null || !isAdminOnly( repo.getAcl( folder.getId() ), role ) ) {
      // data-access's SecureFiles.read refuses it and its TransformationSettings use the defaults until an administrator saves
      LOG.warn( SETTINGS + " or its folder isn't administrator-only: the defaults apply" );
      return new Settings( DEFAULT_FOLDER, false );
    }
    try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
      JsonNode n = new ObjectMapper().readTree( new String( in.readNBytes( 64 * 1024 ), StandardCharsets.UTF_8 ) );
      String folderPath = n.path( "folder" ).isTextual() ? n.get( "folder" ).asText() : DEFAULT_FOLDER;
      return new Settings( folderPath, n.path( "allowCodeSteps" ).asBoolean( false ) );
    }
  }

  /** data-access's SecureFiles.isAdminOnly: owned by an administrator, nothing inherited, no entries but the administrator role's. */
  static boolean isAdminOnly( RepositoryFileAcl acl, String role ) {
    if ( acl == null || acl.isEntriesInheriting() || !adminOwner( acl.getOwner() ) ) {
      return false;
    }
    for ( RepositoryFileAce ace : acl.getAces() ) {
      RepositoryFileSid sid = ace.getSid();
      if ( sid.getType() != RepositoryFileSid.Type.ROLE || !role.equals( sid.getName() ) ) {
        return false;
      }
    }
    return true;
  }

  /** data-access's SecureFiles.adminOwner. */
  static boolean adminOwner( RepositoryFileSid owner ) {
    if ( owner == null || owner.getName() == null ) {
      return false;
    }
    String role = adminRole();
    if ( owner.getType() == RepositoryFileSid.Type.ROLE ) {
      return role.equals( owner.getName() );
    }
    if ( owner.getName().equals( bean( "singleTenantAdminUserName", "admin" ) ) || owner.getName().equals( bean( "repositoryAdminUsername", "pentahoRepoAdmin" ) ) ) {
      return true;
    }
    try {
      IUserRoleListService users = PentahoSystem.get( IUserRoleListService.class );
      List<String> roles = users == null ? null : users.getRolesForUser( null, owner.getName() );
      return roles != null && roles.contains( role );
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  static String adminRole() {
    return bean( "singleTenantAdminAuthorityName", "Administrator" );
  }

  private static String bean( String name, String fallback ) {
    String v = null;
    try {
      v = PentahoSystem.get( String.class, name, null );
    } catch ( RuntimeException e ) {
      // no such bean: the default
    }
    return v == null || v.isBlank() ? fallback : v;
  }

  /** data-access's TransformationFiles.InRepository. */
  static final class InRepository implements Files {
    @Override
    public String stamp( String path ) {
      return system( () -> stamp( PentahoSystem.get( IUnifiedRepository.class ), path ) );
    }

    static String stamp( IUnifiedRepository repo, String path ) {
      RepositoryFile f = repo.getFile( path );
      if ( f == null || f.isFolder() ) {
        return null;
      }
      long changed = f.getLastModifiedDate() != null ? f.getLastModifiedDate().getTime() : f.getCreatedDate() != null
        ? f.getCreatedDate().getTime() : 0;
      return ( f.getVersionId() == null ? "-" : f.getVersionId().toString() ) + "@" + changed;
    }

    @Override
    public String writableByOthers( String path ) {
      return system( () -> writableByOthers( PentahoSystem.get( IUnifiedRepository.class ), path, adminRole() ) );
    }

    static String writableByOthers( IUnifiedRepository repo, String path, String adminRole ) {
      String at = path;
      while ( at != null ) {
        RepositoryFile f = repo.getFile( at );
        if ( f == null ) {
          return "no file or folder " + at;
        }
        RepositoryFileAcl acl = repo.getAcl( f.getId() );
        for ( RepositoryFileAce ace : acl.getAces() ) {
          RepositoryFileSid sid = ace.getSid();
          boolean admin = sid.getType() == RepositoryFileSid.Type.ROLE && adminRole.equals( sid.getName() );
          if ( !admin && ( ace.getPermissions().contains( RepositoryFilePermission.WRITE )
            || ace.getPermissions().contains( RepositoryFilePermission.ALL ) ) ) {
            return ( sid.getType() == RepositoryFileSid.Type.ROLE ? "the role " : "" ) + sid.getName() + " may write " + at;
          }
        }
        if ( !acl.isEntriesInheriting() || "/".equals( at ) ) {
          return null;
        }
        int slash = at.lastIndexOf( '/' );
        at = slash <= 0 ? "/" : at.substring( 0, slash );
      }
      return null;
    }
  }

  private static byte[] readAsUser( String path ) {
    try {
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class, PentahoSessionHolder.getSession() );
      RepositoryFile f = repo == null ? null : repo.getFile( path );
      if ( f == null || f.isFolder() || f.getFileSize() > MAX_BYTES ) {
        return null;
      }
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        return in.readNBytes( MAX_BYTES + 1 );
      }
    } catch ( Exception e ) {
      return null;
    }
  }

  private static <T> T system( Callable<T> work ) {
    try {
      return SecurityHelper.getInstance().runAsSystem( work );
    } catch ( RuntimeException e ) {
      throw e;
    } catch ( Exception e ) {
      throw new IllegalStateException( e.getMessage(), e );
    }
  }
}
