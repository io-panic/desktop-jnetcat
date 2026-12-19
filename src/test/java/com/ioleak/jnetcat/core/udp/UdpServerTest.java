package com.ioleak.jnetcat.core.udp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UdpServerTest {

  private static final int TIMEOUT_SECONDS = 3;
  private static final String LOOPBACK = "127.0.0.1";

  @TempDir Path tempDir;

  private ExecutorService executor;
  private InetAddress loopback;

  @BeforeEach
  void setUp() throws IOException {
    executor = Executors.newCachedThreadPool();
    loopback = InetAddress.getByName(LOOPBACK);
  }

  @AfterEach
  void tearDown() {
    executor.shutdownNow();
  }

  private static RunConfig serverConfig(ServerKind kind, Path quotesFile) {
    RunConfig.Builder builder =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .host(LOOPBACK)
            .port(0)
            .serverKind(kind)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT);
    if (quotesFile != null) {
      builder.quotesFile(quotesFile);
    }
    return builder.build();
  }

  private Future<?> startAsync(UdpServer server) {
    return executor.submit(
        () -> {
          server.start();
          return null;
        });
  }

  private static byte[] receive(DatagramSocket client, int timeoutMs) throws IOException {
    client.setSoTimeout(timeoutMs);
    DatagramPacket packet = new DatagramPacket(new byte[4096], 4096);
    client.receive(packet);
    return Arrays.copyOf(packet.getData(), packet.getLength());
  }

  private void send(DatagramSocket client, byte[] payload, int port) throws IOException {
    client.send(new DatagramPacket(payload, payload.length, loopback, port));
  }

  @Test
  void echo_roundTrip_isBinarySafe() throws Exception {
    RecordingSink sink = new RecordingSink();
    UdpServer server = UdpServer.bind(serverConfig(ServerKind.ECHO, null), sink);
    Future<?> future = startAsync(server);

    byte[] payload = new byte[256];
    for (int i = 0; i < payload.length; i++) {
      payload[i] = (byte) i;
    }

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, payload, server.localPort());
      assertArrayEquals(payload, receive(client, 2000));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    assertArrayEquals(payload, sink.received());
    assertArrayEquals(payload, sink.sent());
  }

  @Test
  void basic_neverReplies() throws Exception {
    UdpServer server = UdpServer.bind(serverConfig(ServerKind.BASIC, null), new RecordingSink());
    Future<?> future = startAsync(server);

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, "hello".getBytes(StandardCharsets.US_ASCII), server.localPort());
      assertThrows(SocketTimeoutException.class, () -> receive(client, 300));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void quote_repliesWithQuoteFromFile() throws Exception {
    Path quotesFile = tempDir.resolve("quotes.txt");
    Files.writeString(quotesFile, "Only quote\n", StandardCharsets.UTF_8);

    UdpServer server =
        UdpServer.bind(serverConfig(ServerKind.QUOTE, quotesFile), new RecordingSink());
    Future<?> future = startAsync(server);

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, "1".getBytes(StandardCharsets.US_ASCII), server.localPort());
      assertEquals("Only quote", new String(receive(client, 2000), StandardCharsets.UTF_8));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void shellHandler_repliesWithCommandOutput() throws Exception {
    UdpServer server = UdpServer.bind(serverConfig(ServerKind.SHELL, null), new RecordingSink());
    Future<?> future = startAsync(server);

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, "echo jnetcat-udp".getBytes(StandardCharsets.US_ASCII), server.localPort());
      String reply = new String(receive(client, 5000), StandardCharsets.UTF_8);
      assertTrue(reply.toLowerCase(Locale.ROOT).contains("jnetcat-udp"), "reply was: " + reply);
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void close_unblocksReceive() throws Exception {
    UdpServer server = UdpServer.bind(serverConfig(ServerKind.BASIC, null), new RecordingSink());
    Future<?> future = startAsync(server);

    server.close();

    future.get(2, TimeUnit.SECONDS);
    assertFalse(server.isRunning());
    assertEquals(-1, server.localPort());
  }

  @Test
  void idleTimeout_stopsServer() throws Exception {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .host(LOOPBACK)
            .port(0)
            .serverKind(ServerKind.BASIC)
            .readStdin(false)
            .idleTimeout(Duration.ofMillis(150))
            .outputFormat(OutputFormat.SILENT)
            .build();
    UdpServer server = UdpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    future.get(2, TimeUnit.SECONDS);

    assertFalse(server.isRunning());
    assertEquals(-1, server.localPort());
  }

  @Test
  void localPort_reflectsBoundPortAndResetsOnClose() throws IOException {
    UdpServer server = UdpServer.bind(serverConfig(ServerKind.BASIC, null), new RecordingSink());

    assertTrue(server.localPort() > 0);
    assertTrue(server.isRunning());

    server.close();

    assertEquals(-1, server.localPort());
    assertFalse(server.isRunning());
  }

  @Test
  void bind_quoteServerWithMissingFile_throws() {
    Path missing = tempDir.resolve("missing.txt");

    assertThrows(
        IllegalArgumentException.class,
        () -> UdpServer.bind(serverConfig(ServerKind.QUOTE, missing), new RecordingSink()));
  }

  @Test
  void bind_withClientConfig_throwsIllegalArgument() {
    RunConfig clientConfig =
        RunConfig.builder().protocol(Protocol.UDP).host(LOOPBACK).port(8080).build();

    assertThrows(
        IllegalArgumentException.class, () -> UdpServer.bind(clientConfig, new RecordingSink()));
  }

  @Test
  void stdin_isSentToLastPeer() throws Exception {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .host(LOOPBACK)
            .port(0)
            .serverKind(ServerKind.ECHO)
            .outputFormat(OutputFormat.SILENT)
            .build();
    PipedOutputStream stdinOut = new PipedOutputStream();
    PipedInputStream stdinIn = new PipedInputStream(stdinOut);
    UdpServer server = UdpServer.bind(config, new RecordingSink(), stdinIn);
    Future<?> future = startAsync(server);

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, "hello".getBytes(StandardCharsets.US_ASCII), server.localPort());
      assertArrayEquals("hello".getBytes(StandardCharsets.US_ASCII), receive(client, 2000));

      stdinOut.write("pong\n".getBytes(StandardCharsets.US_ASCII));
      stdinOut.flush();
      assertEquals("pong\n", new String(receive(client, 2000), StandardCharsets.US_ASCII));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void denyLocalhost_ignoresDatagrams() throws Exception {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .protocol(Protocol.UDP)
            .host(LOOPBACK)
            .port(0)
            .serverKind(ServerKind.ECHO)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .accessPolicy(new AccessPolicy(List.of(), List.of("127.0.0.1")))
            .build();
    UdpServer server = UdpServer.bind(config, new RecordingSink());
    Future<?> future = startAsync(server);

    try (DatagramSocket client = new DatagramSocket()) {
      send(client, "hello".getBytes(StandardCharsets.US_ASCII), server.localPort());
      assertThrows(SocketTimeoutException.class, () -> receive(client, 300));
    }

    server.close();
    future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }
}
