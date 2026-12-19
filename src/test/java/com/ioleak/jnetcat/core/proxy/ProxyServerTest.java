package com.ioleak.jnetcat.core.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.EchoServer;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.Test;

class ProxyServerTest {

  private static final String LOOPBACK = "127.0.0.1";

  private static RunConfig.Builder baseConfig() {
    return RunConfig.builder()
        .mode(Mode.PROXY)
        .port(0)
        .connectTimeout(Duration.ofSeconds(2))
        .outputFormat(OutputFormat.SILENT);
  }

  private static ProxyServer startProxy(RunConfig config) throws IOException {
    ProxyServer proxy = ProxyServer.bind(config);
    Thread thread =
        new Thread(
            () -> {
              try {
                proxy.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "proxy-test");
    thread.setDaemon(true);
    thread.start();
    return proxy;
  }

  private static byte[] readFully(InputStream input, int length) throws IOException {
    byte[] buffer = new byte[length];
    int total = 0;
    while (total < length) {
      int read = input.read(buffer, total, length - total);
      if (read < 0) {
        throw new IOException("Expected " + length + " bytes, got " + total);
      }
      total += read;
    }
    return buffer;
  }

  private static String readLine(InputStream input) throws IOException {
    StringBuilder line = new StringBuilder();
    int value;
    while ((value = input.read()) >= 0) {
      if (value == '\n') {
        int length = line.length();
        if (length > 0 && line.charAt(length - 1) == '\r') {
          line.setLength(length - 1);
        }
        return line.toString();
      }
      line.append((char) value);
    }
    return line.toString();
  }

  private static int socks5Greeting(Socket socket, boolean noAuth) throws IOException {
    OutputStream output = socket.getOutputStream();
    InputStream input = socket.getInputStream();
    output.write(noAuth ? new byte[] {5, 1, 0} : new byte[] {5, 2, 0, 2});
    output.flush();
    byte[] greeting = readFully(input, 2);
    assertEquals(5, greeting[0] & 0xFF);
    return greeting[1] & 0xFF;
  }

  private static void socks5Connect(Socket socket, InetAddress target, int port)
      throws IOException {
    OutputStream output = socket.getOutputStream();
    InputStream input = socket.getInputStream();
    output.write(new byte[] {5, 1, 0});
    output.flush();
    byte[] greeting = readFully(input, 2);
    assertEquals(5, greeting[0] & 0xFF);
    assertEquals(0, greeting[1] & 0xFF);
    socks5Request(output, 1, target.getAddress(), port);
    assertEquals(0, readFully(input, 10)[1] & 0xFF);
  }

  private static void socks5Request(OutputStream output, int command, byte[] address, int port)
      throws IOException {
    ByteArrayOutputStream request = new ByteArrayOutputStream();
    request.write(5);
    request.write(command);
    request.write(0);
    request.write(address.length == 4 ? 1 : address.length == 16 ? 4 : 3);
    if (address.length == 4 || address.length == 16) {
      request.write(address);
    } else {
      request.write(address.length);
      request.write(address);
    }
    request.write((port >> 8) & 0xFF);
    request.write(port & 0xFF);
    output.write(request.toByteArray());
    output.flush();
  }

  private static String echoThrough(Socket socket, String payload) throws IOException {
    socket.setSoTimeout(3000);
    socket.getOutputStream().write(payload.getBytes(StandardCharsets.US_ASCII));
    socket.getOutputStream().flush();
    byte[] buffer = readFully(socket.getInputStream(), payload.length());
    return new String(buffer, StandardCharsets.US_ASCII);
  }

  private static String connectThroughHttpProxy(Socket socket, String authority, String authHeader)
      throws IOException {
    socket.setSoTimeout(3000);
    StringBuilder request = new StringBuilder();
    request.append("CONNECT ").append(authority).append(" HTTP/1.1\r\n");
    request.append("Host: ").append(authority).append("\r\n");
    if (authHeader != null) {
      request.append("Proxy-Authorization: ").append(authHeader).append("\r\n");
    }
    request.append("\r\n");
    socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.US_ASCII));
    socket.getOutputStream().flush();
    String status = readLine(socket.getInputStream());
    String line;
    while (!(line = readLine(socket.getInputStream())).isEmpty()) {
      // drain headers
    }
    return status;
  }

  @Test
  void start_socks5NoAuth_tunnelsToTarget() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      socks5Connect(client, InetAddress.getByName(LOOPBACK), echo.port());

