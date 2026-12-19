package com.ioleak.jnetcat.core.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.ProxyConfig;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.tcp.TcpClient;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.EchoServer;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ProxyConnectorTest {

  private static final String LOOPBACK = "127.0.0.1";

  @FunctionalInterface
  private interface ProxyHandler {
    void handle(Socket socket) throws IOException;
  }

  /** Minimal scripted proxy: runs the handler on the accepted socket in a daemon thread. */
  private static final class FakeProxy implements AutoCloseable {

    private final ServerSocket server;
    private final Thread thread;

    FakeProxy(ProxyHandler handler) throws IOException {
      this.server = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK));
      this.thread =
          new Thread(
              () -> {
                try (Socket client = server.accept()) {
                  client.setSoTimeout(3000);
                  handler.handle(client);
                } catch (IOException ignored) {
                  // test helper
                }
              },
              "fake-proxy");
      thread.setDaemon(true);
      thread.start();
    }

    int port() {
      return server.getLocalPort();
    }

    @Override
    public void close() throws IOException {
      server.close();
    }
  }

  private static void echoOnce(Socket socket, String payload) throws IOException {
    socket.setSoTimeout(2000);
    socket.getOutputStream().write(payload.getBytes(StandardCharsets.US_ASCII));
    socket.getOutputStream().flush();
    byte[] buffer = ProxyIo.readFully(socket.getInputStream(), payload.length());
    assertEquals(payload, new String(buffer, StandardCharsets.US_ASCII));
  }

  @Test
  void connect_httpProxy_sendsConnectWithBasicAuthAndTunnels() throws Exception {
    AtomicReference<String> captured = new AtomicReference<>();
    try (FakeProxy proxy =
            new FakeProxy(
                socket -> {
                  InputStream input = socket.getInputStream();
                  StringBuilder request = new StringBuilder();
                  int value;
                  while ((value = input.read()) >= 0) {
                    request.append((char) value);
                    if (request.toString().endsWith("\r\n\r\n")) {
                      break;
                    }
                  }
                  captured.set(request.toString());
                  ProxyIo.writeAscii(
                      socket.getOutputStream(), "HTTP/1.1 200 Connection Established\r\n\r\n");
                  readAndEchoOnce(socket);
                });
        Socket socket = new Socket()) {
      ProxyConfig config = new ProxyConfig(ProxyType.HTTP, LOOPBACK, proxy.port(), "user", "pass");
      ProxyConnector.connect(
          socket,
          config,
          InetAddress.getByName(LOOPBACK),
          InetAddress.getByName("10.0.0.5"),
          443,
          2000);

      String request = captured.get();
      assertTrue(request.startsWith("CONNECT 10.0.0.5:443 HTTP/1.1\r\n"), request);
      assertTrue(request.contains("Host: 10.0.0.5:443\r\n"), request);
      assertTrue(request.contains("Proxy-Authorization: Basic dXNlcjpwYXNz\r\n"), request);
      echoOnce(socket, "ping");
    }
  }

  private static void readAndEchoOnce(Socket socket) throws IOException {
    byte[] buffer = new byte[4];
    int read = socket.getInputStream().read(buffer);
    if (read > 0) {
      socket.getOutputStream().write(buffer, 0, read);
      socket.getOutputStream().flush();
    }
  }

  @Test
  void connect_httpProxy_errorResponse_throws() throws Exception {
    try (FakeProxy proxy =
            new FakeProxy(
                socket ->
                    ProxyIo.writeAscii(
                        socket.getOutputStream(),
                        "HTTP/1.1 407 Proxy Authentication Required\r\nContent-Length: 0\r\n\r\n"));
        Socket socket = new Socket()) {
      ProxyConfig config = new ProxyConfig(ProxyType.HTTP, LOOPBACK, proxy.port(), null, null);

      IOException ex =
          assertThrows(
              IOException.class,
              () ->
                  ProxyConnector.connect(
                      socket,
                      config,
                      InetAddress.getByName(LOOPBACK),
                      InetAddress.getByName("10.0.0.5"),
                      443,
                      2000));

      assertTrue(ex.getMessage().contains("Proxy CONNECT failed: HTTP/1.1 407"), ex.getMessage());
    }
  }

  @Test
  void connect_socks5Proxy_sendsGreetingAuthAndConnect() throws Exception {
    AtomicReference<String> greeting = new AtomicReference<>();
    AtomicReference<String> auth = new AtomicReference<>();
    AtomicReference<String> connect = new AtomicReference<>();
    try (FakeProxy proxy =
            new FakeProxy(
                socket -> {
                  InputStream input = socket.getInputStream();
                  OutputStream output = socket.getOutputStream();
                  byte[] head = ProxyIo.readFully(input, 2);
                  byte[] methods = ProxyIo.readFully(input, head[1] & 0xFF);
                  greeting.set((head[0] & 0xFF) + ":" + Arrays.toString(methods));
                  output.write(new byte[] {5, 2});
                  output.flush();

                  int version = ProxyIo.readByte(input);
                  String user =
                      new String(
                          ProxyIo.readFully(input, ProxyIo.readByte(input)),
                          StandardCharsets.UTF_8);
                  String pass =
                      new String(
                          ProxyIo.readFully(input, ProxyIo.readByte(input)),
                          StandardCharsets.UTF_8);
                  auth.set(version + ":" + user + ":" + pass);
                  output.write(new byte[] {1, 0});
                  output.flush();

                  byte[] request = ProxyIo.readFully(input, 4);
                  byte[] address = ProxyIo.readFully(input, 4);
                  byte[] port = ProxyIo.readFully(input, 2);
                  connect.set(
                      (request[0] & 0xFF)
                          + ":"
                          + (request[1] & 0xFF)
                          + ":"
                          + (request[3] & 0xFF)
                          + ":"
                          + (address[0] & 0xFF)
                          + "."
                          + (address[1] & 0xFF)
                          + "."
                          + (address[2] & 0xFF)
                          + "."
                          + (address[3] & 0xFF)
                          + ":"
                          + (((port[0] & 0xFF) << 8) | (port[1] & 0xFF)));
                  output.write(new byte[] {5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
                  output.flush();
                  readAndEchoOnce(socket);
                });
        Socket socket = new Socket()) {
      ProxyConfig config =
          new ProxyConfig(ProxyType.SOCKS5, LOOPBACK, proxy.port(), "user", "pass");
      ProxyConnector.connect(
          socket,
          config,
          InetAddress.getByName(LOOPBACK),
          InetAddress.getByName("10.0.0.5"),
          8080,
          2000);

      assertEquals("5:[0, 2]", greeting.get());
      assertEquals("1:user:pass", auth.get());
      assertEquals("5:1:1:10.0.0.5:8080", connect.get());
      echoOnce(socket, "ping");
    }
  }

  @Test
  void connect_socks5Proxy_refusedReply_throws() throws Exception {
    try (FakeProxy proxy =
            new FakeProxy(
                socket -> {
                  InputStream input = socket.getInputStream();
                  OutputStream output = socket.getOutputStream();
                  ProxyIo.readFully(input, 2);
                  ProxyIo.readFully(input, 1);
                  output.write(new byte[] {5, 0});
                  output.flush();
                  byte[] request = ProxyIo.readFully(input, 4);
                  int addressLength = (request[3] & 0xFF) == 1 ? 4 : 16;
                  ProxyIo.readFully(input, addressLength + 2);
                  output.write(new byte[] {5, 5, 0, 1, 0, 0, 0, 0, 0, 0});
                  output.flush();
                });
        Socket socket = new Socket()) {
      ProxyConfig config = new ProxyConfig(ProxyType.SOCKS5, LOOPBACK, proxy.port(), null, null);

      IOException ex =
          assertThrows(
              IOException.class,
              () ->
                  ProxyConnector.connect(
                      socket,
                      config,
                      InetAddress.getByName(LOOPBACK),
                      InetAddress.getByName("10.0.0.5"),
                      3306,
                      2000));

      assertTrue(
          ex.getMessage().contains("Proxy CONNECT failed: connection refused"), ex.getMessage());
    }
  }

  @Test
  void connect_socks5Proxy_authFailure_throws() throws Exception {
    try (FakeProxy proxy =
            new FakeProxy(
                socket -> {
                  InputStream input = socket.getInputStream();
                  OutputStream output = socket.getOutputStream();
                  byte[] head = ProxyIo.readFully(input, 2);
                  ProxyIo.readFully(input, head[1] & 0xFF);
                  output.write(new byte[] {5, 2});
                  output.flush();
                  ProxyIo.readByte(input);
                  ProxyIo.readFully(input, ProxyIo.readByte(input));
                  ProxyIo.readFully(input, ProxyIo.readByte(input));
                  output.write(new byte[] {1, 1});
                  output.flush();
                });
        Socket socket = new Socket()) {
      ProxyConfig config =
          new ProxyConfig(ProxyType.SOCKS5, LOOPBACK, proxy.port(), "user", "wrong");

      IOException ex =
          assertThrows(
              IOException.class,
              () ->
                  ProxyConnector.connect(
                      socket,
                      config,
                      InetAddress.getByName(LOOPBACK),
                      InetAddress.getByName("10.0.0.5"),
                      3306,
                      2000));

      assertTrue(ex.getMessage().contains("authentication failed"), ex.getMessage());
    }
  }

  @Test
  void tcpClientThroughProxyServer_relaysDataForHttpAndSocks5() throws Exception {
    try (EchoServer echo = new EchoServer()) {
      for (ProxyType type : new ProxyType[] {ProxyType.HTTP, ProxyType.SOCKS5}) {
        RunConfig proxyConfig =
            RunConfig.builder()
                .mode(Mode.PROXY)
                .port(0)
                .connectTimeout(Duration.ofSeconds(2))
                .outputFormat(OutputFormat.SILENT)
                .build();
        ProxyServer proxy = ProxyServer.bind(proxyConfig);
        Thread proxyThread =
            new Thread(
                () -> {
                  try {
                    proxy.start();
                  } catch (IOException ignored) {
                    // closed
                  }
                },
                "proxy-connector-test");
        proxyThread.setDaemon(true);
        proxyThread.start();
        try {
          RunConfig clientConfig =
              RunConfig.builder()
                  .mode(Mode.CLIENT)
                  .host(LOOPBACK)
                  .port(echo.port())
                  .proxyType(type)
                  .proxyHost(LOOPBACK)
                  .proxyPort(proxy.localPort())
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .build();
          RecordingSink sink = new RecordingSink();
          TcpClient client =
              new TcpClient(
                  clientConfig,
                  sink,
                  new ByteArrayInputStream("via-proxy\n".getBytes(StandardCharsets.UTF_8)));

          client.start();

          assertEquals("via-proxy\n", sink.sentText(), type + " sent");
          assertEquals("via-proxy\n", sink.receivedText(), type + " received");
        } finally {
          proxy.close();
          proxyThread.join(2000);
        }
      }
    }
  }
}
