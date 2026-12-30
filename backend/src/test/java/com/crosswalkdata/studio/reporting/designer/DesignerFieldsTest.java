/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.core.TableDataFactory;
import org.pentaho.reporting.engine.classic.core.function.FormulaExpression;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;
import com.crosswalkdata.studio.reporting.designer.layout.ReportCache;

import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** RD-1.9 (CWBA-238): the report's fields, and the rules for running its query from the designer (review of #48). */
class DesignerFieldsTest {
  static final AtomicBoolean RAN = new AtomicBoolean();
  static final AtomicBoolean CANCELLED = new AtomicBoolean();
  static final AtomicBoolean INTERRUPTED = new AtomicBoolean();

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @AfterEach
  void reset() {
    DesignerFields.queryable = DesignerFields.QUERYABLE::contains;
    RAN.set( false );
    CANCELLED.set( false );
    INTERRUPTED.set( false );
  }

  static TableModel table() {
    DefaultTableModel t = new DefaultTableModel( new Object[] { "NAME", "AMOUNT", "DAY" }, 0 ) {
      @Override
      public Class<?> getColumnClass( int c ) {
        return new Class<?>[] { String.class, Integer.class, java.util.Date.class }[ c ];
      }
    };
    t.addRow( new Object[] { "a", 1, new java.util.Date() } );
    return t;
  }

  static MasterReport report( TableDataFactory df ) {
    MasterReport r = new MasterReport();
    df.addTable( "q", table() );
    r.setDataFactory( df );
    r.setQuery( "q" );
    FormulaExpression total = new FormulaExpression();
    total.setName( "Total" );
    total.setFormula( "=[AMOUNT] * 2" );
    r.addExpression( total );
    DefaultParameterDefinition params = new DefaultParameterDefinition();
    params.addParameterDefinition( new PlainParameter( "Region", String.class ) );
    r.setParameterDefinition( params );
    return r;
  }

  static Map<String, JsonNode> byName( ObjectNode out ) {
    Map<String, JsonNode> m = new HashMap<>();
    out.get( "fields" ).forEach( f -> m.put( f.get( "name" ).asText(), f ) );
    return m;
  }

  @Test
  void columnsFunctionsAndParametersWithTheirTypes() throws Exception {
    ObjectNode out = DesignerFields.fields( report( new TableDataFactory() ) );
    Map<String, JsonNode> f = byName( out );
    assertEquals( "java.lang.String", f.get( "NAME" ).get( "type" ).asText() );
    assertEquals( "java.lang.Integer", f.get( "AMOUNT" ).get( "type" ).asText() );
    assertEquals( "java.util.Date", f.get( "DAY" ).get( "type" ).asText() );
    assertEquals( "table", f.get( "NAME" ).get( "source" ).asText() );
    assertEquals( "expression", f.get( "Total" ).get( "source" ).asText() );
    assertEquals( "parameter", f.get( "Region" ).get( "source" ).asText() );
    assertTrue( f.keySet().stream().noneMatch( n -> n.startsWith( "::column::" ) ), "no column aliases: " + f.keySet() );
    // RD-4.3: the system values the engine maps, labelled
    assertEquals( "environment", f.get( "env::username" ).get( "source" ).asText() );
    assertEquals( "User name", f.get( "env::username" ).get( "label" ).asText() );
    assertEquals( "User's roles, comma separated", f.get( "env::roles" ).get( "label" ).asText() );
    assertTrue( f.keySet().stream().filter( n -> n.startsWith( "env::" ) ).allMatch( n -> SystemValues.label( n ) != null ), f.keySet().toString() );
    assertFalse( out.has( "error" ) );
  }

  /** Columns described as a Metadata query's are: the id is the field's name, the model has the name people read. */
  private static final class DescribedTable extends DefaultTableModel implements org.pentaho.reporting.engine.classic.core.MetaTableModel {
    private DescribedTable() {
      super( new Object[] { "LC_ENCOUNTER_TOTAL_CHARGES_SUM", "PLAIN" }, 0 );
    }

