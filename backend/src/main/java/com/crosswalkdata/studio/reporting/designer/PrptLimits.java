/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A limit on the unpacked size of a .prpt (CWBA-528). A .prpt is a zip, and the engine unpacks all of it into memory
 * before it reads the report, so the packed size ({@link DocumentIO#MAX_BYTES}) alone doesn't bound what it costs.
 * <p>
 * The file is read through once before the engine sees it, with the same reader the engine uses, and the bytes that
 * come out are counted while reading: the sizes written in the zip's headers are not trusted. Three limits apply:
 * <ul>
 *   <li>the unpacked size of all files together, {@value #MAX_UNPACKED_MB} MB unless the system property
 *   {@value #UNPACKED_MB} says otherwise;</li>
 *   <li>the number of files, {@value #MAX_ENTRIES} unless {@value #ENTRIES} says otherwise;</li>
 *   <li>how much larger a file gets unpacked than packed, at most {@value #MAX_RATIO} times unless {@value #RATIO}
 *   says otherwise; checked once a file is over {@value #RATIO_FROM} bytes unpacked, since small files can't cost
 *   much.</li>
 * </ul>
 * The defaults leave plenty of room. Measured on 4,939 .prpt files (Report Designer samples, the reporting engine's
 * test reports, Helix reports): at most 0.9 MB unpacked, 61 files and a ratio of 33; images are packed already and
 * unpack to about their packed size.
 */
public final class PrptLimits {
  /** Administrator setting: the largest unpacked size of a report, in MB. */
  public static final String UNPACKED_MB = "helix.prpt.maxUnpackedMB";
  /** Administrator setting: the most files a report may hold. */
  public static final String ENTRIES = "helix.prpt.maxEntries";
  /** Administrator setting: how many times larger a file in a report may get when unpacked. */
  public static final String RATIO = "helix.prpt.maxRatio";

  static final int MAX_UNPACKED_MB = 200;
  static final int MAX_ENTRIES = 10000;
  static final int MAX_RATIO = 100;
  static final int RATIO_FROM = 1024 * 1024;

  /** The report is over a limit; the message says which, for the user. */
  public static final class TooLarge extends IllegalArgumentException {
    TooLarge( String message ) {
      super( message );
    }
  }

  final long maxUnpacked;
  final int maxEntries;
  final int maxRatio;

  PrptLimits( long maxUnpacked, int maxEntries, int maxRatio ) {
    this.maxUnpacked = maxUnpacked;
    this.maxEntries = maxEntries;
    this.maxRatio = maxRatio;
  }

  /** The limits as the administrator set them, read on every call so a change needs no restart of the plugin. */
  public static PrptLimits configured() {
    return new PrptLimits( setting( UNPACKED_MB, MAX_UNPACKED_MB ) * 1024L * 1024L, setting( ENTRIES, MAX_ENTRIES ),
      setting( RATIO, MAX_RATIO ) );
  }

  private static int setting( String name, int fallback ) {
    String v = System.getProperty( name );
    if ( v == null || v.isBlank() ) {
      return fallback;
    }
    try {
      int n = Integer.parseInt( v.trim() );
      return n > 0 ? n : fallback;
    } catch ( NumberFormatException e ) {
      return fallback;
    }
  }

  /** Reads the whole file and throws {@link TooLarge} as soon as it goes over a limit. */
  public void check( byte[] prpt ) throws IOException {
    Counting counted = new Counting( new ByteArrayInputStream( prpt ) );
    long total = 0;
    int entries = 0;
    byte[] buf = new byte[ 8192 ];
    try ( ZipInputStream in = new ZipInputStream( counted ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( ++entries > maxEntries ) {
          throw new TooLarge( "The report holds more than " + maxEntries + " files, the most a report may hold" );
        }
        long packedAt = counted.count;
        long size = 0;
        for ( int n; ( n = in.read( buf ) ) > 0; ) {
          size += n;
          total += n;
          if ( total > maxUnpacked ) {
            throw new TooLarge( "The report is larger than " + mb( maxUnpacked ) + " MB unpacked, the most a report may be" );
          }
          // what was read from the file for this entry so far; the reader reads ahead a little, which only helps it
          long packed = Math.max( 1, counted.count - packedAt );
          if ( size > RATIO_FROM && size > packed * maxRatio ) {
            throw new TooLarge( "A file in the report unpacks to more than " + maxRatio
              + " times its packed size, more than a report's files do" );
          }
        }
      }
    }
  }

  private static long mb( long bytes ) {
    return bytes / ( 1024 * 1024 );
  }

  /** Counts the bytes read from the packed file. */
  private static final class Counting extends FilterInputStream {
    long count;

    Counting( InputStream in ) {
      super( in );
    }

    @Override
    public int read() throws IOException {
      int b = super.read();
      if ( b >= 0 ) {
        count++;
      }
      return b;
    }

    @Override
    public int read( byte[] b, int off, int len ) throws IOException {
      int n = super.read( b, off, len );
      if ( n > 0 ) {
        count += n;
      }
      return n;
    }

    @Override
    public long skip( long n ) throws IOException {
      long s = super.skip( n );
      count += s;
      return s;
    }
  }
}
