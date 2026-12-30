/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.studio.reporting.designer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.http.HttpEntity;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.pentaho.reporting.libraries.resourceloader.ResourceData;
import org.pentaho.reporting.libraries.resourceloader.ResourceException;
import org.pentaho.reporting.libraries.resourceloader.ResourceKey;
import org.pentaho.reporting.libraries.resourceloader.ResourceKeyCreationException;
import org.pentaho.reporting.libraries.resourceloader.ResourceLoader;
import org.pentaho.reporting.libraries.resourceloader.ResourceLoadingException;
import org.pentaho.reporting.libraries.resourceloader.ResourceManager;
import org.pentaho.reporting.libraries.resourceloader.loader.AbstractResourceData;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The images a previewed report links to, checked when they are fetched (RD-7.1, CWBA-259; reviews of #41 and #52).
 * This is the only loader a preview has besides the report's own files, so an image address can come from anywhere (the
 * edited document, a .prpt uploaded without the designer, a column of the data) and still goes through here:
 * <ul>
 *   <li>http and https only, no user name or password in the address;</li>
 *   <li>a host is resolved once, every address must be public (or the host on the administrator's list, see
 *   {@link ImageValues#addresses}), and the connection goes to those same addresses, so DNS can't answer differently
 *   in between. Each redirect's host goes through the same check;</li>
 *   <li>PNG, JPEG and GIF only, by their first bytes, within {@link ImageValues}' size limits; at most
 *   {@value #MAX_IMAGES} images and {@value #MAX_TOTAL} bytes a preview; no cookies, credentials or proxy.</li>
 * </ul>
 * An image that isn't loaded is left out of the page, with a note that names its host.
 */
final class PreviewImages implements ResourceLoader {
  private static final Log LOG = LogFactory.getLog( PreviewImages.class );
  private static final String SCHEMA = PreviewImages.class.getName();
  static final int MAX_IMAGES = 50;
  static final int MAX_TOTAL = 20 * 1024 * 1024;
  private static final int CONNECT_MILLIS = 5_000;
  private static final int READ_MILLIS = 10_000;

  private final PreviewRun run;
  private final Map<String, byte[]> loaded = new HashMap<>();
  private final Map<String, String> failed = new HashMap<>();
  private final Set<String> notes = new LinkedHashSet<>();
  private int total;

  PreviewImages( PreviewRun run ) {
    this.run = run;
  }

  Set<String> notes() {
    return notes;
  }

  @Override
  public boolean isSupportedKey( ResourceKey key ) {
    return SCHEMA.equals( key.getSchema() );
  }

  @Override
  @SuppressWarnings( { "rawtypes", "unchecked" } )
  public ResourceKey createKey( Object value, Map factoryKeys ) throws ResourceKeyCreationException {
    // the identifier is text, not a URL: the engine writes a URL's address into the page for the browser to fetch
    String s = value instanceof URL || value instanceof String || value instanceof URI ? String.valueOf( value ).trim() : "";
    return web( s ) ? new ResourceKey( SCHEMA, s, factoryKeys ) : null;
  }

  private static boolean web( String s ) {
    return s.regionMatches( true, 0, "http://", 0, 7 ) || s.regionMatches( true, 0, "https://", 0, 8 );
  }

  @Override
  @SuppressWarnings( "rawtypes" )
  public ResourceKey deriveKey( ResourceKey parent, String path, Map factoryKeys ) throws ResourceKeyCreationException {
    if ( path == null ) {
      return parent;
    }
    ResourceKey key = null;
    try {
      key = createKey( new URI( (String) parent.getIdentifier() ).resolve( path ).toString(), factoryKeys );
    } catch ( Exception e ) {
      LOG.debug( "An image address couldn't be derived", e );
    }
    if ( key == null ) {
      throw new ResourceKeyCreationException( "Not a web address" );
    }
    return key;
  }

  @Override
  public ResourceData load( ResourceKey key ) throws ResourceLoadingException {
    String address = (String) key.getIdentifier();
    byte[] bytes = loaded.get( address );
    if ( bytes == null && !failed.containsKey( address ) ) {
      String why;
      try {
        bytes = fetch( address );
        total += bytes.length;
        loaded.put( address, bytes );
        why = null;
      } catch ( DocumentApplier.Refused r ) {
        why = r.getMessage();
      } catch ( Exception e ) {
        Throwable c = e;
        while ( c != null && !( c instanceof RefusedHost ) ) {
          c = c.getCause();
        }
        why = c != null ? c.getMessage() : "An image from " + host( address ) + " isn't shown: it couldn't be loaded";
        LOG.debug( "A preview's image couldn't be loaded", e );
      }
      if ( why != null ) {
        failed.put( address, why );
        notes.add( why );
      }
    }
    if ( bytes == null ) {
      throw new ResourceLoadingException( failed.get( address ) );
    }
    return new Loaded( key, bytes );
  }

  private static String host( String address ) {
    try {
      String h = new URI( address ).getHost();
      return h == null ? "a web address" : h;
    } catch ( Exception e ) {
      return "a web address";
    }
  }

  /** Carries a refusal through the HTTP client, which lets a resolver throw only this type. */
  private static final class RefusedHost extends UnknownHostException {
    RefusedHost( String message ) {
      super( message );
    }
  }

  private static InetAddress[] resolve( String host ) throws UnknownHostException {
    InetAddress[] a;
    try {
      a = ImageValues.addresses( host, "An image isn't shown" );
    } catch ( DocumentApplier.Refused r ) {
      throw new RefusedHost( r.getMessage() );
    }
    if ( a.length == 0 ) {
      throw new UnknownHostException( host );
    }
    return a;
  }

  private byte[] fetch( String address ) throws Exception {
    run.check();
    if ( loaded.size() + failed.size() >= MAX_IMAGES ) {
      throw new DocumentApplier.Refused( "Only the first " + MAX_IMAGES + " linked images are loaded in the preview" );
    }
    URI u;
    try {
      u = new URI( address );
    } catch ( Exception e ) {
      throw new DocumentApplier.Refused( "An image isn't shown: its address isn't valid" );
    }
    if ( u.getHost() == null ) {
      throw new DocumentApplier.Refused( "An image isn't shown: its address isn't valid" );
    }
    if ( u.getRawUserInfo() != null ) {
      throw new DocumentApplier.Refused( "An image from " + u.getHost() + " isn't shown: an image address can't carry a user name or password" );
    }
    RequestConfig config = RequestConfig.custom().setConnectTimeout( CONNECT_MILLIS ).setConnectionRequestTimeout( CONNECT_MILLIS )
      .setSocketTimeout( READ_MILLIS ).setMaxRedirects( 3 ).build();
    // HttpClientBuilder reads no system properties: no proxy, which would resolve the host again by itself
    try ( CloseableHttpClient client = HttpClientBuilder.create().setDnsResolver( PreviewImages::resolve ).setDefaultRequestConfig( config )
      .disableCookieManagement().disableAuthCaching().disableAutomaticRetries().disableContentCompression().setUserAgent( "Pentaho" ).build() ) {
      HttpGet get = new HttpGet( u );
      run.onStop( get::abort );
      try ( CloseableHttpResponse r = client.execute( get ) ) {
        HttpEntity body = r.getEntity();
        if ( r.getStatusLine().getStatusCode() != 200 || body == null ) {
          throw new DocumentApplier.Refused( "An image from " + u.getHost() + " isn't shown: the server answered " + r.getStatusLine().getStatusCode() );
        }
        int limit = Math.min( ImageValues.MAX_BYTES, MAX_TOTAL - total );
        byte[] bytes;
        try ( InputStream in = body.getContent() ) {
          bytes = in.readNBytes( limit + 1 );
        }
        if ( bytes.length > limit ) {
          get.abort(); // don't read the rest to reuse the connection
          throw new DocumentApplier.Refused( "An image from " + u.getHost() + " isn't shown: it is too large for the preview" );
        }
        long pixels = ImageValues.sniff( bytes ) == null ? -1 : ImageValues.pixels( bytes );
        if ( pixels < 0 || pixels > ImageValues.MAX_PIXELS ) {
          throw new DocumentApplier.Refused( "An image from " + u.getHost() + " isn't shown: "
            + ( pixels < 0 ? "it isn't a PNG, JPEG or GIF image" : "it has too many pixels" ) );
        }
        return bytes;
      }
    }
  }

  @Override
  public URL toURL( ResourceKey key ) {
    return null; // never handed on as an address to fetch
  }

  @Override
  public boolean isSupportedDeserializer( String data ) {
    return false;
  }

  @Override
  public String serialize( ResourceKey bundleKey, ResourceKey key ) throws ResourceException {
    throw new ResourceException( "Not supported" );
  }

  @Override
  public ResourceKey deserialize( ResourceKey bundleKey, String stringKey ) throws ResourceKeyCreationException {
    throw new ResourceKeyCreationException( "Not supported" );
  }

  private static final class Loaded extends AbstractResourceData {
    private static final long serialVersionUID = 1L;
    private final ResourceKey key;
    private final byte[] bytes;

    Loaded( ResourceKey key, byte[] bytes ) {
      this.key = key;
      this.bytes = bytes;
    }

    @Override
    public InputStream getResourceAsStream( ResourceManager caller ) {
      return new ByteArrayInputStream( bytes );
    }

    @Override
    public Object getAttribute( String name ) {
      return CONTENT_LENGTH.equals( name ) ? (Object) (long) bytes.length : CONTENT_TYPE.equals( name ) ? ImageValues.sniff( bytes ) : null;
    }

    @Override
    public ResourceKey getKey() {
      return key;
    }

    @Override
    public long getVersion( ResourceManager caller ) {
      return -1;
    }
  }
}
