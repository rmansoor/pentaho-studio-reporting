/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.prd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crosswalkdata.platform.brand.PublishedBrand;
import org.pentaho.studio.util.Json;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;

/**
 * CWBA-1493 (BR-15): a report's "Company logo" and its PDF's Creator come from the server's published brand
 * (platform core's {@link PublishedBrand}), read when the report runs. Nothing of the brand is stored in the report.
 */
class BrandReportsTest {
  /** A 1 x 1 PNG. */
  static final byte[] PNG = Base64.getDecoder().decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII=" );

  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  @AfterEach
  void helix() {
    PublishedBrand.setProvider( null );
  }

  static void acme() {
    PublishedBrand acme = PublishedBrand.of( "Acme Analytics", "Acme", Map.of( "accent", "#0b6e4f" ), List.of(), null,
      PublishedBrand.Logo.of( PNG ), null );
    PublishedBrand.setProvider( () -> acme );
  }

  @Test
  void theCompanyLogoIsTheBrands() {
    acme();
    assertArrayEquals( PNG, BrandReports.companyLogo() );
  }

  /** Another 1 x 1 PNG: the pack's own company logo (reports.companyLogo). */
  static final byte[] PDF_LOGO = Base64.getDecoder().decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==" );

  @Test
  void thePacksReportSettingsWinOverTheNameAndWordMark() {
    PublishedBrand acme = PublishedBrand.of( "Acme Analytics", "Acme", Map.of( "accent", "#0b6e4f" ), List.of(), null,
      PublishedBrand.Logo.of( PNG ), null, "Acme Reports", PublishedBrand.Logo.of( PDF_LOGO ) );
    PublishedBrand.setProvider( () -> acme );
    assertArrayEquals( PDF_LOGO, BrandReports.companyLogo() );
    assertEquals( "Acme Reports", BrandReports.pdfCreator() );
  }

  @Test
  void theHelixDefaultHasNoCompanyLogo() {
    PublishedBrand.setProvider( PublishedBrand::helix );
    assertNull( BrandReports.companyLogo() );
    PublishedBrand.setProvider( () -> {
      throw new IllegalStateException( "unreadable" );
    } );
    assertNull( BrandReports.companyLogo() );
  }

  @Test
  void thePdfCreatorIsTheBrandsAndNoneForTheDefault() {
    acme();
    assertEquals( "Acme Analytics", BrandReports.pdfCreator() );
    PublishedBrand.setProvider( PublishedBrand::helix );
    assertNull( BrandReports.pdfCreator() );
  }

  @Test
  void thePdfSettingIsMadeForTheBrandOnly() {
    acme();
    MasterReport report = new MasterReport();
    BrandReports.forPdf( report );
    assertEquals( "Acme Analytics", report.getReportConfiguration().getConfigProperty( BrandReports.CREATOR ) );

    PublishedBrand.setProvider( PublishedBrand::helix );
    MasterReport plain = new MasterReport();
    BrandReports.forPdf( plain );
    assertNull( plain.getReportConfiguration().getConfigProperty( BrandReports.CREATOR ) );
  }

  @Test
  void aQuickReportsPdfNamesTheBrandAndItsPrptDoesNot() throws Exception {
    acme();
    MasterReport pdf = new MasterReport();
    ReportOutput.write( pdf, "pdf", new ByteArrayOutputStream() );
    assertEquals( "Acme Analytics", pdf.getReportConfiguration().getConfigProperty( BrandReports.CREATOR ) );

    MasterReport prpt = new MasterReport();
    ReportOutput.write( prpt, "prpt", new ByteArrayOutputStream() );
    assertNull( prpt.getReportConfiguration().getConfigProperty( BrandReports.CREATOR ), "not saved into a .prpt" );
  }

  @Test
  void theDesignersPdfNamesTheBrand() throws Exception {
    acme();
    MasterReport report = new MasterReport();
    com.crosswalkdata.studio.reporting.designer.ReportExportAccess.pdfProcessor( report, new ByteArrayOutputStream() );
    assertEquals( "Acme Analytics", report.getReportConfiguration().getConfigProperty( BrandReports.CREATOR ) );
  }

  @Test
  void theTitleBandUsesTheCompanyLogoAsAReference() {
    acme();
    assertArrayEquals( PNG, ReportCompiler.logo( Json.parse( "{\"title\":true,\"companyLogo\":true}" ) ) );
    // the reference wins over a path, and no repository is read for it
    assertArrayEquals( PNG, ReportCompiler.logo( Json.parse( "{\"title\":true,\"companyLogo\":true,\"logo\":\"/public/x.png\"}" ) ) );
    assertNull( ReportCompiler.logo( Json.parse( "{\"title\":false,\"companyLogo\":true}" ) ), "no title band, no logo" );
  }

  @Test
  void withoutABrandTheCompanyLogoReportStillRuns() {
    PublishedBrand.setProvider( PublishedBrand::helix );
    assertNull( ReportCompiler.logo( Json.parse( "{\"title\":true,\"companyLogo\":true}" ) ) );
  }

  @Test
  void theConversionSaysTheCompanyLogoIsCopied() {
    List<String> notes = QuickReportConversion.notes( Json.parse( "{\"columns\":[],\"options\":{\"bands\":{\"title\":true,\"companyLogo\":true}}}" ) );
    assertTrue( notes.contains( "The company logo is copied in. A new brand doesn't reach the copy." ), notes.toString() );
  }
}