    @Override
    public org.pentaho.reporting.engine.classic.core.wizard.DataAttributes getColumnAttributes( int column ) {
      var a = new org.pentaho.reporting.engine.classic.core.wizard.DefaultDataAttributes();
      if ( column == 0 ) {
        a.setMetaAttribute( org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactoryModule.META_DOMAIN, "name",
          org.pentaho.reporting.engine.classic.extensions.datasources.pmd.types.LocalizedStringConceptMapper.INSTANCE,
          new org.pentaho.metadata.model.concept.types.LocalizedString( java.util.Locale.getDefault().toString(), "Total Charges" ) );
      }
      return a;
    }

    @Override
    public org.pentaho.reporting.engine.classic.core.wizard.DataAttributes getCellDataAttributes( int row, int column ) {
      return getColumnAttributes( column );
    }

    @Override
    public boolean isCellDataAttributesSupported() {
      return false;
    }

    @Override
    public org.pentaho.reporting.engine.classic.core.wizard.DataAttributes getTableAttributes() {
      return org.pentaho.reporting.engine.classic.core.wizard.EmptyDataAttributes.INSTANCE;
    }
  }

  /** CWBA-432: the field list and a dropped field's header show the model's name, not its id. */
  @Test
  void metadataColumnsHaveTheModelsNames() throws Exception {
    MasterReport r = report( new TableDataFactory() );
    r.setDataFactory( new TableDataFactory( "q", new DescribedTable() ) );
    Map<String, JsonNode> f = byName( DesignerFields.fields( r ) );
    assertEquals( "Total Charges", f.get( "LC_ENCOUNTER_TOTAL_CHARGES_SUM" ).path( "label" ).asText(), f.toString() );
    assertFalse( f.get( "PLAIN" ).has( "label" ) );
  }

