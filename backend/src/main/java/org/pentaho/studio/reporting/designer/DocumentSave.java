package org.pentaho.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import org.pentaho.reporting.engine.classic.core.MasterReport;

import java.util.Locale;

/**
 * A save without the repository (RD-0.2, CWBA-224): the stored .prpt plus the edited document give the new .prpt.
 * The stored file is parsed again (confined, {@link DocumentIO}), the edits are applied to it
 * ({@link DocumentApplier}) and it is written back ({@link DocumentWriter}).
 */
public final class DocumentSave {
  private DocumentSave() {
  }

  /** The new .prpt, or null when the document has no changes. */
  public static byte[] save( byte[] stored, JsonNode edited ) throws Exception {
    MasterReport report = DocumentIO.parse( stored );
    JsonNode before = DocumentReader.read( report, Locale.US );
    if ( DocumentApplier.apply( report, before, edited ) == 0 ) {
      return null;
    }
    QuickSettings.dropStale( report );
    return DocumentWriter.write( report );
  }
}
