/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.metadata.model.LogicalColumn;
import org.pentaho.metadata.model.LogicalModel;
import org.pentaho.metadata.model.concept.types.LocalizedString;
import org.pentaho.studio.util.Json;

import java.util.ArrayList;
import java.util.List;

/**
 * CWBA-518: column headings and group names that are the model's names for their fields follow the reader's
 * language. Quick marks such a column or group {@code "modelLabel": true} when it is added; a heading the author
 * types is stored as typed and stays so ({@code "modelLabel": false}).
 *
 * <p>Reports saved before carry no mark. A heading of theirs counts as the model's when it is one of the field's names
 * in the model, in any of its languages (the author's browser chose which). Any other heading is kept as stored, and
 * the author is told about it in Quick ({@link #kept}); nothing in the file changes without them.</p>
 */
public final class ModelHeadings {
  public static final String FLAG = "modelLabel";

  private ModelHeadings() {
  }

  /** Whether the compiled report shows this column's or group's heading in the reader's language. */
  static boolean follows( JsonNode c ) {
    return c.path( FLAG ).asBoolean( false );
  }

  /**
   * The file with each column and group of a model field marked: kept as it is where it carries the mark, else
   * marked by whether its heading is one of the field's names in the model. Fields the model doesn't have
   * (calculated columns, or a model that has changed) are never marked.
   */
  public static JsonNode mark( JsonNode file, LogicalModel model ) {
    if ( file == null || !file.isObject() || model == null ) {
      return file;
    }
    ObjectNode out = file.deepCopy();
    for ( String part : new String[] { "columns", "groups" } ) {
      if ( !( out.get( part ) instanceof ArrayNode ) ) {
        continue;
      }
      for ( JsonNode n : out.get( part ) ) {
        if ( !( n instanceof ObjectNode ) ) {
          continue;
        }
        ObjectNode c = (ObjectNode) n;
        LogicalColumn col = field( model, Json.text( c, "column", "" ) );
        if ( col == null ) {
          c.put( FLAG, false );
        } else if ( !c.has( FLAG ) ) {
          c.put( FLAG, isModelName( col, Json.text( c, "caption", null ) ) );
        }
      }
    }
    return out;
  }

  /**
   * The headings of a report saved before CWBA-518 that stay as stored, because they aren't one of the model's
   * names for their field: each as {@code {"part": "columns"|"groups", "id", "column", "caption"}}.
   */
  public static List<ObjectNode> kept( JsonNode file, LogicalModel model ) {
    List<ObjectNode> out = new ArrayList<>();
    if ( file == null || model == null ) {
      return out;
    }
    for ( String part : new String[] { "columns", "groups" } ) {
      for ( JsonNode c : file.path( part ) ) {
        LogicalColumn col = field( model, Json.text( c, "column", "" ) );
        String caption = Json.text( c, "caption", null );
        if ( col != null && !c.has( FLAG ) && caption != null && !isModelName( col, caption ) ) {
          ObjectNode k = Json.MAPPER.createObjectNode().put( "part", part );
          k.put( "id", Json.text( c, "id", "" ) ).put( "column", col.getId() ).put( "caption", caption );
          out.add( k );
        }
      }
    }
    return out;
  }

  /** A field of the model as its categories list it (the names users see), else as its tables do. */
  static LogicalColumn field( LogicalModel model, String id ) {
    LogicalColumn c = id.isEmpty() ? null : model.findLogicalColumnInCategories( id );
    return c != null || id.isEmpty() ? c : model.findLogicalColumn( id );
  }

  /** Whether the text is the field's name in one of the model's languages (its id where it has none). */
  static boolean isModelName( LogicalColumn col, String text ) {
    if ( text == null ) {
      return true;
    }
    LocalizedString names = col.getName();
    if ( names == null || names.getLocales().isEmpty() ) {
      return text.equals( col.getId() );
    }
    for ( String locale : names.getLocales() ) {
      if ( text.equals( names.getString( locale ) ) ) {
        return true;
      }
    }
    return false;
  }
}
