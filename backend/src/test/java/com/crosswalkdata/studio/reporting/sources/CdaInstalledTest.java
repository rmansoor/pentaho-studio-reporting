/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.sources;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** CWBA-1279: the sources answer says whether the CDA plugin is installed, so the menu offers a CDA source only then. */
class CdaInstalledTest {
  private final BooleanSupplier original = SourcesResource.cdaInstalled;

  @AfterEach
  void restore() {
    SourcesResource.cdaInstalled = original;
  }

  @Test
  void saysWhetherTheCdaPluginIsInstalled() {
    SourcesResource.cdaInstalled = () -> true;
    assertEquals( Map.of( "cda", true ), SourcesResource.plugins() );
    SourcesResource.cdaInstalled = () -> false;
    assertEquals( Map.of( "cda", false ), SourcesResource.plugins() );
  }

  @Test
  void withoutAPlatformThereIsNoCda() {
    // no plugin manager here, as on a server that couldn't list its plugins: the item stays hidden
    assertEquals( Map.of( "cda", false ), SourcesResource.plugins() );
  }
}
