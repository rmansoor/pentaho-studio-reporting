package org.pentaho.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;

/** Reading a .prpt into the engine's report model, as Report Designer opens it. */
public final class DocumentIO {
  /** Larger bundles are refused: real reports are well under this (the 36 Report Designer samples total 0.4 MB). */
  public static final int MAX_BYTES = 50 * 1024 * 1024;

  private DocumentIO() {
  }

  public static MasterReport parse( byte[] prpt ) throws Exception {
    if ( prpt.length > MAX_BYTES ) {
      throw new IllegalArgumentException( "The report is larger than " + MAX_BYTES / ( 1024 * 1024 ) + " MB" );
    }
    ResourceManager mgr = new ResourceManager();
    return (MasterReport) mgr.createDirectly( prpt, MasterReport.class ).getResource();
  }
}
