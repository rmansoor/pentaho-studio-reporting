/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.reporting.engine.classic.core.DataFactory;
import org.pentaho.reporting.engine.classic.core.DataRow;
import org.pentaho.reporting.engine.classic.core.ReportDataFactoryException;
import org.pentaho.reporting.engine.classic.extensions.datasources.xpath.LegacyXPathTableModel;
import org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathDataFactory;
import org.pentaho.reporting.engine.classic.extensions.datasources.xpath.XPathTableModel;
import org.pentaho.reporting.libraries.resourceloader.ResourceData;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.reporting.libraries.resourceloader.loader.AbstractResourceData;
import org.xml.sax.SAXParseException;

import javax.swing.table.TableModel;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Locale;
import java.util.function.Function;

/**
 * The XML data source (RD-13.2, CWBA-275): an XML file and XPath queries, as {"xml": {"file": path, "queries":
 * {name: {"xpath": text, "legacy": bool}}}}.
 * <ul>
 * <li>The file is one of the report's own files (a relative path such as {@code data/customers.xml}) or a file of
 * the repository (an absolute path such as {@code /public/data/customers.xml}), read as the signed-in user. Web
 * addresses and server files are refused, as are {@code ..} and other characters a path doesn't need.</li>
 * <li>Whenever the web designer runs one (fields, query preview, report preview), it reads the file itself, from
 * the report or the repository only, at most {@value #MAX_BYTES} bytes, and refuses a file with a document type
 * declaration (DOCTYPE) before the engine parses it: without one there are no entities to reach other files or
 * addresses ({@link #checked}).</li>
 * <li>XPath expressions are compiled before they are kept, at most {@value #MAX_XPATH} characters.</li>
 * </ul>
 */
final class XmlSources {
  static final String TYPE = XPathDataFactory.class.getName();
  static final int MAX_BYTES = 10 * 1024 * 1024;
  static final int MAX_XPATH = 10_000;
  static final int MAX_PATH = 1_000;
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  /** Reads a repository file by its absolute path as the signed-in user; null when it isn't there or can't be read. */
  static Function<String, byte[]> repository = XmlSources::fromRepository;

  private XmlSources() {
  }

  static boolean handles( Object df ) {
    return df instanceof XPathDataFactory;
  }

  static ObjectNode read( XPathDataFactory df ) {
    ObjectNode n = F.objectNode();
    n.put( "file", df.getXqueryDataFile() );
    ObjectNode qs = n.putObject( "queries" );
    for ( String q : df.getQueryNames() ) {
      XPathDataFactory.QueryDefinition d = df.getQuery( q );
      qs.putObject( q ).put( "xpath", d == null ? "" : d.getXpathExpression() ).put( "legacy", d != null && d.isLegacyQuery() );
    }
    return n;
  }

  /** A new XML data source from the editor. */
  static XPathDataFactory create( String id, JsonNode a ) {
    XPathDataFactory df = new XPathDataFactory();
    JsonNode xml = a.path( "xml" );
    JsonNode names = a.path( "queries" );
    if ( !names.isArray() || names.isEmpty() || names.size() > 100 ) {
      throw new DocumentApplier.Refused( id + ": an XML data source has 1 to 100 queries" );
    }
    for ( JsonNode q : names ) {
      ReportData.name( q.asText(), id + ": XML" );
      df.setQuery( q.asText(), "", false );
    }
    apply( id, df, F.objectNode(), xml );
    if ( df.getXqueryDataFile() == null ) {
      throw new DocumentApplier.Refused( id + ": an XML data source needs its file" );
    }
    return df;
  }

