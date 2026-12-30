/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * CWBA-783: without Create Content, making or saving a report is refused with a plain 403 before the repository is asked.
 * Save and the wizard's save answer {@link DesignerResource#refusedWithoutCreate()} first; a new report (blank, from a
 * template, Quick, converted) goes through {@link DesignerResource#createReport}.
 */
class CreateContentTest {
  private final BooleanSupplier was = DesignerResource.mayCreate;

  /** A repository that must not be reached. */
  private static final Supplier<IUnifiedRepository> UNTOUCHED = () -> {
    throw new AssertionError( "the repository was asked" );
  };

  @AfterEach
  void restore() {
    DesignerResource.mayCreate = was;
  }

  @Test
  void aNewReportNeedsCreateContent() {
    DesignerResource.mayCreate = () -> false;
    DesignerPreviewResource.Answer a = DesignerResource.createReport( UNTOUCHED, "/home/suzy/Sales.prpt", "test", title -> {
      throw new AssertionError( "the report was made" );
    } );
    assertEquals( 403, a.status() );
    assertEquals( DesignerResource.NEEDS_CREATE, a.body().path( "error" ).asText() );
  }

  @Test
  void savingNeedsCreateContent() {
    DesignerResource.mayCreate = () -> false;
    DesignerPreviewResource.Answer a = DesignerResource.refusedWithoutCreate();
    assertEquals( 403, a.status() );
    assertEquals( DesignerResource.NEEDS_CREATE, a.body().path( "error" ).asText() );
  }

  @Test
  void anAuthorIsNotRefused() {
    DesignerResource.mayCreate = () -> true;
    assertNull( DesignerResource.refusedWithoutCreate() );
  }
}
