package com.ioleak.jnetcat.core.tcp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.config.TlsConfig;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TcpServerTest {

  private static final int TIMEOUT_SECONDS = 3;
  private static final String LOOPBACK = "127.0.0.1";

  @TempDir Path tempDir;

  private ExecutorService executor;

  @BeforeEach
  void setUp() {
    executor = Executors.newCachedThreadPool();
  }

  @AfterEach
  void tearDown() {
    executor.shutdownNow();
  }

  private static RunConfig.Builder serverBuilder(ServerKind kind) {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .host(LOOPBACK)
        .port(0)
        .serverKind(kind)
        .readStdin(false)
        .outputFormat(OutputFormat.SILENT);
  }

  private static RunConfig serverConfig(ServerKind kind, boolean keepOpen) {
    return serverBuilder(kind).keepListening(keepOpen).build();
  }

  private Future<?> startAsync(TcpServer server) {
    return executor.submit(
        () -> {
          server.start();
          return null;
        });
  }

  @Test
  void echo_roundTrip_keepsBinaryBytes() throws Exception {
    RecordingSink sink = new RecordingSink();
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, false), sink);
    Future<?> future = startAsync(server);

    byte[] payload = new byte[256];
    for (int i = 0; i < payload.length; i++) {
      payload[i] = (byte) i;
    }

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      client.getOutputStream().write(payload);
      client.getOutputStream().flush();
      assertArrayEquals(payload, client.getInputStream().readNBytes(payload.length));
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertArrayEquals(payload, sink.received());
    assertArrayEquals(payload, sink.sent());
  }

  @Test
  void basic_neverReplies() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.BASIC, false), new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(300);
      client.getOutputStream().write("hello".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      assertThrows(SocketTimeoutException.class, () -> client.getInputStream().read(new byte[16]));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void localPort_reflectsBoundPortAndResetsOnClose() throws IOException {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.BASIC, false), new RecordingSink());

    assertTrue(server.localPort() > 0);
    assertTrue(server.isRunning());

    server.close();

    assertEquals(-1, server.localPort());
    assertFalse(server.isRunning());
  }

  @Test
  void close_whileWaitingForConnection_stopsServer() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, true), new RecordingSink());
    Future<?> future = startAsync(server);

    server.close();

    future.get(2, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
  }

  @Test
  void close_withActiveConnection_closesServerAndClient() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, true), new RecordingSink());
    Future<?> future = startAsync(server);

    Socket client = new Socket(LOOPBACK, server.localPort());
    client.setSoTimeout(2000);
    try {
      byte[] payload = "ping".getBytes(StandardCharsets.US_ASCII);
      client.getOutputStream().write(payload);
      client.getOutputStream().flush();
      assertArrayEquals(payload, client.getInputStream().readNBytes(payload.length));

      // The server is now blocked reading from this connection
      server.close();

      assertEquals(-1, client.getInputStream().read());
    } finally {
      client.close();
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
  }

  @Test
  void keepOpen_servesSeveralConnectionsInARow() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, true), new RecordingSink());
    Future<?> future = startAsync(server);

    for (String message : List.of("one", "two", "three")) {
      try (Socket client = new Socket(LOOPBACK, server.localPort())) {
        client.setSoTimeout(2000);
        byte[] payload = message.getBytes(StandardCharsets.US_ASCII);
        client.getOutputStream().write(payload);
        client.getOutputStream().flush();
        assertArrayEquals(payload, client.getInputStream().readNBytes(payload.length));
      }
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void keepOpenFalse_stopsAfterFirstConnection() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, false), new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      client.getOutputStream().write('x');
      client.getOutputStream().flush();
      assertArrayEquals(new byte[] {'x'}, client.getInputStream().readNBytes(1));
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
  }

  @Test
  void idleTimeout_closesSilentConnection() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.ECHO)
            .keepListening(true)
            .idleTimeout(java.time.Duration.ofMillis(300))
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      long startNanos = System.nanoTime();
      assertEquals(-1, client.getInputStream().read());
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
      assertTrue(
          elapsedMs < 2000,
          "server should have closed the idle connection quickly, took " + elapsedMs + " ms");
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void shExec_repliesWithCommandOutput() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.BASIC)
            .execMode(ExecMode.SH_EXEC)
            .execCommand("echo jnetcat-exec")
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(5000);
      String reply = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(reply.toLowerCase(Locale.ROOT).contains("jnetcat-exec"), "reply was: " + reply);
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void shellHandler_repliesWithCommandOutput() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.SHELL, false), new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(5000);
      client.getOutputStream().write("echo jnetcat-shell\n".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      client.shutdownOutput();

      String reply = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(reply.toLowerCase(Locale.ROOT).contains("jnetcat-shell"), "reply was: " + reply);
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void shellHandler_trailingLineWithoutNewline_executedAtEof() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.SHELL, false), new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(5000);
      client.getOutputStream().write("echo tail-eof".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      client.shutdownOutput();

      String reply = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertTrue(reply.toLowerCase(Locale.ROOT).contains("tail-eof"), "reply was: " + reply);
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void bind_nonLocalAddress_throwsIOException() {
    RunConfig config = RunConfig.builder().mode(Mode.SERVER).host("203.0.113.1").port(0).build();

    IOException ex =
        assertThrows(IOException.class, () -> TcpServer.bind(config, new RecordingSink()));

    assertTrue(ex.getMessage().contains("Cannot bind"), ex.getMessage());
  }

  @Test
  void bind_withClientConfig_throwsIllegalArgument() {
    RunConfig clientConfig = RunConfig.builder().host(LOOPBACK).port(8080).build();

    assertThrows(
        IllegalArgumentException.class, () -> TcpServer.bind(clientConfig, new RecordingSink()));
  }

  @Test
  void keepOpen_servesClientsConcurrently() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, true), new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client1 = new Socket(LOOPBACK, server.localPort());
        Socket client2 = new Socket(LOOPBACK, server.localPort());
        Socket client3 = new Socket(LOOPBACK, server.localPort())) {
      client1.setSoTimeout(2000);
      client2.setSoTimeout(2000);
      client3.setSoTimeout(2000);

      // All three stay open: a sequential server would never answer the next ones
      client1.getOutputStream().write("one".getBytes(StandardCharsets.US_ASCII));
      client1.getOutputStream().flush();
      client2.getOutputStream().write("two".getBytes(StandardCharsets.US_ASCII));
      client2.getOutputStream().flush();
      client3.getOutputStream().write("three".getBytes(StandardCharsets.US_ASCII));
      client3.getOutputStream().flush();

      assertArrayEquals(
          "one".getBytes(StandardCharsets.US_ASCII), client1.getInputStream().readNBytes(3));
      assertArrayEquals(
          "two".getBytes(StandardCharsets.US_ASCII), client2.getInputStream().readNBytes(3));
      assertArrayEquals(
          "three".getBytes(StandardCharsets.US_ASCII), client3.getInputStream().readNBytes(5));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void maxConnections_limitsSimultaneousClients() throws Exception {
    RunConfig config = serverBuilder(ServerKind.ECHO).keepListening(true).maxConnections(1).build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    Socket client1 = new Socket(LOOPBACK, server.localPort());
    try (Socket client2 = new Socket(LOOPBACK, server.localPort())) {
      client1.setSoTimeout(2000);
      client2.setSoTimeout(400);

      // client1 is served and holds the only permit
      client1.getOutputStream().write('a');
      client1.getOutputStream().flush();
      assertArrayEquals(new byte[] {'a'}, client1.getInputStream().readNBytes(1));

      // client2 is connected (backlog) but cannot be served while the permit is held
      client2.getOutputStream().write('b');
      client2.getOutputStream().flush();
      assertThrows(SocketTimeoutException.class, () -> client2.getInputStream().read(new byte[1]));

      // releasing client1 lets client2 in
      client1.close();
      client2.setSoTimeout(2000);
      assertArrayEquals(new byte[] {'b'}, client2.getInputStream().readNBytes(1));
    } finally {
      client1.close();
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void close_closesAllActiveClients() throws Exception {
    TcpServer server = TcpServer.bind(serverConfig(ServerKind.ECHO, true), new RecordingSink());
    Future<?> future = startAsync(server);

    Socket client1 = new Socket(LOOPBACK, server.localPort());
    Socket client2 = new Socket(LOOPBACK, server.localPort());
    try {
      client1.setSoTimeout(2000);
      client2.setSoTimeout(2000);
      client1.getOutputStream().write('x');
      client1.getOutputStream().flush();
      assertArrayEquals(new byte[] {'x'}, client1.getInputStream().readNBytes(1));
      client2.getOutputStream().write('y');
      client2.getOutputStream().flush();
      assertArrayEquals(new byte[] {'y'}, client2.getInputStream().readNBytes(1));

      server.close();

      assertEquals(-1, client1.getInputStream().read());
      assertEquals(-1, client2.getInputStream().read());
    } finally {
      client1.close();
      client2.close();
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
  }

  @Test
  void stdin_isSentToConnectedClient() throws Exception {
    RunConfig config = serverBuilder(ServerKind.BASIC).keepListening(false).readStdin(true).build();
    InputStream stdin = new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.UTF_8));
    TcpServer server = TcpServer.bind(config, new RecordingSink(), stdin);
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      String received = new String(client.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals("hello\n", received);
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void stdin_isBroadcastToAllClientsWithKeepOpen() throws Exception {
    RunConfig config = serverBuilder(ServerKind.ECHO).keepListening(true).readStdin(true).build();
    PipedOutputStream stdinOut = new PipedOutputStream();
    PipedInputStream stdinIn = new PipedInputStream(stdinOut);
    TcpServer server = TcpServer.bind(config, new RecordingSink(), stdinIn);
    Future<?> future = startAsync(server);

    try (Socket client1 = new Socket(LOOPBACK, server.localPort());
        Socket client2 = new Socket(LOOPBACK, server.localPort())) {
      client1.setSoTimeout(2000);
      client2.setSoTimeout(2000);

      // both connections are accepted and served before stdin is written
      client1.getOutputStream().write('a');
      client1.getOutputStream().flush();
      assertArrayEquals(new byte[] {'a'}, client1.getInputStream().readNBytes(1));
      client2.getOutputStream().write('b');
      client2.getOutputStream().flush();
      assertArrayEquals(new byte[] {'b'}, client2.getInputStream().readNBytes(1));

      stdinOut.write("msg\n".getBytes(StandardCharsets.UTF_8));
      stdinOut.flush();

      assertArrayEquals(
          "msg\n".getBytes(StandardCharsets.UTF_8), client1.getInputStream().readNBytes(4));
      assertArrayEquals(
          "msg\n".getBytes(StandardCharsets.UTF_8), client2.getInputStream().readNBytes(4));

      stdinOut.close(); // EOF on stdin half-closes both clients
      assertEquals(-1, client1.getInputStream().read());
      assertEquals(-1, client2.getInputStream().read());
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void stdinEof_withNoShutdown_keepsClientsOpen() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.BASIC)
            .keepListening(false)
            .readStdin(true)
            .shutdownOnEof(false)
            .build();
    InputStream stdin = new ByteArrayInputStream("data\n".getBytes(StandardCharsets.US_ASCII));
    TcpServer server = TcpServer.bind(config, new RecordingSink(), stdin);
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(300);
      assertEquals(
          "data\n", new String(client.getInputStream().readNBytes(5), StandardCharsets.US_ASCII));
      assertThrows(SocketTimeoutException.class, () -> client.getInputStream().read(new byte[1]));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void serverWithReadStdinFalse_ignoresStdin() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.BASIC).keepListening(false).readStdin(false).build();
    InputStream stdin = new ByteArrayInputStream("ignored\n".getBytes(StandardCharsets.US_ASCII));
    TcpServer server = TcpServer.bind(config, new RecordingSink(), stdin);
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(300);
      assertThrows(SocketTimeoutException.class, () -> client.getInputStream().read(new byte[1]));
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void stdinEof_withQuitAfterEof_stopsServer() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.BASIC)
            .keepListening(true)
            .readStdin(true)
            .quitAfterEof(Duration.ofMillis(150))
            .build();
    InputStream stdin = new ByteArrayInputStream("bye\n".getBytes(StandardCharsets.US_ASCII));
    TcpServer server = TcpServer.bind(config, new RecordingSink(), stdin);
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      String received =
          new String(client.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
      assertEquals("bye\n", received);
      future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      assertFalse(server.isRunning());
    }
  }

  @Test
  void denyLocalhost_refusesConnection() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.ECHO)
            .keepListening(true)
            .accessPolicy(new AccessPolicy(List.of(), List.of("127.0.0.0/8")))
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(1000);
      assertEquals(-1, client.getInputStream().read());
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void allowLocalhostCidr_permitsConnection() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.ECHO)
            .keepListening(true)
            .accessPolicy(new AccessPolicy(List.of("127.0.0.0/8"), List.of()))
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      client.getOutputStream().write('z');
      client.getOutputStream().flush();
      assertArrayEquals(new byte[] {'z'}, client.getInputStream().readNBytes(1));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void bind_invalidAccessPattern_throwsIOException() {
    RunConfig config =
        serverBuilder(ServerKind.BASIC)
            .keepListening(true)
            .accessPolicy(new AccessPolicy(List.of("10.0.0.0/33"), List.of()))
            .build();

    IOException ex =
        assertThrows(IOException.class, () -> TcpServer.bind(config, new RecordingSink()));

    assertTrue(ex.getMessage().contains("--allow"), ex.getMessage());
  }

  @Test
  void tls_echoRoundTrip_withTrustingClient() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.ECHO)
            .keepListening(true)
            .ssl(true)
            .sslCert(TlsFixtures.cert())
            .sslKey(TlsFixtures.key())
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    TlsConfig clientTls =
        new TlsConfig(true, null, null, TlsFixtures.cert(), true, List.of(), null, List.of());
    SSLContext context = TlsContexts.context(clientTls, false);
    try (SSLSocket client =
        (SSLSocket) context.getSocketFactory().createSocket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(3000);
      client.setSSLParameters(TlsContexts.parameters(clientTls, false, LOOPBACK));
      client.startHandshake();
      client.getOutputStream().write("hello-tls".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      assertArrayEquals(
          "hello-tls".getBytes(StandardCharsets.US_ASCII), client.getInputStream().readNBytes(9));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void tls_mutualAuth_withClientCertificate_echoWorks() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.ECHO)
            .keepListening(true)
            .ssl(true)
            .sslCert(TlsFixtures.cert())
            .sslKey(TlsFixtures.key())
            .sslTrustfile(TlsFixtures.cert())
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    TlsConfig clientTls =
        new TlsConfig(
            true,
            TlsFixtures.cert(),
            TlsFixtures.key(),
            TlsFixtures.cert(),
            true,
            List.of(),
            null,
            List.of());
    SSLContext context = TlsContexts.context(clientTls, false);
    try (SSLSocket client =
        (SSLSocket) context.getSocketFactory().createSocket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(3000);
      client.setSSLParameters(TlsContexts.parameters(clientTls, false, LOOPBACK));
      client.startHandshake();
      client.getOutputStream().write("mtls".getBytes(StandardCharsets.US_ASCII));
      client.getOutputStream().flush();
      assertArrayEquals(
          "mtls".getBytes(StandardCharsets.US_ASCII), client.getInputStream().readNBytes(4));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void shExec_keepOpen_servesConcurrentClients() throws Exception {
    RunConfig config =
        serverBuilder(ServerKind.BASIC)
            .keepListening(true)
            .execMode(ExecMode.SH_EXEC)
            .execCommand("echo jnetcat-exec")
            .build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (Socket client1 = new Socket(LOOPBACK, server.localPort());
        Socket client2 = new Socket(LOOPBACK, server.localPort())) {
      client1.setSoTimeout(5000);
      client2.setSoTimeout(5000);
      assertTrue(
          new String(client1.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
              .contains("jnetcat-exec"));
      assertTrue(
          new String(client2.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
              .contains("jnetcat-exec"));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void receiveFile_writesStreamToFile() throws Exception {
    Path target = tempDir.resolve("incoming/out.bin");
    RunConfig config = serverBuilder(ServerKind.BASIC).receiveFile(target).build();
    TcpServer server = TcpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    byte[] payload = "incoming-data".getBytes(StandardCharsets.US_ASCII);
    try (Socket client = new Socket(LOOPBACK, server.localPort())) {
      client.setSoTimeout(2000);
      client.getOutputStream().write(payload);
      client.getOutputStream().flush();
      client.shutdownOutput();
      client.getInputStream().readAllBytes();
    }

    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertArrayEquals(payload, Files.readAllBytes(target));
  }
}
