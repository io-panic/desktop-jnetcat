package com.ioleak.jnetcat.core.tcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TcpClientTest {

  private static final int TIMEOUT_SECONDS = 5;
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

  private static RunConfig.Builder clientConfig(int port) {
    return RunConfig.builder()
        .mode(Mode.CLIENT)
        .host(LOOPBACK)
        .port(port)
        .outputFormat(OutputFormat.SILENT)
        .connectTimeout(Duration.ofSeconds(2));
  }

  private static RunConfig echoServerConfig() {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .host(LOOPBACK)
        .port(0)
        .serverKind(ServerKind.ECHO)
        .keepListening(true)
        .outputFormat(OutputFormat.SILENT)
        .build();
  }

  @Test
  void start_connectionRefused_throwsIOException() throws IOException {
    int closedPort;
    try (ServerSocket probe = new ServerSocket(0)) {
      closedPort = probe.getLocalPort();
    }

    TcpClient client =
        new TcpClient(
            clientConfig(closedPort).build(), new RecordingSink(), InputStream.nullInputStream());

    IOException ex = assertThrows(IOException.class, client::start);

    assertTrue(ex.getMessage().contains("Cannot connect"), ex.getMessage());
  }

  @Test
  void start_stdinIsSentAndEchoReceivedByDefault() throws Exception {
    RecordingSink serverSink = new RecordingSink();
    TcpServer server = TcpServer.bind(echoServerConfig(), serverSink);
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RecordingSink clientSink = new RecordingSink();
    InputStream stdin = new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.UTF_8));
    TcpClient client = new TcpClient(clientConfig(server.localPort()).build(), clientSink, stdin);

    Future<?> clientFuture =
        executor.submit(
            () -> {
              client.start();
              return null;
            });
    clientFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("hello\n", clientSink.sentText());
    assertEquals("hello\n", clientSink.receivedText());
    assertEquals("hello\n", serverSink.receivedText());
    assertEquals("hello\n", serverSink.sentText());

    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void start_shutdownOnEof_closesSendingSide() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                Socket socket = rawServer.accept();
                try {
                  InputStream in = socket.getInputStream();
                  byte[] first = in.readNBytes(2);
                  int next = in.read();
                  return new String(first, StandardCharsets.US_ASCII) + "|" + next;
                } finally {
                  socket.close();
                }
              });

      TcpClient client =
          new TcpClient(
              clientConfig(rawServer.getLocalPort()).build(),
              new RecordingSink(),
              new ByteArrayInputStream("a\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      assertEquals("a\n|-1", serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void start_noShutdown_keepsSendingSideOpen() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                Socket socket = rawServer.accept();
                try {
                  socket.setSoTimeout(250);
                  InputStream in = socket.getInputStream();
                  in.readNBytes(2);
                  try {
                    return "read:" + in.read();
                  } catch (SocketTimeoutException ex) {
                    return "timeout";
                  }
                } finally {
                  socket.close();
                }
              });

      RunConfig config =
          clientConfig(rawServer.getLocalPort())
              .shutdownOnEof(false)
              .quitAfterEof(Duration.ofMillis(700))
              .build();
      TcpClient client =
          new TcpClient(
              config,
              new RecordingSink(),
              new ByteArrayInputStream("a\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      assertEquals("timeout", serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void start_quitAfterEof_exitsWithoutServerClose() throws Exception {
    CountDownLatch release = new CountDownLatch(1);

    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<?> serverTask =
          executor.submit(
              () -> {
                Socket socket = rawServer.accept();
                try {
                  release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } finally {
                  socket.close();
                }
                return null;
              });

      RunConfig config =
          clientConfig(rawServer.getLocalPort()).quitAfterEof(Duration.ofMillis(200)).build();
      TcpClient client =
          new TcpClient(
              config,
              new RecordingSink(),
              new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.US_ASCII)));

      long startNanos = System.nanoTime();
      client.start();
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

      assertTrue(
          elapsedMs < 2000,
          "client should have quit quickly after stdin EOF, took " + elapsedMs + " ms");

      release.countDown();
      serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void start_sendOnly_quitsOnEofAndIgnoresReplies() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  socket.setSoTimeout(2000);
                  byte[] data = socket.getInputStream().readNBytes(2);
                  try {
                    socket.getOutputStream().write("reply".getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                  } catch (IOException ignored) {
                    // client may already be gone
                  }
                  return new String(data, StandardCharsets.US_ASCII);
                }
              });

      RecordingSink sink = new RecordingSink();
      RunConfig config = clientConfig(rawServer.getLocalPort()).readSocket(false).build();
      TcpClient client =
          new TcpClient(
              config, sink, new ByteArrayInputStream("x\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      assertEquals("x\n", sink.sentText());
      assertEquals(0, sink.received().length);
      assertEquals("x\n", serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void start_recvOnly_doesNotSendStdin() throws Exception {
    RecordingSink serverSink = new RecordingSink();
    TcpServer server = TcpServer.bind(echoServerConfig(), serverSink);
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RunConfig config =
        clientConfig(server.localPort())
            .readStdin(false)
            .idleTimeout(Duration.ofMillis(300))
            .build();
    TcpClient client =
        new TcpClient(
            config,
            new RecordingSink(),
            new ByteArrayInputStream("ignored\n".getBytes(StandardCharsets.US_ASCII)));

    client.start();

    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertEquals(0, serverSink.received().length);
  }

  @Test
  void start_crlf_sendsCrlfLineEndings() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  socket.setSoTimeout(2000);
                  return new String(
                      socket.getInputStream().readNBytes(7), StandardCharsets.US_ASCII);
                }
              });

      TcpClient client =
          new TcpClient(
              clientConfig(rawServer.getLocalPort()).crlf(true).build(),
              new RecordingSink(),
              new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      assertEquals("hello\r\n", serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void start_sourcePort_bindsLocalPort() throws Exception {
    int sourcePort;
    try (ServerSocket probe = new ServerSocket(0)) {
      sourcePort = probe.getLocalPort();
    }

    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<Integer> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  return socket.getPort();
                }
              });

      RunConfig config =
          clientConfig(rawServer.getLocalPort())
              .sourcePort(sourcePort)
              .readStdin(false)
              .idleTimeout(Duration.ofMillis(200))
              .build();
      TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

      client.start();

      assertEquals(Integer.valueOf(sourcePort), serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void start_shExec_sendsCommandOutputToSocket() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  socket.setSoTimeout(5000);
                  return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException ex) {
                  return "";
                }
              });

      RunConfig config =
          clientConfig(rawServer.getLocalPort())
              .execMode(ExecMode.SH_EXEC)
              .execCommand("echo jnetcat-client")
              .build();
      TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

      client.start();

      assertTrue(serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).contains("jnetcat-client"));
    }
  }

  @Test
  void start_familyMismatch_throwsIOException() {
    RunConfig config = clientConfig(80).host("::1").family(AddressFamily.IPV4).build();
    TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

    IOException ex = assertThrows(IOException.class, client::start);

    assertTrue(ex.getMessage().contains("Cannot resolve host"), ex.getMessage());
  }

  private static RunConfig.Builder tlsEchoServerBuilder() {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .host("localhost")
        .port(0)
        .serverKind(ServerKind.ECHO)
        .keepListening(true)
        .readStdin(false)
        .outputFormat(OutputFormat.SILENT)
        .ssl(true)
        .sslCert(TlsFixtures.cert())
        .sslKey(TlsFixtures.key());
  }

  @Test
  void tls_clientWithTrustFile_echoWorks() throws Exception {
    TcpServer server = TcpServer.bind(tlsEchoServerBuilder().build(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RecordingSink sink = new RecordingSink();
    RunConfig config =
        clientConfig(server.localPort())
            .host("localhost")
            .ssl(true)
            .sslTrustfile(TlsFixtures.cert())
            .build();
    TcpClient client =
        new TcpClient(
            config, sink, new ByteArrayInputStream("tls-hello\n".getBytes(StandardCharsets.UTF_8)));

    Future<?> clientFuture =
        executor.submit(
            () -> {
              client.start();
              return null;
            });
    clientFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("tls-hello\n", sink.sentText());
    assertEquals("tls-hello\n", sink.receivedText());

    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void tls_clientWithoutTrustFile_failsHandshake() throws Exception {
    TcpServer server = TcpServer.bind(tlsEchoServerBuilder().build(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    try {
      RunConfig config = clientConfig(server.localPort()).host("localhost").ssl(true).build();
      TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

      IOException ex = assertThrows(IOException.class, client::start);

      assertTrue(ex.getMessage().contains("TLS handshake"), ex.getMessage());
    } finally {
      server.close();
      serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void tls_clientNoVerify_withoutTrustFile_succeeds() throws Exception {
    TcpServer server = TcpServer.bind(tlsEchoServerBuilder().build(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RecordingSink sink = new RecordingSink();
    RunConfig config =
        clientConfig(server.localPort()).host("localhost").ssl(true).sslVerify(false).build();
    TcpClient client =
        new TcpClient(
            config, sink, new ByteArrayInputStream("noverify\n".getBytes(StandardCharsets.UTF_8)));

    client.start();

    assertEquals("noverify\n", sink.receivedText());
    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void tls_clientWrongServerName_failsVerification() throws Exception {
    TcpServer server = TcpServer.bind(tlsEchoServerBuilder().build(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    try {
      RunConfig config =
          clientConfig(server.localPort())
              .host("localhost")
              .ssl(true)
              .sslTrustfile(TlsFixtures.cert())
              .sslServername("wrong.example")
              .build();
      TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

      IOException ex = assertThrows(IOException.class, client::start);

      assertTrue(ex.getMessage().contains("TLS handshake"), ex.getMessage());
    } finally {
      server.close();
      serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
  }

  @Test
  void tls_clientWithAlpnCommonProtocol_echoWorks() throws Exception {
    TcpServer server =
        TcpServer.bind(
            tlsEchoServerBuilder().sslAlpn(List.of("http/1.1")).build(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RecordingSink sink = new RecordingSink();
    RunConfig config =
        clientConfig(server.localPort())
            .host("localhost")
            .ssl(true)
            .sslTrustfile(TlsFixtures.cert())
            .sslAlpn(List.of("h2", "http/1.1"))
            .build();
    TcpClient client =
        new TcpClient(
            config, sink, new ByteArrayInputStream("alpn\n".getBytes(StandardCharsets.UTF_8)));

    Future<?> clientFuture =
        executor.submit(
            () -> {
              client.start();
              return null;
            });
    clientFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

    assertEquals("alpn\n", sink.receivedText());
    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void new_withServerConfig_throwsIllegalArgument() {
    RunConfig serverConfig = RunConfig.builder().mode(Mode.SERVER).port(0).build();

    assertThrows(
        IllegalArgumentException.class, () -> new TcpClient(serverConfig, new RecordingSink()));
  }

  @Test
  void new_withScanConfig_throwsIllegalArgument() {
    RunConfig scanConfig = RunConfig.builder().mode(Mode.SCAN).host(LOOPBACK).port(80).build();

    assertThrows(
        IllegalArgumentException.class, () -> new TcpClient(scanConfig, new RecordingSink()));
  }

  @Test
  void start_receiveLimit_stopsAfterNBytes() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      CountDownLatch release = new CountDownLatch(1);
      Future<?> serverTask =
          executor.submit(
              () -> {
                Socket socket = rawServer.accept();
                try {
                  socket.getOutputStream().write("0123456789".getBytes(StandardCharsets.US_ASCII));
                  socket.getOutputStream().flush();
                  release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } finally {
                  socket.close();
                }
                return null;
              });

      RecordingSink sink = new RecordingSink();
      RunConfig config =
          clientConfig(rawServer.getLocalPort()).readStdin(false).receiveLimit(5).build();
      TcpClient client = new TcpClient(config, sink, InputStream.nullInputStream());

      client.start();

      release.countDown();
      serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      assertEquals("01234", sink.receivedText());
    }
  }

  @Test
  void start_withoutReceiveLimit_deliversEverything() throws Exception {
    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<?> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  socket.getOutputStream().write("0123456789".getBytes(StandardCharsets.US_ASCII));
                  socket.getOutputStream().flush();
                }
                return null;
              });

      RecordingSink sink = new RecordingSink();
      RunConfig config = clientConfig(rawServer.getLocalPort()).readStdin(false).build();
      TcpClient client = new TcpClient(config, sink, InputStream.nullInputStream());

      client.start();

      serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      assertEquals("0123456789", sink.receivedText());
    }
  }

  @Test
  void start_withSendFile_sendsFileBytes() throws Exception {
    Path file = tempDir.resolve("payload.bin");
    Files.write(file, "file-payload-1234".getBytes(StandardCharsets.US_ASCII));

    try (ServerSocket rawServer = new ServerSocket(0, 5, InetAddress.getByName(LOOPBACK))) {
      Future<String> serverTask =
          executor.submit(
              () -> {
                try (Socket socket = rawServer.accept()) {
                  socket.setSoTimeout(3000);
                  return new String(
                      socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
                }
              });

      RunConfig config = clientConfig(rawServer.getLocalPort()).sendFile(file).build();
      TcpClient client = new TcpClient(config, new RecordingSink(), InputStream.nullInputStream());

      client.start();

      assertEquals("file-payload-1234", serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }
}
