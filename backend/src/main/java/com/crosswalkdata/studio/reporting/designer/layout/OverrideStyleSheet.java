/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */
package com.crosswalkdata.studio.reporting.designer.layout;

import org.pentaho.reporting.engine.classic.core.style.AbstractStyleSheet;
import org.pentaho.reporting.engine.classic.core.style.StyleKey;
import org.pentaho.reporting.engine.classic.core.style.StyleSheet;
import org.pentaho.reporting.engine.classic.core.util.InstanceID;

import java.util.Arrays;
import java.util.Map;

/**
 * A read-only view of a style sheet with some keys replaced. It has an identity of its own, so caches keyed by a
 * style's id never mistake it for the style it wraps. The wrapped style isn't changed.
 */
final class OverrideStyleSheet extends AbstractStyleSheet {
  private final StyleSheet parent;
  private final Map<StyleKey, Object> overrides;
  private final InstanceID id = new InstanceID();

  OverrideStyleSheet( final StyleSheet parent, final Map<StyleKey, Object> overrides ) {
    if ( parent == null ) {
      throw new NullPointerException( "parent" );
    }
    this.parent = parent;
    this.overrides = Map.copyOf( overrides );
  }

  @Override
  public Object getStyleProperty( final StyleKey key, final Object defaultValue ) {
    if ( overrides.containsKey( key ) ) {
      return overrides.get( key );
    }
    return parent.getStyleProperty( key, defaultValue );
  }

  @Override
  public Object[] toArray() {
    Object[] values = parent.toArray();
    for ( final Map.Entry<StyleKey, Object> e : overrides.entrySet() ) {
      final int i = e.getKey().getIdentifier();
      if ( i >= values.length ) {
        values = Arrays.copyOf( values, i + 1 );
      }
      values[ i ] = e.getValue();
    }
    return values;
  }

  @Override
  public InstanceID getId() {
    return id;
  }

  @Override
  public long getChangeTracker() {
    return parent.getChangeTracker();
  }
}
