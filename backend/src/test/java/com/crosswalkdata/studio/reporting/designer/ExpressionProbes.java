/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.pentaho.reporting.engine.classic.core.function.AbstractExpression;

/** Classes a crafted save might name; their static initialisers record whether they ran (review of #34). */
public final class ExpressionProbes {
  public static volatile boolean notAnExpressionInitialised;
  public static volatile boolean unregisteredInitialised;

  private ExpressionProbes() {
  }

  /** Not an expression; its initialiser fails, as a hostile class's side effect would. */
  public static final class NotAnExpression {
    static {
      notAnExpressionInitialised = true;
      if ( Boolean.TRUE ) {
        throw new IllegalStateException( "a save must never initialise this" );
      }
    }
  }

  /** An Expression subclass the engine's registry doesn't list. */
  public static final class UnregisteredExpression extends AbstractExpression {
    static {
      unregisteredInitialised = true;
    }

    @Override
    public Object getValue() {
      return null;
    }
  }
}