  /** Applies the file and the queries' XPath that changed (the panel added, renamed or deleted the queries already). */
  static int apply( String id, XPathDataFactory df, JsonNode before, JsonNode after ) {
    if ( after.isMissingNode() || after.isNull() ) {
      return 0;
    }
    int changes = 0;
    JsonNode file = after.get( "file" );
    if ( file != null && !file.equals( before.get( "file" ) ) ) {
      String path = file.isTextual() ? file.asText().trim() : "";
      String why = pathReason( path );
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + why );
      }
      df.setXqueryDataFile( path );
      changes++;
    }
    JsonNode qs = after.path( "queries" );
    for ( Iterator<String> it = qs.fieldNames(); it.hasNext(); ) {
      String q = it.next();
      XPathDataFactory.QueryDefinition d = df.getQuery( q );
      if ( d == null ) {
        throw new DocumentApplier.Refused( id + ": the XML data source has no query " + q );
      }
      JsonNode a = qs.get( q );
      String xpath = a.path( "xpath" ).isTextual() ? a.get( "xpath" ).asText() : d.getXpathExpression();
      boolean legacy = a.path( "legacy" ).isBoolean() ? a.get( "legacy" ).asBoolean() : d.isLegacyQuery();
      if ( xpath.equals( d.getXpathExpression() ) && legacy == d.isLegacyQuery() ) {
        continue;
      }
      String why = xpathReason( xpath );
      if ( why != null ) {
        throw new DocumentApplier.Refused( id + ": " + q + ": " + why );
      }
      df.setQuery( q, xpath, legacy );
      changes++;
    }
    return changes;
  }

  /** Why a file path isn't one the web designer keeps, or null. */
  static String pathReason( String path ) {
    if ( path == null || path.isEmpty() ) {
      return "an XML data source needs its file";
    }
    if ( path.length() > MAX_PATH || path.chars().anyMatch( ch -> ch < 0x20 || ch == 0x7f ) ) {
      return "the XML file's path is at most " + MAX_PATH + " characters, without control characters";
    }
    if ( path.contains( ":" ) || path.contains( "\\" ) || path.startsWith( "//" ) ) {
      return "the XML file is one of the report's files or a repository file, not a web address or a server file";
    }
    String rel = path.startsWith( "/" ) ? path.substring( 1 ) : path;
    for ( String part : rel.split( "/", -1 ) ) {
      if ( part.isEmpty() || part.equals( "." ) || part.equals( ".." ) ) {
        return "the XML file's path has an empty part, . or ..";
      }
    }
    if ( !path.toLowerCase( Locale.ROOT ).endsWith( ".xml" ) ) {
      return "the XML data source reads .xml files";
    }
    return null;
  }

  static String xpathReason( String xpath ) {
    if ( xpath.isBlank() ) {
      return "the XPath query is empty";
    }
    if ( xpath.length() > MAX_XPATH ) {
      return "an XPath query is at most " + MAX_XPATH + " characters";
    }
    try {
      XPathFactory.newInstance().newXPath().compile( xpath );
      return null;
    } catch ( XPathExpressionException e ) {
      return "the XPath query can't be read";
    }
  }

  /** Why an XML file isn't read: too big, a document type declaration, or not XML; null when it is read. */
  static String contentReason( byte[] bytes ) {
    if ( bytes.length > MAX_BYTES ) {
      return "the XML file is larger than " + ( MAX_BYTES / 1024 / 1024 ) + " MB";
    }
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setFeature( "http://xml.org/sax/features/external-general-entities", false );
      f.setFeature( "http://xml.org/sax/features/external-parameter-entities", false );
      f.setFeature( "http://apache.org/xml/features/nonvalidating/load-external-dtd", false );
      f.setXIncludeAware( false );
      f.setExpandEntityReferences( false );
      DocumentBuilder b = f.newDocumentBuilder();
      b.setEntityResolver( ( p, s ) -> {
        throw new SAXParseException( "external entities aren't read", null );
      } );
      b.setErrorHandler( new org.xml.sax.helpers.DefaultHandler() {
        @Override
        public void fatalError( SAXParseException e ) throws SAXParseException {
          throw e; // quietly: the reason is given instead
        }
      } );
      b.parse( new ByteArrayInputStream( bytes ) );
      return null;
    } catch ( SAXParseException e ) {
      String m = String.valueOf( e.getMessage() );
      return m.contains( "DOCTYPE" ) || m.contains( "external entities" )
        ? "the XML file declares a document type (DOCTYPE), which can reach other files; remove it to use the file"
        : "the XML file isn't well-formed XML";
    } catch ( Exception e ) {
      return "the XML file can't be read";
    }
  }

  /** The data source the web designer runs in place of a report's own (a copy that reads its file as above). */
  static DataFactory checked( DataFactory df ) {
    if ( !handles( df ) || df instanceof Checked ) {
      return df;
    }
    XPathDataFactory x = (XPathDataFactory) df;
    Checked c = new Checked();
    c.setXqueryDataFile( x.getXqueryDataFile() );
    for ( String q : x.getQueryNames() ) {
      XPathDataFactory.QueryDefinition d = x.getQuery( q );
      c.setQuery( q, d.getXpathExpression(), d.isLegacyQuery() );
    }
    return c;
  }

  /** An XPath data source that reads its file only from the report or the repository, checked first. */
  static final class Checked extends XPathDataFactory {
    private static final long serialVersionUID = 1L;

    /** The engine's description of XPath data sources (this copy has none of its own). */
    @Override
    public org.pentaho.reporting.engine.classic.core.metadata.DataFactoryMetaData getMetaData() {
      return org.pentaho.reporting.engine.classic.core.metadata.DataFactoryRegistry.getInstance().getMetaData( TYPE );
    }

    @Override
    public TableModel queryData( String query, DataRow parameters ) throws ReportDataFactoryException {
      XPathDataFactory.QueryDefinition q = getQuery( query );
      if ( q == null ) {
        throw new ReportDataFactoryException( "No such query" );
      }
      Object limit = parameters.get( DataFactory.QUERY_LIMIT );
      int max = limit instanceof Number ? ( (Number) limit ).intValue() : -1;
      byte[] bytes = load();
      String why = contentReason( bytes );
      if ( why != null ) {
        throw new ReportDataFactoryException( "The XML data source isn't run: " + why );
      }
      ResourceData data = new Bytes( bytes );
      return q.isLegacyQuery()
        ? new LegacyXPathTableModel( data, getResourceManager(), q.getXpathExpression(), parameters, max )
        : new XPathTableModel( data, getResourceManager(), q.getXpathExpression(), parameters, max );
    }

    private byte[] load() throws ReportDataFactoryException {
      String path = getXqueryDataFile();
      String why = pathReason( path );
      if ( why != null ) {
        throw new ReportDataFactoryException( "The XML data source isn't run: " + why );
      }
      if ( path.startsWith( "/" ) ) {
        byte[] b = repository.apply( path );
        if ( b == null ) {
          throw new ReportDataFactoryException( "The XML data source isn't run: " + path + " isn't a repository file you can read" );
        }
        return b;
      }
      // one of the report's files: through the report's own resource manager, which reads only from the report
      try {
        ResourceManager rm = getResourceManager();
        ResourceKey context = getContextKey();
        if ( rm == null || context == null ) {
          throw new IllegalStateException();
        }
        ResourceKey key = rm.deriveKey( context, path );
        if ( key.getParent() == null || !key.getParent().equals( context.getParent() ) ) {
          throw new IllegalStateException();
        }
        ResourceData d = rm.load( key );
        if ( d.getLength() > MAX_BYTES ) {
          return new byte[ MAX_BYTES + 1 ];
        }
        return d.getResource( rm );
      } catch ( Exception e ) {
        throw new ReportDataFactoryException( "The XML data source isn't run: " + path + " isn't one of the report's files" );
      }
    }
  }

  /** The checked bytes, as the engine's table models read them. */
  private static final class Bytes extends AbstractResourceData {
    private static final long serialVersionUID = 1L;
    private final byte[] bytes;

    Bytes( byte[] bytes ) {
      this.bytes = bytes;
    }

    @Override
    public InputStream getResourceAsStream( ResourceManager caller ) {
      return new ByteArrayInputStream( bytes );
    }

    @Override
    public Object getAttribute( String key ) {
      return null;
    }

    @Override
    public ResourceKey getKey() {
      return null;
    }

    @Override
    public long getVersion( ResourceManager caller ) {
      return -1;
    }
  }

  private static byte[] fromRepository( String path ) {
    try {
      IPentahoSession session = PentahoSessionHolder.getSession();
      IUnifiedRepository repo = PentahoSystem.get( IUnifiedRepository.class, session );
      RepositoryFile f = repo == null ? null : repo.getFile( path );
      if ( f == null || f.isFolder() || f.getFileSize() > MAX_BYTES ) {
        return null;
      }
      try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
        return in.readNBytes( MAX_BYTES + 1 );
      }
    } catch ( Exception e ) {
      return null;
    }
  }
}
