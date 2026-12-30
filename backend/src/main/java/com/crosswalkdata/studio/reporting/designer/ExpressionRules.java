/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.node.TextNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionMetaData;
import org.pentaho.reporting.engine.classic.core.metadata.ExpressionPropertyMetaData;
import com.crosswalkdata.studio.reporting.designer.DocumentApplier.Refused;

import java.util.Set;

/**
 * What the web designer may set in an expression's properties (CWBA-263), wherever the expression is: a report
 * function, or a formula on an attribute or a style. An allowed expression type can still hold a value with rules of
 * its own; the chart types do:
 * <ul>
 *   <li>a post-processing script: kept when a report has one, never set or changed on the web, like every script;</li>
 *   <li>a background image, which the server fetches: the same rules as any image ({@link ImageValues});</li>
 *   <li>formulas, also where the engine's metadata doesn't say that a property is one; a link's formula must start with
 *   text that decides its kind ({@link LinkTargets}); one the engine can't run is refused (CWBA-435).</li>
 * </ul>
 * Only values that are set or changed come here: a report made in Report Designer keeps its own.
 */
final class ExpressionRules {
  static final Set<String> SCRIPT = Set.of( "postProcessingScript", "postProcessingLanguage" );

  private ExpressionRules() {
  }

  /** Refuses a text value the web designer may not set. */
  static void check( MasterReport report, ExpressionMetaData meta, String name, String value, String where ) {
    if ( SCRIPT.contains( name ) ) {
      throw new Refused( where + ": " + name + " can't be set or changed on the web (scripts); edit it in Report Designer" );
    }
    ExpressionPropertyMetaData p = meta == null ? null : meta.getPropertyDescription( name );
    if ( p != null && ImageValues.ROLE.equals( p.getPropertyRole() ) ) {
      ImageValues.toValue( report, TextNode.valueOf( value ), where + ": " + name );
    }
    if ( p != null && "Formula".equalsIgnoreCase( p.getPropertyRole() ) || name.toLowerCase( java.util.Locale.ROOT ).endsWith( "formula" ) ) {
      String why = DesignerFormulas.problem( value );
      if ( why == null && "urlFormula".equals( name ) && !value.isBlank() ) {
        why = LinkTargets.formulaReason( value );
      }
      if ( why != null ) {
        throw new Refused( where + ": " + name + ": " + why );
      }
    }
  }
}
