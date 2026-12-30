/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.libraries.base.config.Configuration;
import org.pentaho.reporting.libraries.base.util.ObjectUtilities;
import org.pentaho.reporting.libraries.resourceloader.DefaultResourceManagerBackend;
import org.pentaho.reporting.libraries.resourceloader.LibLoaderBoot;
import org.pentaho.reporting.libraries.resourceloader.ResourceBundleLoader;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.reporting.libraries.resourceloader.loader.raw.RawResourceLoader;

import java.util.Iterator;

/**
 * Reading a .prpt into the engine's report model, as Report Designer opens it, but confined to the file itself
 * (review of #31). Any author can save a .prpt, so what's inside it is untrusted: a sub-report, stylesheet or image
 * referenced by {@code file:}, {@code http(s):}, {@code res:} or a VFS URL would otherwise be read or fetched by the
 * server while parsing. The resource manager here has only the raw-bytes loader and the bundle loaders: entries
 * inside the .prpt resolve, anything else can't even become a key, and stays a reference in the document.
 */
public final class DocumentIO {
  /** Larger bundles are refused: real reports are well under this (the 36 Report Designer samples total 0.4 MB). */
  public static final int MAX_BYTES = 50 * 1024 * 1024;

  private DocumentIO() {
  }

  /** The report, or {@link PrptLimits.TooLarge} when it is over the packed or the unpacked limits. */
  public static MasterReport parse( byte[] prpt ) throws Exception {
    if ( prpt.length > MAX_BYTES ) {
      throw new PrptLimits.TooLarge( "The report is larger than " + MAX_BYTES / ( 1024 * 1024 ) + " MB" );
    }
    // the engine unpacks the whole file into memory: bound that first (CWBA-528)
    PrptLimits.configured().check( prpt );
    return (MasterReport) confined().createDirectly( prpt, MasterReport.class ).getResource();
  }

  /** A resource manager that resolves only raw bytes and entries inside a bundle. */
  static ResourceManager confined() {
    // the engine reads its shared defaults through the first report's manager; this one can't see them (CWBA-1331)
    com.crosswalkdata.studio.reporting.EngineDefaults.ensure();
    return new ResourceManager( new BundleOnlyBackend() );
  }

  static final class BundleOnlyBackend extends DefaultResourceManagerBackend {
    private boolean registered;

    @Override
    public void registerDefaultLoaders() {
      if ( registered ) {
        return;
      }
      registered = true;
      registerLoader( new RawResourceLoader() );
      Configuration config = LibLoaderBoot.getInstance().getGlobalConfig();
      Iterator<String> it = config.findPropertyKeys( ResourceManager.BUNDLE_LOADER_PREFIX );
      while ( it.hasNext() ) {
        ResourceBundleLoader loader = ObjectUtilities.loadAndInstantiate( config.getConfigProperty( it.next() ),
          ResourceManager.class, ResourceBundleLoader.class );
        if ( loader != null ) {
          registerBundleLoader( loader );
        }
      }
    }
  }
}
