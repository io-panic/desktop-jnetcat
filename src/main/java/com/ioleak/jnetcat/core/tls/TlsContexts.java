package com.ioleak.jnetcat.core.tls;

import com.ioleak.jnetcat.config.TlsConfig;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.List;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/** Builds the JDK {@link SSLContext} and {@link SSLParameters} from a {@link TlsConfig}. */
public final class TlsContexts {

  private static final char[] KEYSTORE_PASSWORD = "jnetcat".toCharArray();
  private static final String ENDPOINT_IDENTIFICATION = "HTTPS";

  private TlsContexts() {}

  /** Name used for SNI and host name verification: {@code --ssl-servername} or the target host. */
  public static String verificationName(TlsConfig tls, String targetHost) {
    return tls.serverName() != null ? tls.serverName() : targetHost;
  }

  public static SSLContext context(TlsConfig tls, boolean server) throws IOException {
    if (tls == null || !tls.enabled()) {
      throw new IOException("TLS is not enabled");
    }
    return initialise(tls, server);
  }

  /**
   * Client TLS context for modes where TLS is selected by the URL scheme (HTTP request mode):
   * verification, trust file, client certificate and key apply without {@code --ssl}; when nothing
   * is configured the JDK default trust store is used.
   */
  public static SSLContext clientContext(TlsConfig tls) throws IOException {
    return initialise(tls, false);
  }

  private static SSLContext initialise(TlsConfig tls, boolean server) throws IOException {
    if (tls == null) {
      throw new IOException("TLS is not enabled");
    }

    try {
      KeyManager[] keyManagers = null;
      if (tls.certFile() != null || tls.keyFile() != null) {
        keyManagers = keyManagers(tls, server);
      } else if (server) {
        throw new IOException("TLS listen mode requires a certificate and a private key");
      }

      TrustManager[] trustManagers;
      if (!server && !tls.verify()) {
        trustManagers = trustAll();
      } else if (tls.trustFile() != null) {
        trustManagers = trustManagers(tls.trustFile());
      } else {
        trustManagers = null;
      }

      SSLContext context = SSLContext.getInstance("TLS");
      context.init(keyManagers, trustManagers, new SecureRandom());
      return context;
    } catch (GeneralSecurityException ex) {
      throw new IOException("Cannot initialise TLS (" + ex.getMessage() + ")", ex);
    }
  }

  public static SSLParameters parameters(TlsConfig tls, boolean server, String sniHost) {
    SSLParameters parameters = new SSLParameters();

    if (!tls.ciphers().isEmpty()) {
      parameters.setCipherSuites(tls.ciphers().toArray(String[]::new));
    }
    if (!tls.alpn().isEmpty()) {
      parameters.setApplicationProtocols(tls.alpn().toArray(String[]::new));
    }

    if (server) {
      parameters.setNeedClientAuth(tls.trustFile() != null);
    } else {
      if (tls.verify()) {
        parameters.setEndpointIdentificationAlgorithm(ENDPOINT_IDENTIFICATION);
      }
      SNIHostName sni = sniHostName(sniHost);
      if (sni != null) {
        parameters.setServerNames(List.<SNIServerName>of(sni));
      }
    }

    return parameters;
  }

  /**
   * TLS inspection parameters for scan service detection: SNI host name only, no endpoint
   * identification and no client certificate.
   */
  public static SSLParameters inspectionParameters(String sniHost) {
    SSLParameters parameters = new SSLParameters();
    SNIHostName sni = sniHostName(sniHost);
    if (sni != null) {
      parameters.setServerNames(List.<SNIServerName>of(sni));
    }
    return parameters;
  }

  /** TLS client context that accepts any certificate (scan service detection only). */
  public static SSLContext insecureContext() throws IOException {
    try {
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(null, trustAll(), new SecureRandom());
      return context;
    } catch (GeneralSecurityException ex) {
      throw new IOException("Cannot initialise TLS inspection (" + ex.getMessage() + ")", ex);
    }
  }

  /** Creates an unbound plain or TLS server socket according to the TLS configuration. */
  public static ServerSocket createServerSocket(TlsConfig tls) throws IOException {
    if (tls == null || !tls.enabled()) {
      return new ServerSocket();
    }

    SSLContext context = context(tls, true);
    SSLServerSocket socket =
        (SSLServerSocket) context.getServerSocketFactory().createServerSocket();
    socket.setSSLParameters(parameters(tls, true, null));
    return socket;
  }

  private static SNIHostName sniHostName(String host) {
    if (host == null || host.isBlank()) {
      return null;
    }
    String name = host.trim();
    // RFC 6066: IP literals must not be sent in the SNI extension
    if (name.contains(":") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
      return null;
    }
    try {
      return new SNIHostName(name);
    } catch (IllegalArgumentException ex) {
      // Invalid host name for SNI: no SNI extension
      return null;
    }
  }

  private static TrustManager[] trustAll() {
    return new TrustManager[] {
      new javax.net.ssl.X509TrustManager() {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
          // --ssl-noverify
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
          // --ssl-noverify
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
          return new X509Certificate[0];
        }
      }
    };
  }

  private static KeyManager[] keyManagers(TlsConfig tls, boolean server)
      throws IOException, GeneralSecurityException {
    if (tls.certFile() == null || tls.keyFile() == null) {
      throw new IOException(
          "TLS "
              + (server ? "listen mode" : "client certificate")
              + " requires both certificate and private key");
    }

    List<X509Certificate> chain = Pem.readCertificates(tls.certFile());
    PrivateKey key = Pem.readPrivateKey(tls.keyFile());

    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    keyStore.load(null, null);
    keyStore.setKeyEntry("jnetcat", key, KEYSTORE_PASSWORD, chain.toArray(X509Certificate[]::new));

    KeyManagerFactory factory =
        KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    factory.init(keyStore, KEYSTORE_PASSWORD);
    return factory.getKeyManagers();
  }

  private static TrustManager[] trustManagers(Path trustFile)
      throws IOException, GeneralSecurityException {
    List<X509Certificate> certificates = Pem.readCertificates(trustFile);

    KeyStore trustStore = KeyStore.getInstance("PKCS12");
    trustStore.load(null, null);
    for (int index = 0; index < certificates.size(); index++) {
      trustStore.setCertificateEntry("trust-" + index, certificates.get(index));
    }

    TrustManagerFactory factory =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    factory.init(trustStore);
    return factory.getTrustManagers();
  }
}