  /** A data source the designer must not run: a scripting type (the name is what marks it restricted). */
  public static class ScriptableTestDataFactory extends TableDataFactory {
    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      RAN.set( true );
      return super.queryData( query, parameters );
    }
  }

  /** A type not on the allow-list (also: a subclass of an allowed type isn't allowed). */
  public static class CustomTestDataFactory extends ScriptableTestDataFactory {
  }

  @Test
  void restrictedAndUnknownSourcesAreNeverRun() throws Exception {
    for ( TableDataFactory df : new TableDataFactory[] { new ScriptableTestDataFactory(), new CustomTestDataFactory() } ) {
      ObjectNode out = DesignerFields.fields( report( df ) );
      assertFalse( RAN.get(), df.getClass().getSimpleName() + " was run" );
      assertFalse( byName( out ).containsKey( "NAME" ), "its columns aren't listed" );
      assertTrue( byName( out ).containsKey( "Total" ) && byName( out ).containsKey( "Region" ), "functions and parameters still are" );
      String note = out.get( "notes" ).get( 0 ).asText();
      assertTrue( note.contains( df.getClass().getSimpleName() ), note );
      assertTrue( df instanceof CustomTestDataFactory ? note.contains( "doesn't run this type" ) : note.contains( "scripts" ), note );
    }
  }

  /** A data source that hangs until it is cancelled or interrupted. */
  public static class SlowTestDataFactory extends TableDataFactory {
    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TableDataFactory.class.getName() );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      RAN.set( true );
      try {
        Thread.sleep( 60_000 );
      } catch ( InterruptedException e ) {
        INTERRUPTED.set( true );
      }
      return super.queryData( query, parameters );
    }

    @Override
    public void cancelRunningQuery() {
      CANCELLED.set( true );
    }

    @Override
    public SlowTestDataFactory derive() {
      return (SlowTestDataFactory) super.derive();
    }
  }

  @Test
  void aSlowQueryIsStoppedAtTheTimeLimit() throws Exception {
    DesignerFields.queryable = c -> c.equals( SlowTestDataFactory.class.getName() );
    long t = System.nanoTime();
    ObjectNode out = DesignerFields.fields( report( new SlowTestDataFactory() ), 700 );
    long ms = ( System.nanoTime() - t ) / 1_000_000;
    assertTrue( ms < 5_000, "answered in " + ms + " ms" );
    assertTrue( out.get( "error" ).asText().contains( "took longer than" ), out.toString() );
    assertTrue( RAN.get() && CANCELLED.get(), "the query was cancelled" );
    for ( int i = 0; i < 50 && !INTERRUPTED.get(); i++ ) {
      Thread.sleep( 20 );
    }
    assertTrue( INTERRUPTED.get(), "and its thread interrupted" );
    assertTrue( DesignerFields.TIMEOUT_SECONDS <= 30, "a hard limit even when the report sets none" );
  }

  /** A data source whose failure message holds connection details. */
  public static class FailingTestDataFactory extends TableDataFactory {
    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TableDataFactory.class.getName() );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      throw new ReportDataFactoryException( "Cannot connect to jdbc:postgresql://db.internal.example:5432/finance as svc_reports: SELECT * FROM salaries" );
    }
  }

  @Test
  void failuresAreGeneric() throws Exception {
    DesignerFields.queryable = c -> c.equals( FailingTestDataFactory.class.getName() );
    ObjectNode out = DesignerFields.fields( report( new FailingTestDataFactory() ) );
    String error = out.get( "error" ).asText();
    assertTrue( error.matches( ".*\\(error [0-9a-f]{8}\\)" ), error );
    for ( String secret : new String[] { "jdbc", "db.internal", "svc_reports", "SELECT", "salaries", "5432" } ) {
      assertFalse( error.contains( secret ), secret + " leaked: " + error );
    }
  }

  @Test
  void answersAreKeptPerUserFileAndVersion() {
    assertNotEquals( ReportCache.key( "alice", "/a.prpt", "1" ), ReportCache.key( "bob", "/a.prpt", "1" ) );
    assertNotEquals( ReportCache.key( "alice", "/a.prpt", "1" ), ReportCache.key( "alice", "/a.prpt", "2" ) );
  }

  @Test
  void theOnlyInputsAreThePathOfTheStoredFileAndOneOfItsQueries() {
    Method[] endpoints = java.util.Arrays.stream( DesignerFieldsResource.class.getDeclaredMethods() )
      .filter( m -> m.isAnnotationPresent( jakarta.ws.rs.GET.class ) || m.isAnnotationPresent( jakarta.ws.rs.POST.class )
        || m.isAnnotationPresent( jakarta.ws.rs.PUT.class ) ).toArray( Method[]::new );
    assertEquals( 5, endpoints.length, "the field list, the preview (RD-3.1), the SQL editor's test run (RD-3.2), the parameter preview (RD-4.2) "
      + "and the field list after a Quick change (CWBA-384)" );
    for ( Method m : endpoints ) {
      if ( m.isAnnotationPresent( jakarta.ws.rs.POST.class ) ) {
        // the test run {path, source, query, text} and the parameter preview {path, parameters, values}: the
        // connections and queries are always the stored file's. The one exception is a Quick change that isn't saved
        // (settings): off by default, only for who may save the report, and another query only with the Write Report
        // Queries permission (QuickResourceTest, QuickBaseTest)
        jakarta.ws.rs.Path at = m.getAnnotation( jakarta.ws.rs.Path.class );
        assertTrue( at == null ? "fieldsOf".equals( m.getName() ) : java.util.Set.of( "test", "parameters" ).contains( at.value() ) );
        assertEquals( 1, m.getParameterCount() );
        continue;
      }
      // RD-6.1: and which of the stored file's sub-reports (by document id), never anything from the browser to run
      assertEquals( 3, m.getParameterCount(), "taking only the path, a query name and a sub-report" );
      assertEquals( "path", m.getParameters()[ 0 ].getAnnotation( jakarta.ws.rs.QueryParam.class ).value() );
      assertEquals( "query", m.getParameters()[ 1 ].getAnnotation( jakarta.ws.rs.QueryParam.class ).value() );
      assertEquals( "report", m.getParameters()[ 2 ].getAnnotation( jakarta.ws.rs.QueryParam.class ).value() );
    }
  }


}
