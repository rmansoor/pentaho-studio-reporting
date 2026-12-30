/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.assistant;

import org.pentaho.studio.common.ai.Chat;
import org.pentaho.studio.common.ai.ChatProvider;

import java.util.List;
import java.util.Map;

/**
 * The report assistant's language model through the AI provider shared by all assistants (CWBA-964): the provider,
 * model and key are set once, in the Console under Administration, AI providers. Answers are held to the schema;
 * mapping a request onto known names needs little thought, so the effort is low.
 */
final class SharedModel implements ReportAssistant.Model {
  private final ChatProvider provider;

  SharedModel( ChatProvider provider ) {
    this.provider = provider;
  }

  @Override
  public ReportAssistant.Completion complete( String system, String user, Map<String, Object> schema ) {
    Chat.Reply reply = provider.chat( new Chat.Request( system, List.of( new Chat.User( user ) ), List.of(), ReportAssistant.MAX_TOKENS,
      Chat.Effort.LOW, schema ) );
    if ( reply.stop() == Chat.Stop.REFUSED ) {
      throw new IllegalStateException( "The assistant declined this request." );
    }
    if ( reply.stop() == Chat.Stop.CUT ) {
      throw new IllegalStateException( "The assistant's answer was cut off." );
    }
    String text = reply.text();
    if ( text.isBlank() ) {
      throw new IllegalStateException( "The assistant returned no answer." );
    }
    Chat.Usage u = reply.usage();
    return new ReportAssistant.Completion( text, u == null ? 0 : u.input() + u.cacheRead() + u.cacheWrite(), u == null ? 0 : u.output() );
  }
}
