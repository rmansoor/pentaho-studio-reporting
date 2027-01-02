/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.prd;

import com.crosswalkdata.platform.brand.PublishedBrand;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;

/**
 * CWBA-1493 (BR-15): what a report takes from the server's published brand (platform core's {@link PublishedBrand}),
 * read each time a report runs, so a new brand reaches every report and nothing of it is stored in one:
 * <ul>
 *   <li>the title band's "Company logo" ({@code options.bands.companyLogo}): the pack's {@code reports.companyLogo};</li>
 *   <li>the PDF's Creator: the pack's {@code reports.pdfCreator}, set as the engine's report-level setting
 *   {@link #CREATOR} (pentaho-reporting helix/11.1, CWBA-1493) just before a PDF is made, never for a .prpt.</li>
 * </ul>
 * The Helix default, a brand that can't be read and a server without {@code PublishedBrand} (older core) give no logo
 * and the engine's own Creator. A core from before {@code companyLogo()} / {@code pdfCreator()} (platform #864) gives
 * the light word mark and the brand's name, which is what those give for a pack without report settings.
 */
public final class BrandReports {
  /** The engine's report-level setting for the PDF's Creator; an engine without it ignores it. */
  public static final String CREATOR = "org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.Creator";
  private static final Log LOG = LogFactory.getLog( BrandReports.class );

  private BrandReports() {
  }

  /** The published brand; null for the Helix default and on a server without {@code PublishedBrand}. */
  private static PublishedBrand brand() {
    try {
      PublishedBrand b = PublishedBrand.current();
      return b.isDefault() ? null : b;
    } catch ( LinkageError e ) { // a server without PublishedBrand
      LOG.debug( "Studio Reporting: this server has no published brand API: " + e );
      return null;
    }
  }

  /** The company logo's PNG or JPEG bytes; null when there is none. */
  public static byte[] companyLogo() {
    PublishedBrand b = brand();
    if ( b == null ) {
      return null;
    }
    try {
      PublishedBrand.Logo logo;
      try {
        logo = b.companyLogo();
      } catch ( NoSuchMethodError e ) { // a core from before platform #864
        logo = b.wordmark();
      }
      return logo == null ? null : logo.bytes();
    } catch ( RuntimeException | LinkageError e ) {
      LOG.warn( "Studio Reporting: the company logo can't be read, so the report has none: " + e );
      return null;
    }
  }

  /** The PDF's Creator from the brand; null for the engine's own. */
  public static String pdfCreator() {
    PublishedBrand b = brand();
    if ( b == null ) {
      return null;
    }
    try {
      String name;
      try {
        name = b.pdfCreator();
      } catch ( NoSuchMethodError e ) { // a core from before platform #864
        name = b.name();
      }
      return name == null || name.isBlank() ? null : name.trim();
    } catch ( RuntimeException | LinkageError e ) {
      LOG.warn( "Studio Reporting: the brand's PDF Creator can't be read, so the engine's is used: " + e );
      return null;
    }
  }

  /** Before a PDF is made from {@code report}: its Creator from the brand (nothing for the Helix default). */
  public static void forPdf( MasterReport report ) {
    String creator = pdfCreator();
    if ( creator != null ) {
      report.getReportConfiguration().setConfigProperty( CREATOR, creator );
    }
  }
}
