/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.meta;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.util.messages.LocaleHelper;

import java.util.Locale;

/**
 * A report uses a field of its data model that the current user may not see, or that was removed from the model
 * (CWBA-530). Both get this one answer, which never names the field, so nobody learns from it what a model hides. As
 * for a whole model (studio-common's NoDataAccess, CWBA-472), it is a {@link SecurityException}: a 403 with this text at
 * the plugin's endpoints, and shown as it is in pages, exports and failed schedules, in the user's language.
 */
public final class NoFieldAccess extends SecurityException {
  public NoFieldAccess() {
    super( text( language() ) );
  }

  static String text( Locale locale ) {
    if ( locale != null && "de".equals( locale.getLanguage() ) ) {
      return "Dieser Bericht verwendet ein Feld, das Sie nicht sehen dürfen oder das aus dem Datenmodell entfernt wurde. "
        + "Wenden Sie sich an einen Administrator.";
    }
    return "This report uses a field you can't see, or that was removed from its data model. Ask an administrator.";
  }

  /** The console's language from the session first (a dashboard's queries run on other threads), as NoDataAccess does. */
  static Locale language() {
    IPentahoSession session = PentahoSessionHolder.getSession();
    Object chosen = session == null ? null : session.getAttribute( IPentahoSession.ATTRIBUTE_LOCALE_OVERRIDE );
    if ( chosen != null && !chosen.toString().isBlank() ) {
      return Locale.forLanguageTag( chosen.toString().trim().replace( '_', '-' ) );
    }
    Locale thread = LocaleHelper.getThreadLocaleOverride() != null ? LocaleHelper.getThreadLocaleOverride() : LocaleHelper.getThreadLocaleBase();
    if ( thread != null ) {
      return thread;
    }
    return session != null && session.getLocale() != null ? session.getLocale() : LocaleHelper.getLocale();
  }
}
