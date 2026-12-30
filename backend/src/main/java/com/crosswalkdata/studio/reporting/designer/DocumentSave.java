/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.util.Locale;

/**
 * A save without the repository (RD-0.2, CWBA-224): the stored .prpt plus the edited document give the new .prpt.
 * The stored file is parsed again (confined, {@link DocumentIO}), the edits are applied to it
 * ({@link DocumentApplier}) and it is written back ({@link DocumentWriter}).
 */
public final class DocumentSave {
  private DocumentSave() {
  }

  /** The new .prpt, or null when the document has no changes. */
  public static byte[] save( byte[] stored, JsonNode edited ) throws Exception {
    MasterReport report = DocumentIO.parse( stored );
    JsonNode before = DocumentReader.read( report, Locale.US );
    if ( DocumentApplier.apply( report, before, edited ) == 0 ) {
      return null;
    }
    QuickSettings.dropStale( report );
    return keepScripts( stored, DocumentWriter.write( report ) );
  }

  /**
   * RD-13.4: a scriptable data source's file is kept byte for byte when its content didn't change: the engine writes
   * it again with other line breaks, and a script source must stay exactly as it was unless an administrator edits it.
   * An entry of the new file is replaced by the stored one of the same name only when both are scriptable data sources
   * and they differ only in the white space between elements.
   */
  static byte[] keepScripts( byte[] stored, byte[] written ) throws java.io.IOException {
    java.util.Map<String, byte[]> old = entries( stored );
    java.util.Map<String, byte[]> now = entries( written );
    boolean any = false;
    for ( java.util.Map.Entry<String, byte[]> e : now.entrySet() ) {
      byte[] was = old.get( e.getKey() );
      if ( was != null && !java.util.Arrays.equals( was, e.getValue() ) && scriptable( was ) && scriptable( e.getValue() )
        && squeeze( was ).equals( squeeze( e.getValue() ) ) ) {
        e.setValue( was );
        any = true;
      }
    }
    if ( !any ) {
      return written;
    }
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream( written.length );
    try ( java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( written ) );
          java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream( out ) ) {
      for ( java.util.zip.ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry() ) {
        byte[] body = now.get( e.getName() );
        java.util.zip.ZipEntry n = new java.util.zip.ZipEntry( e.getName() );
        n.setTime( e.getTime() );
        if ( e.getMethod() == java.util.zip.ZipEntry.STORED ) {
          java.util.zip.CRC32 crc = new java.util.zip.CRC32();
          crc.update( body );
          n.setMethod( java.util.zip.ZipEntry.STORED );
          n.setSize( body.length );
          n.setCompressedSize( body.length );
          n.setCrc( crc.getValue() );
        }
        z.putNextEntry( n );
        z.write( body );
        z.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private static java.util.Map<String, byte[]> entries( byte[] zip ) throws java.io.IOException {
    java.util.Map<String, byte[]> out = new java.util.LinkedHashMap<>();
    try ( java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream( new java.io.ByteArrayInputStream( zip ) ) ) {
      for ( java.util.zip.ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry() ) {
        out.put( e.getName(), in.readAllBytes() );
      }
    }
    return out;
  }

  private static boolean scriptable( byte[] xml ) {
    String s = new String( xml, java.nio.charset.StandardCharsets.UTF_8 );
    return s.contains( "namespaces/datasources/scriptable\"" ) && s.contains( "scriptable-datasource" );
  }

  private static String squeeze( byte[] xml ) {
    return new String( xml, java.nio.charset.StandardCharsets.UTF_8 ).replaceAll( ">\\s+<", "><" ).trim();
  }
}
