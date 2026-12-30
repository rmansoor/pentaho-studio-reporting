/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CWBA-528: the unpacked size of a .prpt is limited before the engine reads it. The files used here are made in the
 * test: a sample report with extra entries added.
 */
class PrptLimitsTest {
  static final File INVOICE = new File( DocumentReaderTest.CORPUS, "Production Reports/Invoice Statements.prpt" );
  static final int MB = 1024 * 1024;

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @AfterEach
  void clear() {
    System.clearProperty( PrptLimits.UNPACKED_MB );
    System.clearProperty( PrptLimits.ENTRIES );
    System.clearProperty( PrptLimits.RATIO );
  }

  @Test
  void everySampleIsWellUnderTheDefaults() throws Exception {
    List<Path> all;
    try ( Stream<Path> s = Files.walk( DocumentReaderTest.CORPUS.toPath().getParent() ) ) {
      all = s.filter( p -> p.toString().endsWith( ".prpt" ) ).collect( Collectors.toList() );
    }
    assertTrue( all.size() > 30, "the samples are there: " + all.size() );
    PrptLimits limits = PrptLimits.configured();
    for ( Path p : all ) {
      limits.check( Files.readAllBytes( p ) );
    }
  }

  @Test
  void aReportWithImagesStillOpens() throws Exception {
    MasterReport r = DocumentIO.parse( Files.readAllBytes( INVOICE.toPath() ) );
    assertNotNull( r );
    // a report with 40 MB of pictures (packed already, so they unpack to their packed size) is under both limits
    byte[] big = withEntries( INVOICE, 40, "resources/photo%d.jpg", MB, false, false );
    assertTrue( big.length < DocumentIO.MAX_BYTES );
    assertNotNull( DocumentIO.parse( big ) );
  }

  @Test
  void justUnderAndJustOverTheUnpackedSize() throws Exception {
    System.setProperty( PrptLimits.UNPACKED_MB, "2" );
    long sample = unpacked( INVOICE );
    int room = (int) ( 2L * MB - sample );
    byte[] under = withEntries( INVOICE, 1, "resources/fill%d.bin", room, false, false );
    assertNotNull( DocumentIO.parse( under ), "exactly at the limit opens" );

    byte[] over = withEntries( INVOICE, 1, "resources/fill%d.bin", room + 1, false, false );
    PrptLimits.TooLarge e = assertThrows( PrptLimits.TooLarge.class, () -> DocumentIO.parse( over ) );
    assertEquals( "The report is larger than 2 MB unpacked, the most a report may be", e.getMessage() );
  }

  @Test
  void theSizeIsCountedWhileReadingNotTakenFromTheHeaders() throws Exception {
    // deflated entries written as a stream: the sizes come after the data, the check doesn't wait for them
    System.setProperty( PrptLimits.UNPACKED_MB, "1" );
    byte[] over = withEntries( INVOICE, 1, "content%d.xml", 3 * MB / 2, true, true );
    assertThrows( PrptLimits.TooLarge.class, () -> DocumentIO.parse( over ) );
  }

  @Test
  void justUnderAndJustOverTheNumberOfFiles() throws Exception {
    int have = entries( INVOICE );
    System.setProperty( PrptLimits.ENTRIES, String.valueOf( have + 5 ) );
    assertNotNull( DocumentIO.parse( withEntries( INVOICE, 5, "resources/e%d.txt", 10, false, true ) ) );
    PrptLimits.TooLarge e = assertThrows( PrptLimits.TooLarge.class,
      () -> DocumentIO.parse( withEntries( INVOICE, 6, "resources/e%d.txt", 10, false, true ) ) );
    assertEquals( "The report holds more than " + ( have + 5 ) + " files, the most a report may hold", e.getMessage() );
  }

