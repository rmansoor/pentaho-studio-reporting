/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.CompoundDataFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.SubReport;
import org.pentaho.reporting.engine.classic.extensions.datasources.pmd.PmdDataFactory;
import org.pentaho.reporting.libraries.docbundle.BundleUtilities;
import org.pentaho.reporting.libraries.docbundle.MemoryDocumentBundle;
import org.pentaho.reporting.libraries.docbundle.WriteableDocumentBundle;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * CWBA-545: files exported before the model was marked sticky. A save puts back each model file a Metadata data source
 * names (also in a sub-report) and marks it, so Report Designer keeps it too.
 */
class DocumentWriterModelsTest {
  @BeforeAll
  static void boot() {
    ClassicEngineBoot.getInstance().start();
  }

  private static PmdDataFactory pmd( String xmi ) {
    PmdDataFactory df = new PmdDataFactory();
    df.setDomainId( "healthcare.xmi" );
    df.setXmiFile( xmi );
    return df;
  }

  private static void entry( WriteableDocumentBundle b, String name, String body ) throws Exception {
    try ( OutputStream o = b.createEntry( name, "text/xml" ) ) {
      o.write( body.getBytes( StandardCharsets.UTF_8 ) );
    }
  }

  private static String body( MemoryDocumentBundle b, String name ) throws Exception {
    return new String( b.getEntryAsStream( name ).readAllBytes(), StandardCharsets.UTF_8 );
  }

  @Test
  void modelsOfTheReportAndItsSubReportsAreKeptAndMarked() throws Exception {
    MasterReport r = new MasterReport();
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( pmd( "metadata/healthcare.xmi" ) );
    r.setDataFactory( c );
    SubReport sub = new SubReport();
    sub.setDataFactory( pmd( "metadata/saas.xmi" ) );
    r.getReportHeader().addSubReport( sub );
    WriteableDocumentBundle stored = (WriteableDocumentBundle) r.getBundle();
    entry( stored, "metadata/healthcare.xmi", "<a/>" );
    entry( stored, "metadata/saas.xmi", "<b/>" );

    MemoryDocumentBundle out = new MemoryDocumentBundle();
    DocumentWriter.keepModels( r, out );
    assertEquals( "<a/>", body( out, "metadata/healthcare.xmi" ) );
    assertEquals( "<b/>", body( out, "metadata/saas.xmi" ) );
    assertEquals( "true", out.getMetaData().getEntryAttribute( "metadata/healthcare.xmi", BundleUtilities.STICKY_FLAG ) );
    assertEquals( "true", out.getMetaData().getEntryAttribute( "metadata/saas.xmi", BundleUtilities.STICKY_FLAG ) );
  }

  @Test
  void aModelThatIsGoneOrOutsideTheFileIsLeftAlone() throws Exception {
    MasterReport r = new MasterReport();
    CompoundDataFactory c = new CompoundDataFactory();
    c.add( pmd( "metadata/healthcare.xmi" ) ); // lost in an earlier save
    c.add( pmd( "/home/someone/model.xmi" ) );
    c.add( pmd( "file:/tmp/model.xmi" ) );
    r.setDataFactory( c );

    MemoryDocumentBundle out = new MemoryDocumentBundle();
    DocumentWriter.keepModels( r, out );
    assertFalse( out.isEntryExists( "metadata/healthcare.xmi" ) );
    assertEquals( 0, java.util.Arrays.stream( out.getMetaData().getManifestEntryNames() ).filter( n -> n.endsWith( ".xmi" ) ).count() );
  }
}
