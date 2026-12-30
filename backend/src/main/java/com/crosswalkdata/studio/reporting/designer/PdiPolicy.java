/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.studio.pdi.TransformationFiles;
import org.pentaho.studio.pdi.TransformationPolicy;
import org.pentaho.studio.pdi.TransformationRules;
import org.w3c.dom.Document;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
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
 * The checks are studio-common's {@code org.pentaho.studio.pdi} (CWBA-695), the library data-access uses too, so the
 * list of code steps and the checks can't drift. What stays here is this plugin's wording and the test seams.
 */
final class PdiPolicy {
  static final String SETTINGS = TransformationRules.SETTINGS;
  static final String DEFAULT_FOLDER = TransformationRules.DEFAULT_FOLDER;
  static final int MAX_BYTES = 10 * 1024 * 1024;
  static final Set<String> CODE_STEPS = TransformationPolicy.CODE_STEPS;

  /** Data-access's rules, read only (the defaults unless administrator-only). */
  static Supplier<TransformationRules> settings = TransformationRules::fromRepository;
  static TransformationFiles files = new TransformationFiles.InRepository();
  /** The file's content, read as the signed-in user; null when they can't read it. */
  static Function<String, byte[]> content = PdiPolicy::readAsUser;

  private PdiPolicy() {
  }

  /** Why the transformation at a path won't run (rules 1 to 3), or null; the stamp is the approved one. */
  static String fileReason( String path, String approved ) {
    TransformationRules s = settings.get();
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
    List<String> code = TransformationPolicy.codeSteps( ktr );
    return code.isEmpty() ? null : "its steps " + String.join( ", ", code ) + " run code, which administrators haven't allowed";
  }

  /** XML without DTDs, external entities or XInclude. */
  static Document parse( byte[] ktr ) throws IOException {
    return TransformationPolicy.parse( ktr );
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
}