  @Test
  void aFileThatGrowsFarMoreThanReportFilesDoIsRefused() throws Exception {
    // 8 MB that packs to almost nothing: under the size limit, over the ratio
    byte[] tight = withEntries( INVOICE, 1, "content%d.xml", 8 * MB, true, true );
    PrptLimits.TooLarge e = assertThrows( PrptLimits.TooLarge.class, () -> DocumentIO.parse( tight ) );
    assertTrue( e.getMessage().startsWith( "A file in the report unpacks to more than 100 times" ), e.getMessage() );

    // the same with the limit raised opens
    System.setProperty( PrptLimits.RATIO, "100000" );
    assertNotNull( DocumentIO.parse( tight ) );
  }

  @Test
  void xmlThatPacksAsWellAsLargeReportsDoIsFine() throws Exception {
    // repeated layout XML with varying values packs about 10-30 times, as the largest real reports do
    StringBuilder xml = new StringBuilder();
    Random random = new Random( 1 );
    while ( xml.length() < 4 * MB ) {
      xml.append( "<label xmlns=\"x\" name=\"l" ).append( random.nextInt() ).append( "\"><value>" )
        .append( Long.toHexString( random.nextLong() ) ).append( "</value></label>\n" );
    }
    byte[] prpt = withData( INVOICE, "datadefinition-extra.xml", xml.toString().getBytes( StandardCharsets.UTF_8 ), true );
    PrptLimits.configured().check( prpt );
  }

  @Test
  void badSettingsFallBackToTheDefaults() {
    System.setProperty( PrptLimits.UNPACKED_MB, "lots" );
    System.setProperty( PrptLimits.ENTRIES, "-1" );
    PrptLimits l = PrptLimits.configured();
    assertEquals( (long) PrptLimits.MAX_UNPACKED_MB * MB, l.maxUnpacked );
    assertEquals( PrptLimits.MAX_ENTRIES, l.maxEntries );
    assertEquals( PrptLimits.MAX_RATIO, l.maxRatio );
  }

  // ------------------------------------------------------------------------------------------------------ helpers

  static long unpacked( File f ) throws Exception {
    long n = 0;
    try ( ZipFile z = new ZipFile( f ) ) {
      for ( Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
        n += z.getInputStream( en.nextElement() ).readAllBytes().length;
      }
    }
    return n;
  }

  static int entries( File f ) throws Exception {
    try ( ZipFile z = new ZipFile( f ) ) {
      return z.size();
    }
  }

  /** The report with {@code count} more entries of {@code size} bytes each: zeros when {@code zeros}, else random. */
  static byte[] withEntries( File f, int count, String name, int size, boolean zeros, boolean deflated ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    Random random = new Random( 7 );
    try ( ZipOutputStream zo = copy( f, out ) ) {
      for ( int i = 0; i < count; i++ ) {
        byte[] data = new byte[ size ];
        if ( !zeros ) {
          random.nextBytes( data );
        }
        put( zo, String.format( name, i ), data, deflated );
      }
    }
    return out.toByteArray();
  }

  static byte[] withData( File f, String name, byte[] data, boolean deflated ) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream zo = copy( f, out ) ) {
      put( zo, name, data, deflated );
    }
    return out.toByteArray();
  }

  private static ZipOutputStream copy( File f, ByteArrayOutputStream out ) throws Exception {
    ZipOutputStream zo = new ZipOutputStream( out );
    try ( ZipFile z = new ZipFile( f ) ) {
      for ( Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
        ZipEntry e = en.nextElement();
        put( zo, e.getName(), z.getInputStream( e ).readAllBytes(), e.getMethod() != ZipEntry.STORED );
      }
    }
    return zo;
  }

  private static void put( ZipOutputStream zo, String name, byte[] data, boolean deflated ) throws Exception {
    ZipEntry n = new ZipEntry( name );
    if ( !deflated ) {
      n.setMethod( ZipEntry.STORED );
      n.setSize( data.length );
      CRC32 crc = new CRC32();
      crc.update( data );
      n.setCrc( crc.getValue() );
    }
    zo.putNextEntry( n );
    zo.write( data );
    zo.closeEntry();
  }
}
