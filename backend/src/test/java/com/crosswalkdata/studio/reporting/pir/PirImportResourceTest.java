/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.pir;

import org.junit.jupiter.api.Test;
import org.pentaho.studio.util.Json;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CWBA-174: importing a file or a folder; never overwriting; the original left as it was. */
class PirImportResourceTest {
  /** An in-memory repository: files by path, folders as a set. */
  static final class MemRepo implements PirImportResource.Repo {
    final Map<String, byte[]> files = new LinkedHashMap<>();
    final Set<String> folders = new TreeSet<>();

    @Override
    public Boolean isFolder( String path ) {
      return folders.contains( path ) ? Boolean.TRUE : files.containsKey( path ) ? Boolean.FALSE : null;
    }

    @Override
    public List<String> children( String folder ) {
      List<String> out = new ArrayList<>();
      files.keySet().forEach( p -> {
        if ( p.startsWith( folder + "/" ) && p.indexOf( '/', folder.length() + 1 ) < 0 ) {
          out.add( p );
        }
      } );
      folders.forEach( p -> {
        if ( p.startsWith( folder + "/" ) && p.indexOf( '/', folder.length() + 1 ) < 0 ) {
          out.add( p );
        }
      } );
      return out;
    }

    @Override
    public byte[] read( String path ) {
      return files.get( path );
    }

    @Override
    public boolean exists( String path ) {
      return files.containsKey( path ) || folders.contains( path );
    }

    @Override
    public void write( String path, byte[] bytes ) {
      if ( files.containsKey( path ) ) {
        throw new AssertionError( "overwrote " + path );
      }
      files.put( path, bytes );
    }
  }

  @Test
  @SuppressWarnings( "unchecked" )
  void folderImportConvertsEveryFileAndReportsEach() throws Exception {
    MemRepo repo = new MemRepo();
    repo.folders.add( "/home/suzy" );
    repo.folders.add( "/home/suzy/sub.prpti" ); // a folder with that name is not a report
    byte[] vendor = PirConverterTest.vendorSales();
    repo.files.put( "/home/suzy/Vendor Sales.prpti", vendor );
    repo.files.put( "/home/suzy/Vendor Sales.xtable", "{}".getBytes( StandardCharsets.UTF_8 ) ); // taken
    repo.files.put( "/home/suzy/broken.prpti", "nope".getBytes( StandardCharsets.UTF_8 ) );
    repo.files.put( "/home/suzy/readme.txt", new byte[ 0 ] );

    Map<String, Object> res = PirImportResource.run( Json.parse( "{\"path\":\"/home/suzy/\"}" ), repo, new PirConverter( PirConverterTest.MODELS ) );
    List<Map<String, Object>> files = (List<Map<String, Object>>) res.get( "files" );
    assertEquals( 2, files.size(), files.toString() );
    assertEquals( 1, res.get( "imported" ) );
    assertEquals( 1, res.get( "failed" ) );
    Map<String, Object> v = files.get( 1 );
    assertEquals( "imported", v.get( "status" ) );
    assertEquals( "/home/suzy/Vendor Sales (2).xtable", v.get( "target" ), "never overwrites" );
    assertEquals( "{}", new String( repo.files.get( "/home/suzy/Vendor Sales.xtable" ), StandardCharsets.UTF_8 ) );
    assertArrayEquals( vendor, repo.files.get( "/home/suzy/Vendor Sales.prpti" ), "the original is untouched" );
    assertEquals( "report", Json.parse( new String( repo.files.get( "/home/suzy/Vendor Sales (2).xtable" ), StandardCharsets.UTF_8 ) ).path( "kind" ).asText() );
    assertTrue( !( (List<String>) v.get( "mapped" ) ).isEmpty() );
    assertEquals( "failed", files.get( 0 ).get( "status" ) );
    assertTrue( ( (List<String>) files.get( 0 ).get( "notMapped" ) ).get( 0 ).contains( "not a readable" ) );
  }

  @Test
  void singleFileAndBadPaths() throws Exception {
    MemRepo repo = new MemRepo();
    repo.files.put( "/public/a.prpti", PirConverterTest.vendorSales() );
    repo.files.put( "/public/a.prpt", new byte[ 0 ] );
    Map<String, Object> res = PirImportResource.run( Json.parse( "{\"path\":\"/public/a.prpti\"}" ), repo, new PirConverter( PirConverterTest.MODELS ) );
    assertEquals( 1, res.get( "imported" ) );
    assertTrue( repo.files.containsKey( "/public/a.xtable" ) );
    PirConverter c = new PirConverter( PirConverterTest.MODELS );
    assertThrows( Json.BadRequest.class, () -> PirImportResource.run( Json.parse( "{\"path\":\"/public/a.prpt\"}" ), repo, c ) );
    assertThrows( Json.BadRequest.class, () -> PirImportResource.run( Json.parse( "{\"path\":\"/public/../etc\"}" ), repo, c ) );
    assertThrows( Json.BadRequest.class, () -> PirImportResource.run( Json.parse( "{\"path\":\"/nope\"}" ), repo, c ) );
    assertThrows( Json.BadRequest.class, () -> PirImportResource.run( Json.parse( "{\"path\":\"relative\"}" ), repo, c ) );
  }

  @Test
  @SuppressWarnings( "unchecked" )
  void uploadsConvertIntoAFolderWithoutStoringThePrpti() throws Exception {
    MemRepo repo = new MemRepo();
    repo.folders.add( "/home/suzy/Migrated" );
    String b64 = java.util.Base64.getEncoder().encodeToString( PirConverterTest.vendorSales() );
    Map<String, Object> res = PirImportResource.run( Json.parse( "{\"folder\":\"/home/suzy/Migrated\",\"files\":["
      + "{\"name\":\"Vendor Sales.prpti\",\"data\":\"" + b64 + "\"},{\"name\":\"bad.prpti\",\"data\":\"!!!\"}]}" ),
      repo, new PirConverter( PirConverterTest.MODELS ) );
    List<Map<String, Object>> files = (List<Map<String, Object>>) res.get( "files" );
    assertEquals( "Vendor Sales.prpti", files.get( 0 ).get( "file" ) );
    assertEquals( "/home/suzy/Migrated/Vendor Sales.xtable", files.get( 0 ).get( "target" ) );
    assertEquals( "failed", files.get( 1 ).get( "status" ) );
    assertTrue( ( (List<String>) files.get( 1 ).get( "notMapped" ) ).get( 0 ).contains( "base64" ) );
    assertEquals( Set.of( "/home/suzy/Migrated/Vendor Sales.xtable" ), repo.files.keySet(), "only the report is stored" );
    PirConverter c = new PirConverter( PirConverterTest.MODELS );
    for ( String bad : new String[] {
      "{\"folder\":\"/home/suzy/Migrated\",\"files\":[{\"name\":\"../x.prpti\",\"data\":\"\"}]}",
      "{\"folder\":\"/home/suzy/Migrated\",\"files\":[{\"name\":\"x.prpt\",\"data\":\"\"}]}",
      "{\"folder\":\"/home/suzy/Nope\",\"files\":[{\"name\":\"x.prpti\",\"data\":\"\"}]}",
      "{\"folder\":\"/home/suzy/Migrated\",\"files\":[]}" } ) {
      assertThrows( Json.BadRequest.class, () -> PirImportResource.run( Json.parse( bad ), repo, c ), bad );
    }
  }
}
