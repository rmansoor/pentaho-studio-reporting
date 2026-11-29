package org.pentaho.studio.reporting.prd;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.reporting.engine.classic.core.MasterReport;
import org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.PdfReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.html.HtmlReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.rtf.RTFReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.output.table.xls.ExcelReportUtil;
import org.pentaho.reporting.engine.classic.core.modules.parser.bundle.writer.BundleWriter;
import org.pentaho.studio.util.Json;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CWBA-84 spike: POST /pentaho/plugin/studio-reporting/api/prd/{pdf|xlsx|rtf|html|prpt}
 * Body: {"file": <.xtable document incl. exec snapshot>, "params": {"<filter id>": ["value", ...]}}. Compiles with {@link ReportCompiler} and renders
 * through the Pentaho Reporting classic engine; "prpt" returns the compiled report bundle.
 */
@Path( "/studio-reporting/api/prd" )
public class PrdResource {
  private static final Log LOG = LogFactory.getLog( PrdResource.class );

  @POST
  @Path( "/{format}" )
  @Consumes( MediaType.APPLICATION_JSON )
  public Response render( @PathParam( "format" ) String format, String body ) {
    try {
      JsonNode req = Json.parse( body );
      JsonNode file = req.path( "file" );
      MasterReport report = new ReportCompiler().compile( file, params( req.path( "params" ) ) );
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      String type;
      switch ( format ) {
        case "pdf":
          PdfReportUtil.createPDF( report, buf );
          type = "application/pdf";
          break;
        case "xlsx":
          ExcelReportUtil.createXLSX( report, buf );
          type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
          break;
        case "rtf":
          RTFReportUtil.createRTF( report, buf );
          type = "application/rtf";
          break;
        case "html":
          HtmlReportUtil.createStreamHTML( report, buf );
          type = "text/html; charset=UTF-8";
          break;
        case "prpt":
          BundleWriter.writeReportToZipStream( report, buf );
          type = "application/zip";
          break;
        default:
          return Json.error( 400, "Format must be pdf, xlsx, rtf, html or prpt" );
      }
      String name = URLEncoder.encode( Json.text( file, "title", "report" ) + "." + format, StandardCharsets.UTF_8 )
        .replace( "+", "%20" );
      byte[] bytes = buf.toByteArray();
      return Response.ok( (StreamingOutput) os -> os.write( bytes ), type )
        .header( "Content-Disposition", ( "html".equals( format ) ? "inline" : "attachment" ) + "; filename*=UTF-8''" + name )
        .header( "Cache-Control", "no-store" ).build();
    } catch ( Json.BadRequest e ) {
      return Json.error( 400, e.getMessage() );
    } catch ( SecurityException e ) {
      return Json.error( 403, e.getMessage() );
    } catch ( Exception e ) {
      LOG.warn( "PRD render failed", e );
      return Json.error( 500, e.getClass().getSimpleName() + ": " + e.getMessage() );
    }
  }

  /** Prompt values for this run: {"name": ["v1", "v2"]} (a single string is accepted too). */
  static Map<String, List<String>> params( JsonNode p ) {
    Map<String, List<String>> out = new LinkedHashMap<>();
    p.fields().forEachRemaining( e -> {
      List<String> vs = new ArrayList<>();
      if ( e.getValue().isArray() ) {
        e.getValue().forEach( v -> {
          if ( !v.isNull() ) {
            vs.add( v.asText() );
          }
        } );
      } else if ( !e.getValue().isNull() ) {
        vs.add( e.getValue().asText() );
      }
      out.put( e.getKey(), vs );
    } );
    return out;
  }
}
