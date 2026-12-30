/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import com.crosswalkdata.studio.reporting.designer.DesignerPreviewResource.Answer;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-262: converting a Quick report makes a new .prpt and touches nothing else. */
class QuickReportResourceTest {
  private static final String REPORT = "/home/suzy/Sales.xtable";
  private static final String TARGET = "/home/suzy/Sales.prpt";

  private final Map<String, String> files = new HashMap<>();
  private final List<String> written = new ArrayList<>();
  private boolean mayCreate = true;
  private int conversions;
  private QuickReportResource resource;

  @BeforeEach
  void repository() {
    files.put( "/home/suzy", null ); // a folder
    files.put( REPORT, "{\"kind\":\"report\",\"columns\":[{\"column\":\"S\",\"caption\":\"Sales\",\"rules\":[{\"kind\":\"rank\"}]}]}" );
    IUnifiedRepository repo = (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) -> {
      switch ( m.getName() ) {
        case "getFile":
          return !files.containsKey( a[ 0 ] ) ? null : new RepositoryFile.Builder( a[ 0 ].toString(), a[ 0 ].toString().replaceAll( ".*/", "" ) )
            .path( a[ 0 ].toString() ).folder( files.get( a[ 0 ] ) == null ).build();
        case "getDataForRead":
          return new SimpleRepositoryFileData( new ByteArrayInputStream( files.get( a[ 0 ] ).getBytes( StandardCharsets.UTF_8 ) ), "UTF-8", "application/json" );
        case "getReservedChars":
          return List.of( '/', ':', '*' );
        case "createFile":
          if ( !mayCreate ) {
            throw new UnifiedRepositoryAccessDeniedException( "no" );
          }
          RepositoryFile f = (RepositoryFile) a[ 1 ];
          written.add( a[ 0 ] + "/" + f.getName() + " = " + new String( ( (SimpleRepositoryFileData) a[ 2 ] ).getInputStream().readAllBytes(), StandardCharsets.UTF_8 ) );
          return new RepositoryFile.Builder( "new", f.getName() ).path( a[ 0 ] + "/" + f.getName() ).build();
        default:
          throw new AssertionError( "the conversion called " + m.getName() );
      }
    } );
    resource = new QuickReportResource( file -> {
      conversions++;
      return "converted".getBytes( StandardCharsets.UTF_8 );
    }, () -> repo );
  }

  private Answer convert( String path, String target ) {
    return resource.convert( Json.MAPPER.createObjectNode().put( "path", path ).put( "target", target ).toString() );
  }

  @Test
  void theNotesComeBeforeAnythingIsRunOrWritten() {
    Answer a = resource.notes( REPORT );
    assertEquals( 200, a.status() );
    assertTrue( a.body().at( "/notes/0" ).asText().startsWith( "Top/bottom formatting on Sales" ), a.body().toString() );
    assertEquals( 0, conversions );
    assertEquals( List.of(), written );
  }

  @Test
  void aNewReportIsCreatedAndTheQuickReportIsLeftAlone() {
    Answer a = convert( REPORT, TARGET );
    assertEquals( 200, a.status(), a.body().toString() );
    assertEquals( TARGET, a.body().get( "path" ).asText() );
    assertEquals( List.of( TARGET + " = converted" ), written );
  }

  @Test
  void aFileThatIsThereIsNeverReplaced() {
    files.put( TARGET, "edited in the Designer" );
    assertEquals( 409, convert( REPORT, TARGET ).status() );
    assertEquals( 0, conversions );
    assertEquals( List.of(), written );
  }

  @Test
  void whatCannotBeConvertedIsRefused() {
    files.put( "/home/suzy/Board.xtable", "{\"kind\":\"dashboard\"}" );
    files.put( "/home/suzy/Broken.xtable", "{" );
    assertEquals( 400, convert( "/home/suzy/Board.xtable", TARGET ).status() );
    assertEquals( 400, convert( "/home/suzy/Broken.xtable", TARGET ).status() );
    assertEquals( 400, convert( "/home/suzy/Sales.xboard", TARGET ).status() );
    assertEquals( 400, convert( REPORT, "/home/suzy/Copy.xtable" ).status() );
    assertEquals( 400, convert( REPORT, "/home/suzy/../admin/Sales.prpt" ).status() );
    assertEquals( 400, convert( REPORT, "/home/suzy/a:b.prpt" ).status() );
    assertEquals( 404, convert( "/home/admin/Hidden.xtable", TARGET ).status() );
    assertEquals( 404, convert( REPORT, "/home/nowhere/Sales.prpt" ).status() );
    assertEquals( 404, resource.notes( "/home/admin/Hidden.xtable" ).status() );
    assertEquals( 0, conversions );
    mayCreate = false;
    assertEquals( 403, convert( REPORT, TARGET ).status() );
    assertEquals( List.of(), written );
  }

  @Test
  void whatTheReportItselfGetsWrongIsSaid() {
    QuickReportResource r = new QuickReportResource( file -> {
      throw new Json.BadRequest( "Sub-report not found (or not readable): /x.xtable" );
    }, () -> (IUnifiedRepository) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { IUnifiedRepository.class }, ( p, m, a ) ->
      "getFile".equals( m.getName() ) ? TARGET.equals( a[ 0 ] ) ? null : new RepositoryFile.Builder( "1", "x" ).path( "/x" ).folder( !REPORT.equals( a[ 0 ] ) ).build()
        : "getReservedChars".equals( m.getName() ) ? List.of() : new SimpleRepositoryFileData( new ByteArrayInputStream( files.get( REPORT ).getBytes( StandardCharsets.UTF_8 ) ), "UTF-8", "x" ) ) );
    Answer a = r.convert( Json.MAPPER.createObjectNode().put( "path", REPORT ).put( "target", TARGET ).toString() );
    assertEquals( 400, a.status() );
    assertTrue( a.body().get( "error" ).asText().startsWith( "Sub-report not found" ) );
  }
}
