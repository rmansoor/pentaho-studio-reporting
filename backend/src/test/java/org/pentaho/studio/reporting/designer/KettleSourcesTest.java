package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.studio.pdi.TransformationFiles;
import org.pentaho.studio.pdi.TransformationRules;
import org.pentaho.studio.pdi.fixtures.PolicyFixtures;
import org.pentaho.studio.reporting.sources.JdbcPolicy;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-13.1 (CWBA-274): the PDI data source under data-access's transformation policy. */
class KettleSourcesTest {
  static final String ADMINISTER_SECURITY = "org.pentaho.security.administerSecurity";
  static final String FOLDER = "/public/datasets/transformations";
  static final String CITIES = FOLDER + "/cities.ktr";
  static final String SCRIPT = FOLDER + "/script.ktr";

  /** A transformation: three rows of CITY from Generate Rows, read from the step "out". */
  static String ktr( String extraStep ) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><transformation><info><name>cities</name></info>"
      + "<order><hop><from>gen</from><to>out</to><enabled>Y</enabled></hop></order>"
      + "<step><name>gen</name><type>RowGenerator</type><distribute>Y</distribute><copies>1</copies><limit>3</limit>"
      + "<fields><field><name>CITY</name><type>String</type><format/><currency/><decimal/><group/><nullif>Lisbon</nullif>"
      + "<length>-1</length><precision>-1</precision><set_empty_string>N</set_empty_string></field></fields></step>"
      + "<step><name>out</name><type>Dummy</type><distribute>Y</distribute><copies>1</copies></step>"
      + extraStep + "</transformation>";
  }

  final Map<String, byte[]> repo = new HashMap<>();
  final Map<String, String> stamps = new HashMap<>();
  final Map<String, String> writers = new HashMap<>();
  boolean allowCode;
  /** Whether the signed-in user has Administer Security, as the server's run check asks it. */
  boolean callerAdministers = true;
  IPentahoObjectRegistration authorization;

  @BeforeAll
  static void boot() throws Exception {
    ClassicEngineBoot.getInstance().start();
    org.pentaho.di.core.KettleEnvironment.init( false );
  }

  @BeforeEach
  void policy() {
    ConnectionRules.policy = JdbcPolicy::defaults;
    ConnectionRules.mayWriteQueries = () -> true;
    ConnectionRules.admin = () -> true;
    ConnectionRules.approvedJndi = n -> false;
    repo.put( CITIES, ktr( "" ).getBytes( StandardCharsets.UTF_8 ) );
    stamps.put( CITIES, "1@100" );
    repo.put( SCRIPT, ktr( "<step><name>js</name><type>ScriptValueMod</type></step>" ).getBytes( StandardCharsets.UTF_8 ) );
    stamps.put( SCRIPT, "1@100" );
    PdiPolicy.settings = () -> new TransformationRules( FOLDER, allowCode );
    PdiPolicy.files = new TransformationFiles() {
      @Override
      public String stamp( String path ) {
        return stamps.get( path );
      }

      @Override
      public String writableByOthers( String path ) {
        return writers.get( path );
      }
    };
    PdiPolicy.content = repo::get;
    // The server runs a report's transformation only for an administrator when the report isn't a repository
    // file (as here: the reports are parsed from bytes), and asks the platform's authorization policy.
    authorization = PentahoSystem.registerObject( (IAuthorizationPolicy) java.lang.reflect.Proxy.newProxyInstance(
      getClass().getClassLoader(), new Class<?>[] { IAuthorizationPolicy.class },
      ( p, m, a ) -> m.getName().equals( "isAllowed" ) ? callerAdministers && ADMINISTER_SECURITY.equals( a[ 0 ] ) : null ),
      IAuthorizationPolicy.class );
  }

  @AfterEach
  void ended() {
    ConnectionRules.admin = () -> false;
    PdiPolicy.settings = () -> TransformationRules.defaults();
    PdiPolicy.content = p -> null;
    authorization.remove();
  }

  static ObjectNode pdiSource( JsonNode doc ) {
    for ( JsonNode s : doc.at( "/report/dataSources" ) ) {
      if ( KettleSources.TYPE.equals( s.path( "class" ).asText() ) ) {
        return (ObjectNode) s;
      }
    }
    return null;
  }

  /** A blank report with a new PDI source on a transformation, saved as an administrator. */
  byte[] withSource( String file ) throws Exception {
    byte[] blank = BlankReport.create( "Pdi" );
    ObjectNode doc = DocumentSaveTest.doc( blank );
    ObjectNode s = ( (ArrayNode) doc.at( "/report/dataSources" ) ).addObject().put( "id", "new:k" ).put( "class", KettleSources.TYPE ).put( "label", "PDI" );
    s.putArray( "queries" ).add( "Cities" );
    ObjectNode q = s.putObject( "pdi" ).putObject( "queries" ).putObject( "Cities" ).put( "file", file ).put( "step", "out" );
    q.putArray( "arguments" ).add( "[CITY]" );
    q.putArray( "parameters" ).addObject().put( "name", "REGION" ).put( "formula", "=\"EMEA\"" );
    doc.with( "report" ).put( "query", "Cities" );
    return DocumentSave.save( blank, doc );
  }

  @Test
  void aCompliantTransformationRuns() throws Exception {
    byte[] saved = withSource( CITIES );
    ObjectNode s = pdiSource( DocumentSaveTest.doc( saved ) );
    assertTrue( s.get( "editable" ).asBoolean() );
    assertEquals( CITIES, s.at( "/pdi/queries/Cities/file" ).asText() );
    assertEquals( "out", s.at( "/pdi/queries/Cities/step" ).asText() );
    assertEquals( "=[CITY]", s.at( "/pdi/queries/Cities/arguments/0" ).asText() );
    assertEquals( "REGION", s.at( "/pdi/queries/Cities/parameters/0/name" ).asText() );
    MasterReport r = DocumentIO.parse( saved );
    assertEquals( "{\"" + CITIES + "\":\"1@100\"}", r.getAttribute( KettleSources.NAMESPACE, KettleSources.APPROVED ) );
    String rows = DesignerFields.preview( r, "Cities", 10 ).toString();
    assertTrue( rows.contains( "Lisbon" ), rows );
    String fields = DesignerFields.fields( r, 10000, "Cities" ).toString();
    assertTrue( fields.contains( "CITY" ), fields );
    // the server's run check still applies: without Administer Security an unsaved report's transformation doesn't run
    callerAdministers = false;
    rows = DesignerFields.preview( r, "Cities", 10 ).toString();
    assertFalse( rows.contains( "Lisbon" ), rows );
  }

  @Test
  void aNonCompliantTransformationIsRefused() throws Exception {
    // a code step, outside the folder, writable by others: not saved
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> withSource( SCRIPT ) ).getMessage().contains( "run code" ) );
    repo.put( "/public/other/cities.ktr", repo.get( CITIES ) );
    stamps.put( "/public/other/cities.ktr", "1@1" );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> withSource( "/public/other/cities.ktr" ) ).getMessage().contains( "isn't in" ) );
    writers.put( CITIES, "the role Authenticated may write " + FOLDER );
    assertTrue( assertThrows( DocumentApplier.Refused.class, () -> withSource( CITIES ) ).getMessage().contains( "Authenticated" ) );
    writers.clear();

    // saved compliant; then changed since an administrator approved it: not run
    byte[] saved = withSource( CITIES );
    stamps.put( CITIES, "2@200" );
    String rows = DesignerFields.preview( DocumentIO.parse( saved ), "Cities", 10 ).toString();
    assertFalse( rows.contains( "Lisbon" ), rows );
    // its content now has a code step: not run even at the approved version
    stamps.put( CITIES, "1@100" );
    repo.put( CITIES, repo.get( SCRIPT ) );
    rows = DesignerFields.preview( DocumentIO.parse( saved ), "Cities", 10 ).toString();
    assertFalse( rows.contains( "Lisbon" ), rows );
    // allowed by administrators: runs
    allowCode = true;
    repo.put( CITIES, ktr( "" ).getBytes( StandardCharsets.UTF_8 ) );
    rows = DesignerFields.preview( DocumentIO.parse( saved ), "Cities", 10 ).toString();
    assertTrue( rows.contains( "Lisbon" ), rows );
  }

  @Test
  void onlyAdministratorsChangeOne() throws Exception {
    byte[] saved = withSource( CITIES );
    ConnectionRules.admin = () -> false;
    ObjectNode doc = DocumentSaveTest.doc( saved );
    ObjectNode s = pdiSource( doc );
    assertFalse( s.get( "editable" ).asBoolean() );
    assertEquals( KettleSources.ADMINS, s.get( "readOnly" ).asText() );
    ( (ObjectNode) s.at( "/pdi/queries/Cities" ) ).put( "step", "gen" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( saved, doc ) );
    // nor approve a version by hand
    ObjectNode again = DocumentSaveTest.doc( saved );
    ( (ObjectNode) again.at( "/report/attributes" ) ).with( KettleSources.NAMESPACE ).put( KettleSources.APPROVED, "{\"" + CITIES + "\":\"2@200\"}" );
    assertThrows( DocumentApplier.Refused.class, () -> DocumentSave.save( saved, again ) );
    // nor add one
    assertThrows( DocumentApplier.Refused.class, () -> withSource( CITIES ) );
    // other edits of the report still save, and keep the approval
    ObjectNode title = DocumentSaveTest.doc( saved );
    title.with( "report" ).put( "queryLimit", 50 );
    byte[] other = DocumentSave.save( saved, title );
    assertEquals( "{\"" + CITIES + "\":\"1@100\"}", DocumentIO.parse( other ).getAttribute( KettleSources.NAMESPACE, KettleSources.APPROVED ) );
  }

  @Test
  void pathsAreChecked() {
    for ( String bad : new String[] { "", "cities.ktr", "file:/tmp/c.ktr", "http://x/c.ktr", FOLDER + "/../c.ktr", "//host/c.ktr", FOLDER + "/c.xml", FOLDER + "//c.ktr" } ) {
      assertNotNull( KettleSources.pathReason( bad ), bad );
    }
    assertNull( KettleSources.pathReason( CITIES ) );
  }

  @Test
  void theCodeStepListIsDataAccesss() {
    assertEquals( 16, PdiPolicy.CODE_STEPS.size() );
    assertTrue( PdiPolicy.CODE_STEPS.containsAll( java.util.List.of( "ExecProcess", "UserDefinedJavaClass", "ScriptValueMod", "SCRIPT", "TransExecutor", "MetaInject" ) ) );
  }

  /**
   * CWBA-695: on studio-common's shared .ktr fixtures this plugin reaches the verdict data-access reaches: the same
   * code steps refused, and the same files refused as unreadable (no DTDs, no external entities).
   */
  @Test
  void theSharedFixturesGetTheSharedVerdicts() throws Exception {
    java.util.Map<String, PolicyFixtures.Verdict> verdicts = PolicyFixtures.verdicts();
    assertTrue( verdicts.size() >= 7 );
    for ( java.util.Map.Entry<String, PolicyFixtures.Verdict> e : verdicts.entrySet() ) {
      byte[] ktr = PolicyFixtures.ktr( e.getKey() );
      PolicyFixtures.Verdict v = e.getValue();
      if ( v.unreadable ) {
        org.junit.jupiter.api.Assertions.assertThrows( java.io.IOException.class, () -> PdiPolicy.codeReason( ktr ), e.getKey() );
      } else if ( v.codeSteps.isEmpty() ) {
        assertNull( PdiPolicy.codeReason( ktr ), e.getKey() );
      } else {
        assertEquals( "its steps " + String.join( ", ", v.codeSteps ) + " run code, which administrators haven't allowed",
          PdiPolicy.codeReason( ktr ), e.getKey() );
      }
    }
  }
}