      assertEquals("ping", echoThrough(client, "ping"));
    }
  }

  @Test
  void start_socks5DomainName_resolvesAndTunnels() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().family(AddressFamily.IPV4).build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      assertEquals(0, socks5Greeting(client, true));
      OutputStream output = client.getOutputStream();
      InputStream input = client.getInputStream();
      byte[] domain = "localhost".getBytes(StandardCharsets.US_ASCII);
      ByteArrayOutputStream request = new ByteArrayOutputStream();
      request.write(5);
      request.write(1);
      request.write(0);
      request.write(3);
      request.write(domain.length);
      request.write(domain);
      request.write((echo.port() >> 8) & 0xFF);
      request.write(echo.port() & 0xFF);
      output.write(request.toByteArray());
      output.flush();
      assertEquals(0, readFully(input, 10)[1] & 0xFF);

      assertEquals("hey", echoThrough(client, "hey"));
    }
  }

  @Test
  void start_socks5PayloadPipelinedWithHandshake_isRelayed() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      ByteArrayOutputStream pipeline = new ByteArrayOutputStream();
      pipeline.write(new byte[] {5, 1, 0});
      pipeline.write(new byte[] {5, 1, 0, 1, 127, 0, 0, 1});
      pipeline.write((echo.port() >> 8) & 0xFF);
      pipeline.write(echo.port() & 0xFF);
      pipeline.write("early".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().write(pipeline.toByteArray());
      client.getOutputStream().flush();

      InputStream input = client.getInputStream();
      assertEquals(0, readFully(input, 2)[1] & 0xFF);
      assertEquals(0, readFully(input, 10)[1] & 0xFF);
      byte[] echoed = readFully(input, 5);
      assertEquals("early", new String(echoed, StandardCharsets.US_ASCII));
    }
  }

  @Test
  void start_httpConnectPayloadPipelinedWithRequest_isRelayed() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      String authority = LOOPBACK + ":" + echo.port();
      ByteArrayOutputStream pipeline = new ByteArrayOutputStream();
      pipeline.write(
          ("CONNECT " + authority + " HTTP/1.1\r\nHost: " + authority + "\r\n\r\n")
              .getBytes(StandardCharsets.US_ASCII));
      pipeline.write("early".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().write(pipeline.toByteArray());
      client.getOutputStream().flush();

      InputStream input = client.getInputStream();
      String status = readLine(input);
      String line;
      while (!(line = readLine(input)).isEmpty()) {
        // drain headers
      }
      assertTrue(status.startsWith("HTTP/1.1 200"), status);
      byte[] echoed = readFully(input, 5);
      assertEquals("early", new String(echoed, StandardCharsets.US_ASCII));
    }
  }

  @Test
  void start_socks5Auth_requiresValidCredentials() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy =
            startProxy(baseConfig().proxyUsername("user").proxyPassword("pass").build())) {
      try (Socket rejected = new Socket(LOOPBACK, proxy.localPort())) {
        rejected.setSoTimeout(3000);
        rejected.getOutputStream().write(new byte[] {5, 1, 0});
        rejected.getOutputStream().flush();
        byte[] greeting = readFully(rejected.getInputStream(), 2);
        assertEquals((byte) 0xFF, greeting[1]);
      }

      try (Socket wrong = new Socket(LOOPBACK, proxy.localPort())) {
        wrong.setSoTimeout(3000);
        assertEquals(2, socks5Greeting(wrong, false));
        wrong.getOutputStream().write(new byte[] {1, 4, 'u', 's', 'e', 'r', 3, 'b', 'a', 'd'});
        wrong.getOutputStream().flush();
        byte[] authReply = readFully(wrong.getInputStream(), 2);
        assertEquals(1, authReply[1] & 0xFF);
      }

      try (Socket accepted = new Socket(LOOPBACK, proxy.localPort())) {
        accepted.setSoTimeout(3000);
        assertEquals(2, socks5Greeting(accepted, false));
        accepted
            .getOutputStream()
            .write(new byte[] {1, 4, 'u', 's', 'e', 'r', 4, 'p', 'a', 's', 's'});
        accepted.getOutputStream().flush();
        assertEquals(0, readFully(accepted.getInputStream(), 2)[1] & 0xFF);
        socks5Request(
            accepted.getOutputStream(),
            1,
            InetAddress.getByName(LOOPBACK).getAddress(),
            echo.port());
        assertEquals(0, readFully(accepted.getInputStream(), 10)[1] & 0xFF);

        assertEquals("auth", echoThrough(accepted, "auth"));
      }
    }
  }

  @Test
  void start_socks5UnsupportedCommand_repliesCommandNotSupported() throws Exception {
    try (ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      assertEquals(0, socks5Greeting(client, true));
      socks5Request(client.getOutputStream(), 2, InetAddress.getByName(LOOPBACK).getAddress(), 80);

      byte[] reply = readFully(client.getInputStream(), 10);
      assertEquals(7, reply[1] & 0xFF);
    }
  }

  @Test
  void start_socks5RefusedTarget_repliesConnectionRefused() throws Exception {
    int closedPort;
    try (ServerSocket probe = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      closedPort = probe.getLocalPort();
    }
    try (ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      assertEquals(0, socks5Greeting(client, true));
      socks5Request(
          client.getOutputStream(), 1, InetAddress.getByName(LOOPBACK).getAddress(), closedPort);

      byte[] reply = readFully(client.getInputStream(), 10);
      assertEquals(5, reply[1] & 0xFF);
    }
  }

  @Test
  void start_httpConnectNoAuth_tunnelsToTarget() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      String status = connectThroughHttpProxy(client, LOOPBACK + ":" + echo.port(), null);

      assertTrue(status.startsWith("HTTP/1.1 200"), status);
      assertEquals("post", echoThrough(client, "post"));
    }
  }

  @Test
  void start_httpConnectAuth_enforcesBasicCredentials() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy =
            startProxy(baseConfig().proxyUsername("user").proxyPassword("pass").build())) {
      try (Socket anonymous = new Socket(LOOPBACK, proxy.localPort())) {
        String status = connectThroughHttpProxy(anonymous, LOOPBACK + ":" + echo.port(), null);
        assertTrue(status.startsWith("HTTP/1.1 407"), status);
      }

      try (Socket authorized = new Socket(LOOPBACK, proxy.localPort())) {
        String expected = "Basic " + ProxyIo.basicAuth("user", "pass");
        String status = connectThroughHttpProxy(authorized, LOOPBACK + ":" + echo.port(), expected);
        assertTrue(status.startsWith("HTTP/1.1 200"), status);
        assertEquals("ok", echoThrough(authorized, "ok"));
      }
    }
  }

  @Test
  void start_httpNonConnect_replies405WithAllowHeader() throws Exception {
    try (ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      client
          .getOutputStream()
          .write(
              "GET http://example.com/ HTTP/1.1\r\nHost: example.com\r\n\r\n"
                  .getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      InputStream input = client.getInputStream();
      String status = readLine(input);

      assertTrue(status.startsWith("HTTP/1.1 405"), status);
      boolean allowHeader = false;
      String line;
      while (!(line = readLine(input)).isEmpty()) {
        if (line.equalsIgnoreCase("Allow: CONNECT")) {
          allowHeader = true;
        }
      }
      assertTrue(allowHeader);
    }
  }

  @Test
  void start_httpConnectRefusedTarget_replies502() throws Exception {
    int closedPort;
    try (ServerSocket probe = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      closedPort = probe.getLocalPort();
    }
    try (ProxyServer proxy = startProxy(baseConfig().build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      String status = connectThroughHttpProxy(client, LOOPBACK + ":" + closedPort, null);

      assertTrue(status.startsWith("HTTP/1.1 502"), status);
    }
  }

  @Test
  void start_accessPolicy_deniesClientFromDisallowedHost() throws Exception {
    RunConfig config =
        baseConfig().accessPolicy(new AccessPolicy(List.of("10.255.255.0/24"), List.of())).build();
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(config);
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(3000);
      assertEquals(-1, client.getInputStream().read());
    }
  }

  @Test
  void start_idleTimeout_closesTunnel() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().idleTimeout(Duration.ofMillis(200)).build());
        Socket client = new Socket(LOOPBACK, proxy.localPort())) {
      socks5Connect(client, InetAddress.getByName(LOOPBACK), echo.port());
      assertEquals("x", echoThrough(client, "x"));
      assertEquals(-1, client.getInputStream().read());
    }
  }

  @Test
  void start_tlsListener_socks5TunnelsThroughTls() throws Exception {
    RunConfig config =
        baseConfig().ssl(true).sslCert(TlsFixtures.cert()).sslKey(TlsFixtures.key()).build();
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(config);
        SSLSocket client =
            (SSLSocket)
                TlsContexts.insecureContext()
                    .getSocketFactory()
                    .createSocket(LOOPBACK, proxy.localPort())) {
      client.setSoTimeout(5000);
      client.startHandshake();
      socks5Connect(client, InetAddress.getByName(LOOPBACK), echo.port());

      assertEquals("tls", echoThrough(client, "tls"));
    }
  }

  @Test
  void start_concurrentSocksClients_areServedIndependently() throws Exception {
    try (EchoServer echo = new EchoServer();
        ProxyServer proxy = startProxy(baseConfig().build());
        Socket first = new Socket(LOOPBACK, proxy.localPort());
        Socket second = new Socket(LOOPBACK, proxy.localPort())) {
      first.setSoTimeout(3000);
      second.setSoTimeout(3000);
      socks5Connect(first, InetAddress.getByName(LOOPBACK), echo.port());
      socks5Connect(second, InetAddress.getByName(LOOPBACK), echo.port());
      assertEquals("one", echoThrough(first, "one"));
      assertEquals("two", echoThrough(second, "two"));
    }
  }

  @Test
  void close_unblocksStartAndReleasesPort() throws Exception {
    ProxyServer proxy = ProxyServer.bind(baseConfig().build());
    Thread thread =
        new Thread(
            () -> {
              try {
                proxy.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "proxy-close-test");
    thread.start();

    assertTrue(proxy.isRunning());
    int port = proxy.localPort();
    assertTrue(port > 0);

    proxy.close();
    thread.join(3000);

    assertFalse(thread.isAlive());
    assertFalse(proxy.isRunning());
    assertEquals(-1, proxy.localPort());
    try (ServerSocket rebound = new ServerSocket(port, 5, InetAddress.getByName(LOOPBACK))) {
      assertEquals(port, rebound.getLocalPort());
    }
  }
}
