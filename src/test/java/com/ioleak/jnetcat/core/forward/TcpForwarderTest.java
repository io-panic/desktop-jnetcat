package com.ioleak.jnetcat.core.forward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.EchoServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class TcpForwarderTest {

  private static final String LOOPBACK = "127.0.0.1";

  private static ForwardSpec localTo(String targetHost, int targetPort) {
    return new ForwardSpec(LOOPBACK, 0, targetHost, targetPort);
  }

  private static RunConfig.Builder baseConfig(ForwardSpec... specs) {
    return RunConfig.builder()
        .mode(Mode.FORWARD)
        .forwards(List.of(specs))
        .connectTimeout(Duration.ofSeconds(2))
        .outputFormat(OutputFormat.SILENT);
  }

  private static TcpForwarder startForwarder(RunConfig config) throws IOException {
    TcpForwarder forwarder = TcpForwarder.bind(config);
    Thread thread =
        new Thread(
            () -> {
              try {
                forwarder.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "forwarder-test");
    thread.setDaemon(true);
    thread.start();
    return forwarder;
  }

  private static void readFully(InputStream input, byte[] buffer) throws IOException {
    int total = 0;
    while (total < buffer.length) {
      int read = input.read(buffer, total, buffer.length - total);
      if (read < 0) {
        break;
      }
      total += read;
    }
    if (total != buffer.length) {
      throw new IOException("Expected " + buffer.length + " bytes, got " + total);
    }
  }

  private static String roundTrip(int port, String payload) throws IOException {
    try (Socket client = new Socket(LOOPBACK, port)) {
      client.setSoTimeout(3000);
      client.getOutputStream().write(payload.getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      byte[] response = new byte[payload.length() + 2];
      readFully(client.getInputStream(), response);
      return new String(response, StandardCharsets.US_ASCII);
    }
  }

  @Test
  void start_relaysDataBothWays() throws Exception {
    try (EchoServer echo = new EchoServer();
        TcpForwarder forwarder =
            startForwarder(baseConfig(localTo(LOOPBACK, echo.port())).build());
        Socket client = new Socket(LOOPBACK, forwarder.localPort())) {
      client.setSoTimeout(3000);
      OutputStream output = client.getOutputStream();
      InputStream input = client.getInputStream();

      output.write("hello".getBytes(StandardCharsets.US_ASCII));
      output.flush();
      byte[] buffer = new byte[5];
      readFully(input, buffer);
      assertEquals("hello", new String(buffer, StandardCharsets.US_ASCII));

      output.write("world".getBytes(StandardCharsets.US_ASCII));
      output.flush();
      readFully(input, buffer);
      assertEquals("world", new String(buffer, StandardCharsets.US_ASCII));
    }
  }

  @Test
  void start_halfClosePropagatesEofAndReturnsFinalReply() throws Exception {
    try (ServerSocket target = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Thread responder =
          new Thread(
              () -> {
                try (Socket socket = target.accept()) {
                  String request =
                      new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
                  socket
                      .getOutputStream()
                      .write(("reply:" + request).getBytes(StandardCharsets.US_ASCII));
                  socket.getOutputStream().flush();
                } catch (IOException ignored) {
                  // test helper
                }
              },
              "half-close-responder");
      responder.setDaemon(true);
      responder.start();

      try (TcpForwarder forwarder =
              startForwarder(baseConfig(localTo(LOOPBACK, target.getLocalPort())).build());
          Socket client = new Socket(LOOPBACK, forwarder.localPort())) {
        client.setSoTimeout(3000);
        client.getOutputStream().write("ping".getBytes(StandardCharsets.US_ASCII));
        client.getOutputStream().flush();
        client.shutdownOutput();

        String response =
            new String(client.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
        assertEquals("reply:ping", response);
        responder.join(2000);
      }
    }
  }

  @Test
  void start_concurrentClients_areRelayedIndependently() throws Exception {
    try (EchoServer echo = new EchoServer();
        TcpForwarder forwarder =
            startForwarder(baseConfig(localTo(LOOPBACK, echo.port())).build());
        Socket first = new Socket(LOOPBACK, forwarder.localPort());
        Socket second = new Socket(LOOPBACK, forwarder.localPort())) {
      first.setSoTimeout(3000);
      second.setSoTimeout(3000);
      first.getOutputStream().write("one".getBytes(StandardCharsets.US_ASCII));
      first.getOutputStream().flush();
      second.getOutputStream().write("two".getBytes(StandardCharsets.US_ASCII));
      second.getOutputStream().flush();

      byte[] firstBuffer = new byte[3];
      byte[] secondBuffer = new byte[3];
      readFully(first.getInputStream(), firstBuffer);
      readFully(second.getInputStream(), secondBuffer);
      assertEquals("one", new String(firstBuffer, StandardCharsets.US_ASCII));
      assertEquals("two", new String(secondBuffer, StandardCharsets.US_ASCII));
    }
  }

  @Test
  void start_targetDown_closesClientAndKeepsListening() throws Exception {
    int closedPort;
    try (ServerSocket probe = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      closedPort = probe.getLocalPort();
    }
    try (EchoServer echo = new EchoServer();
        TcpForwarder forwarder =
            startForwarder(
                baseConfig(localTo(LOOPBACK, closedPort), localTo(LOOPBACK, echo.port()))
                    .build())) {
      List<Integer> ports = forwarder.localPorts();
      assertEquals(2, ports.size());

      try (Socket dead = new Socket(LOOPBACK, ports.get(0))) {
        dead.setSoTimeout(3000);
        assertEquals(-1, dead.getInputStream().read());
      }

      try (Socket alive = new Socket(LOOPBACK, ports.get(1))) {
        alive.setSoTimeout(3000);
        alive.getOutputStream().write("ok".getBytes(StandardCharsets.US_ASCII));
        alive.getOutputStream().flush();
        byte[] buffer = new byte[2];
        readFully(alive.getInputStream(), buffer);
        assertEquals("ok", new String(buffer, StandardCharsets.US_ASCII));
      }
    }
  }

  @Test
  void start_accessPolicy_deniesClientFromDisallowedHost() throws Exception {
    try (EchoServer echo = new EchoServer()) {
      RunConfig config =
          baseConfig(localTo(LOOPBACK, echo.port()))
              .accessPolicy(new AccessPolicy(List.of("10.255.255.0/24"), List.of()))
              .build();
      try (TcpForwarder forwarder = startForwarder(config);
          Socket client = new Socket(LOOPBACK, forwarder.localPort())) {
        client.setSoTimeout(3000);
        assertEquals(-1, client.getInputStream().read());
      }
    }
  }

  @Test
  void start_idleTimeout_closesQuietSession() throws Exception {
    try (EchoServer echo = new EchoServer()) {
      RunConfig config =
          baseConfig(localTo(LOOPBACK, echo.port())).idleTimeout(Duration.ofMillis(200)).build();
      try (TcpForwarder forwarder = startForwarder(config);
          Socket client = new Socket(LOOPBACK, forwarder.localPort())) {
        client.setSoTimeout(3000);
        client.getOutputStream().write("x".getBytes(StandardCharsets.US_ASCII));
        client.getOutputStream().flush();
        assertEquals('x', client.getInputStream().read());
        assertEquals(-1, client.getInputStream().read());
      }
    }
  }

  @Test
  void start_multipleSpecs_routeEachListenerToItsTarget() throws Exception {
    try (EchoServer first = new EchoServer("A:");
        EchoServer second = new EchoServer("B:")) {
      RunConfig config =
          baseConfig(localTo(LOOPBACK, first.port()), localTo(LOOPBACK, second.port())).build();
      try (TcpForwarder forwarder = startForwarder(config)) {
        List<Integer> ports = forwarder.localPorts();
        assertEquals(2, ports.size());
        assertEquals("A:ping", roundTrip(ports.get(0), "ping"));
        assertEquals("B:pong", roundTrip(ports.get(1), "pong"));
      }
    }
  }

  @Test
  void bind_unresolvableTarget_throws() {
    RunConfig config = baseConfig(localTo("no-such-host.invalid", 80)).resolveDns(false).build();

    IOException ex = assertThrows(IOException.class, () -> TcpForwarder.bind(config));

    assertTrue(
        ex.getMessage().contains("Cannot resolve forward target no-such-host.invalid"),
        ex.getMessage());
  }

  @Test
  void bind_portAlreadyInUse_throws() throws Exception {
    try (ServerSocket blocker = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK));
        EchoServer echo = new EchoServer()) {
      RunConfig config =
          baseConfig(new ForwardSpec(LOOPBACK, blocker.getLocalPort(), LOOPBACK, echo.port()))
              .build();

      IOException ex = assertThrows(IOException.class, () -> TcpForwarder.bind(config));

      assertTrue(ex.getMessage().contains("Cannot bind forward"), ex.getMessage());
    }
  }

  @Test
  void close_unblocksStartAndReleasesPorts() throws Exception {
    try (EchoServer echo = new EchoServer()) {
      TcpForwarder forwarder =
          TcpForwarder.bind(baseConfig(localTo(LOOPBACK, echo.port())).build());
      Thread thread =
          new Thread(
              () -> {
                try {
                  forwarder.start();
                } catch (IOException ignored) {
                  // closed
                }
              },
              "forwarder-close-test");
      thread.start();

      assertTrue(forwarder.isRunning());
      int port = forwarder.localPort();
      assertTrue(port > 0);

      forwarder.close();
      thread.join(3000);

      assertFalse(thread.isAlive());
      assertFalse(forwarder.isRunning());
      assertEquals(-1, forwarder.localPort());
      assertTrue(forwarder.localPorts().isEmpty());
      try (ServerSocket rebound = new ServerSocket(port, 5, InetAddress.getByName(LOOPBACK))) {
        assertEquals(port, rebound.getLocalPort());
      }
    }
  }
}
