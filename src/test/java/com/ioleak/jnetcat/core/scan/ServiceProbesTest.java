package com.ioleak.jnetcat.core.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.Test;

class ServiceProbesTest {

  private static final int TIMEOUT_MS = 500;
  private static final String LOOPBACK = "127.0.0.1";

  private static String readHeaders(Socket client) throws IOException {
    InputStream input = client.getInputStream();
    StringBuilder request = new StringBuilder();
    int value;
    while ((value = input.read()) >= 0) {
      request.append((char) value);
      if (request.toString().endsWith("\r\n\r\n")) {
        break;
      }
    }
    return request.toString();
  }

  /**
   * Server that sends a fixed payload on accept (or nothing), then drains until the client closes.
   */
  private static final class BannerServer implements AutoCloseable {

    private final ServerSocket server;
    private final Thread thread;
    private final int port;

    BannerServer(byte[] payload) throws IOException {
      server = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK));
      port = server.getLocalPort();
      thread =
          new Thread(
              () -> {
                try (Socket client = server.accept()) {
                  client.setSoTimeout(2000);
                  if (payload != null && payload.length > 0) {
                    client.getOutputStream().write(payload);
                    client.getOutputStream().flush();
                  }
                  while (client.getInputStream().read() >= 0) {
                    // drain until the client closes
                  }
                } catch (IOException ignored) {
                  // client closed or timed out
                }
              },
              "banner-test-server");
      thread.setDaemon(true);
      thread.start();
    }

    int port() {
      return port;
    }

    @Override
    public void close() throws IOException {
      server.close();
      try {
        thread.join(2000);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** Reads one HTTP request and answers with a fixed raw response. */
  private static final class HttpServer implements AutoCloseable {

    private final ServerSocket server;
    private final Thread thread;
    private final int port;
    private volatile String request;

    HttpServer(String response) throws IOException {
      server = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK));
      port = server.getLocalPort();
      thread =
          new Thread(
              () -> {
                try (Socket client = server.accept()) {
                  client.setSoTimeout(2000);
                  request = readHeaders(client);
                  client.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                  client.getOutputStream().flush();
                } catch (IOException ignored) {
                  // best effort
                }
              },
              "http-test-server");
      thread.setDaemon(true);
      thread.start();
    }

    int port() {
      return port;
    }

    String request() {
      return request;
    }

    @Override
    public void close() throws IOException {
      server.close();
      try {
        thread.join(2000);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** TLS server: answers the HTTP request, or only performs the handshake when response is null. */
  private static final class TlsServer implements AutoCloseable {

    private final SSLServerSocket server;
    private final Thread thread;
    private final int port;

    TlsServer(String response) throws IOException {
      TlsConfig tls =
          new TlsConfig(
              true, TlsFixtures.cert(), TlsFixtures.key(), null, true, List.of(), null, List.of());
      SSLServerSocket created = (SSLServerSocket) TlsContexts.createServerSocket(tls);
      created.bind(new InetSocketAddress(InetAddress.getByName(LOOPBACK), 0));
      server = created;
      port = server.getLocalPort();
      thread =
          new Thread(
              () -> {
                try (Socket client = server.accept()) {
                  client.setSoTimeout(3000);
                  if (response == null) {
                    ((SSLSocket) client).startHandshake();
                    return;
                  }
                  readHeaders(client);
                  client.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                  client.getOutputStream().flush();
                } catch (IOException ignored) {
                  // best effort
                }
              },
              "tls-test-server");
      thread.setDaemon(true);
      thread.start();
    }

    int port() {
      return port;
    }

    @Override
    public void close() throws IOException {
      server.close();
      try {
        thread.join(2000);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Test
  void detect_sshBanner_identifiesProductAndVersion() throws Exception {
    byte[] banner =
        "SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13\r\n".getBytes(StandardCharsets.US_ASCII);
    try (BannerServer server = new BannerServer(banner);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      ServiceInfo info = ServiceProbes.detect(socket, LOOPBACK, server.port(), TIMEOUT_MS);

      assertNotNull(info);
      assertEquals("ssh", info.name());
      assertEquals("OpenSSH", info.product());
      assertEquals("9.6p1", info.version());
      assertEquals("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13", info.banner());
      assertNull(info.tls());
    }
  }

  @Test
  void detect_smtpBanner_identifiesSmtp() throws Exception {
    byte[] banner = "220 mail.example.com ESMTP Postfix\r\n".getBytes(StandardCharsets.US_ASCII);
    try (BannerServer server = new BannerServer(banner);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      ServiceInfo info = ServiceProbes.detect(socket, LOOPBACK, server.port(), TIMEOUT_MS);

      assertNotNull(info);
      assertEquals("smtp", info.name());
      assertEquals("220 mail.example.com ESMTP Postfix", info.banner());
    }
  }

  @Test
  void detect_mysqlGreeting_extractsVersion() throws Exception {
    byte[] greeting = {
      0x50, 0x00, 0x00, 0x00, 0x0A, '5', '.', '7', '.', '4', '2', 0x00, 'r', '4', 'x'
    };
    try (BannerServer server = new BannerServer(greeting);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      ServiceInfo info = ServiceProbes.detect(socket, LOOPBACK, server.port(), TIMEOUT_MS);

      assertNotNull(info);
      assertEquals("mysql", info.name());
      assertEquals("MySQL", info.product());
      assertEquals("5.7.42", info.version());
      assertNull(info.banner());
    }
  }

  @Test
  void detect_unknownPortHttp_sendsOnlyGetAndParsesServerHeader() throws Exception {
    String response = "HTTP/1.1 200 OK\r\nServer: nginx/1.25.3\r\nContent-Length: 2\r\n\r\nok";
    try (HttpServer server = new HttpServer(response);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      ServiceInfo info = ServiceProbes.detect(socket, "example.com", server.port(), 200);

      assertNotNull(info);
      assertEquals("http", info.name());
      assertEquals("nginx", info.product());
      assertEquals("1.25.3", info.version());
      assertEquals("HTTP/1.1 200 OK", info.banner());

      String request = server.request();
      assertNotNull(request);
      assertTrue(request.startsWith("GET / HTTP/1.0\r\n"), request);
      assertTrue(request.contains("Host: example.com\r\n"), request);
      assertTrue(request.contains("User-Agent: jnetcat\r\n"), request);
      assertFalse(request.toUpperCase().contains("POST "), request);
    }
  }

  @Test
  void detectHttp_direct_parsesApacheServerHeader() throws Exception {
    String response = "HTTP/1.0 200 OK\r\nServer: Apache/2.4.57 (Ubuntu)\r\n\r\n";
    try (HttpServer server = new HttpServer(response);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      socket.setSoTimeout(TIMEOUT_MS);
      ServiceInfo info = ServiceProbes.detectHttp(socket, LOOPBACK, null);

      assertNotNull(info);
      assertEquals("http", info.name());
      assertEquals("Apache", info.product());
      assertEquals("2.4.57", info.version());
    }
  }

  @Test
  void detect_silentUnknownPort_returnsNull() throws Exception {
    try (BannerServer server = new BannerServer(null);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      ServiceInfo info = ServiceProbes.detect(socket, LOOPBACK, server.port(), 100);

      assertNull(info);
    }
  }

  @Test
  void detectTls_webTlsPort_identifiesTlsHttpAndCertificate() throws Exception {
    String response = "HTTP/1.1 200 OK\r\nServer: nginx/1.25.3\r\n\r\n";
    try (TlsServer server = new TlsServer(response);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      socket.setSoTimeout(TIMEOUT_MS);
      ServiceInfo info = ServiceProbes.detectTls(socket, "localhost", server.port(), "https");

      assertNotNull(info);
      assertEquals("ssl/http", info.name());
      assertEquals("nginx", info.product());
      assertEquals("1.25.3", info.version());
      assertNotNull(info.tls());
      assertTrue(info.tls().contains("TLSv"), info.tls());
      assertTrue(info.tls().contains("subject CN=localhost"), info.tls());
    }
  }

  @Test
  void detectTls_handshakeOnlyPort_reportsTlsServiceWithoutHttpProbe() throws Exception {
    try (TlsServer server = new TlsServer(null);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      socket.setSoTimeout(TIMEOUT_MS);
      ServiceInfo info = ServiceProbes.detectTls(socket, "localhost", server.port(), "imaps");

      assertNotNull(info);
      assertEquals("ssl/imaps", info.name());
      assertNull(info.banner());
      assertTrue(info.tls().contains("subject CN=localhost"), info.tls());
    }
  }

  @Test
  void detectTls_plainServer_fallsBackToPortTableName() throws Exception {
    try (BannerServer server = new BannerServer(null);
        Socket socket = new Socket(LOOPBACK, server.port())) {
      socket.setSoTimeout(200);
      ServiceInfo info = ServiceProbes.detectTls(socket, "localhost", server.port(), "imaps");

      assertNotNull(info);
      assertEquals("imaps", info.name());
      assertNull(info.tls());
      assertNull(info.banner());
    }
  }
}
