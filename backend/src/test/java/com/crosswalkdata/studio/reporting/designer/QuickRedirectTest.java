/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.parameters.DefaultParameterDefinition;
import org.pentaho.reporting.engine.classic.core.parameters.PlainParameter;

import java.io.ByteArrayInputStream;
import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** RD-14.5 (CWBA-385): a schedule on a converted Quick report prints the .prpt, with its values, or else the Quick report. */
public class QuickRedirectTest {
  public static final String XTABLE = "/home/suzy/Sales.xtable";
  public static final String PRPT = "/home/suzy/Sales.prpt";

  final Map<String, byte[]> files = new HashMap<>();
  final Map<String, Map<String, Serializable>> meta = new HashMap<>();
  IUnifiedRepository repo;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  /** A converted report: a title, a text parameter and a numbers parameter, as the converter makes them. */
  public static byte[] converted( String title ) throws Exception {
    MasterReport r = new MasterReport();
    r.setName( title );
    org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory label = new org.pentaho.reporting.engine.classic.core.elementfactory.LabelElementFactory();
    label.setText( title );
    label.setMinimumWidth( 400f );
    label.setMinimumHeight( 20f );
    r.getReportHeader().addElement( label.createElement() );
    DefaultParameterDefinition defs = new DefaultParameterDefinition();
    defs.addParameterDefinition( new PlainParameter( "f_region", String[].class ) );
    defs.addParameterDefinition( new PlainParameter( "f_year", Double.class ) );
    r.setParameterDefinition( defs );
    return DocumentWriter.write( r );
  }

  /** A repository holding files by path, with metadata; ids are paths. */
  public static IUnifiedRepository repository( Map<String, byte[]> files, Map<String, Map<String, Serializable>> meta ) {
    return (IUnifiedRepository) Proxy.newProxyInstance( QuickRedirectTest.class.getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
        case "getFileById":
          String path = a[ 0 ].toString();
          return files.containsKey( path ) ? new RepositoryFile.Builder( path, path.replaceAll( ".*/", "" ) ).path( path ).build() : null;
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( files.get( a[ 0 ].toString() ) ), "UTF-8", "application/zip" );
        case "getFileMetadata":
          return meta.getOrDefault( a[ 0 ].toString(), Map.of() );
        default:
          throw new AssertionError( "a schedule called " + m.getName() );
      }
    } );
  }

  /** Links the two files as a conversion does, with the checksum of the .xtable as it is now. */
  public static void link( Map<String, byte[]> files, Map<String, Map<String, Serializable>> meta ) {
    meta.put( XTABLE, new HashMap<>( Map.of( QuickMigration.CONVERTED_TO, PRPT ) ) );
    meta.put( PRPT, new HashMap<>( Map.of( QuickMigration.CONVERTED_FROM, XTABLE,
      QuickMigration.SOURCE_CHECKSUM, QuickMigration.checksum( files.get( XTABLE ) ) ) ) );
  }

  @BeforeEach
  void setUp() throws Exception {
    files.put( XTABLE, "{\"kind\":\"report\"}".getBytes() );
    files.put( PRPT, converted( "From the converted report" ) );
    repo = repository( files, meta );
  }

  @Test
  void aConvertedReportRunsWithTheSchedulesValues() {
    link( files, meta );
    MasterReport r = QuickRedirect.scheduled( repo, XTABLE, Map.of( "f_region", List.of( "East", "West" ), "f_year", List.of( "2025" ) ) );
    assertNotNull( r );
    assertEquals( "From the converted report", r.getName() );
    assertArrayEquals( new String[] { "East", "West" }, (Object[]) r.getParameterValues().get( "f_region" ) );
    assertEquals( 2025.0, r.getParameterValues().get( "f_year" ) );
    assertNotNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
  }

  @Test
  void otherwiseTheQuickReportRuns() throws Exception {
    // not converted
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    // linked one way only: a .xtable can't send its schedule to any file
    meta.put( XTABLE, new HashMap<>( Map.of( QuickMigration.CONVERTED_TO, PRPT ) ) );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    link( files, meta );
    // a value the .prpt has no parameter for (a filter that doesn't prompt), or can't take
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of( "f_status", List.of( "Shipped" ) ) ) );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of( "f_year", List.of( "soon" ) ) ) );
    // the .prpt is gone, or damaged
    files.put( PRPT, "not a report".getBytes() );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    files.remove( PRPT );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    // edited after it was converted: the .prpt lacks the edit, so the Quick report runs (CWBA-385 decision)
    files.put( PRPT, converted( "From the converted report" ) );
    link( files, meta );
    assertNotNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    files.put( XTABLE, "{\"kind\":\"report\",\"title\":\"edited\"}".getBytes() );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    // nor without a recorded checksum
    meta.get( PRPT ).remove( QuickMigration.SOURCE_CHECKSUM );
    assertNull( QuickRedirect.scheduled( repo, XTABLE, Map.of() ) );
    // not a Quick report's schedule
    assertNull( QuickRedirect.scheduled( repo, PRPT, Map.of() ) );
    assertNull( QuickRedirect.scheduled( repo, null, Map.of() ) );
  }
}
