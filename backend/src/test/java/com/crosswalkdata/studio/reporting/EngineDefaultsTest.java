/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.pentaho.reporting.engine.classic.core.ClassicEngineBoot;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchemaDefinition;
import org.pentaho.reporting.engine.classic.core.wizard.DataSchemaUtility;
import org.pentaho.reporting.engine.classic.core.wizard.MetaSelectorRule;
import org.pentaho.reporting.libraries.resourceloader.DefaultResourceManagerBackend;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.reporting.libraries.resourceloader.loader.raw.RawResourceLoader;
import com.crosswalkdata.studio.reporting.designer.DocumentIO;

/** CWBA-1331: a designer report that runs first no longer leaves the server without the engine's data-schema rules. */
class EngineDefaultsTest {
  static final String PMD = "http://reporting.pentaho.org/namespaces/engine/meta-attributes/pentaho-meta-data";
  static final String FORMATTING = "http://reporting.pentaho.org/namespaces/engine/meta-attributes/formatting";

  @BeforeEach
  void fresh() {
    ClassicEngineBoot.getInstance().start();
    EngineDefaults.reset();
    DataSchemaUtility.clearCachedDataSchema();
  }

  @AfterEach
  void clean() {
    EngineDefaults.reset();
    DataSchemaUtility.clearCachedDataSchema();
  }

  /** Like the designer's manager: raw bytes only, no access to the engine's own files. */
  static ResourceManager restricted() {
    return new ResourceManager( new DefaultResourceManagerBackend() {
      @Override
      public void registerDefaultLoaders() {
        registerLoader( new RawResourceLoader() );
      }
    } );
  }

  @Test
  void aRuleSetLeftEmptyByARestrictedManagerIsReadAgain() {
    assertTrue( EngineDefaults.empty( DataSchemaUtility.parseDefaults( restricted() ) ), "the engine keeps the failed read" );

    EngineDefaults.ensure();

    DataSchemaDefinition rules = DataSchemaUtility.parseDefaults( restricted() );
    assertTrue( maps( rules, "name", "label" ), "a model column's name is the field's label" );
    assertTrue( maps( rules, "mask", "format" ), "a model column's mask is the field's format" );
  }

  @Test
  void openingADesignerReportFirstLeavesTheRulesInPlace() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    BundleWriter.writeReportToZipStream( new MasterReport(), out );

    DocumentIO.parse( out.toByteArray() );

    DataSchemaDefinition rules = DataSchemaUtility.parseDefaults( restricted() );
    assertFalse( EngineDefaults.empty( rules ) );
    assertTrue( maps( rules, "name", "label" ) );
  }

  static boolean maps( DataSchemaDefinition definition, String metadataName, String formattingName ) {
    for ( MetaSelectorRule rule : definition.getIndirectRules() ) {
      boolean selects = Arrays.stream( rule.getSelectors() )
        .anyMatch( s -> PMD.equals( s.getDomain() ) && metadataName.equals( s.getName() ) );
      if ( selects && Arrays.asList( rule.getMappedAttributes().getMetaAttributeNames( FORMATTING ) ).contains( formattingName ) ) {
        return true;
      }
    }
    return false;
  }
}
