package com.ioleak.jnetcat.core.udp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class UdpClientTest {

  private static final int TIMEOUT_SECONDS = 5;
  private static final String LOOPBACK = "127.0.0.1";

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
        .protocol(Protocol.UDP)
        .host(LOOPBACK)
        .port(port)
        .outputFormat(OutputFormat.SILENT);
  }

  private static RunConfig echoServerConfig() {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .protocol(Protocol.UDP)
        .host(LOOPBACK)
        .port(0)
        .serverKind(ServerKind.ECHO)
        .outputFormat(OutputFormat.SILENT)
        .build();
  }

  @Test
  void start_stdinIsSentAndEchoReceivedByDefault() throws Exception {
    UdpServer server = UdpServer.bind(echoServerConfig(), new RecordingSink());
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });

    RecordingSink clientSink = new RecordingSink();
    InputStream stdin = new ByteArrayInputStream("hello\n".getBytes(StandardCharsets.UTF_8));
    UdpClient client =
        UdpClient.open(
            clientConfig(server.localPort()).idleTimeout(Duration.ofMillis(700)).build(),
            clientSink,
            stdin);

    client.start();

    assertEquals("hello\n", clientSink.sentText());
    assertEquals("hello\n", clientSink.receivedText());

    server.close();
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void start_quitAfterEof_returnsQuickly() throws IOException {
    UdpClient client =
        UdpClient.open(
            clientConfig(9).quitAfterEof(Duration.ofMillis(100)).build(),
            new RecordingSink(),
            InputStream.nullInputStream());

    long startNanos = System.nanoTime();
    client.start();
    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

    assertTrue(
        elapsedMs < 2000,
        "client should have quit quickly after stdin EOF, took " + elapsedMs + " ms");
    assertFalse(client.isRunning());
  }

  @Test
  void start_idleTimeout_returnsWithoutAnyServer() throws IOException {
    UdpClient client =
        UdpClient.open(
            clientConfig(9).idleTimeout(Duration.ofMillis(200)).build(),
            new RecordingSink(),
            InputStream.nullInputStream());

    long startNanos = System.nanoTime();
    client.start();
    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

    assertTrue(elapsedMs < 2000, "client should have timed out quickly, took " + elapsedMs + " ms");
    assertFalse(client.isRunning());
  }

  @Test
  void start_sendOnly_quitsOnEofAndIgnoresReplies() throws IOException {
    RecordingSink sink = new RecordingSink();
    UdpClient client =
        UdpClient.open(
            clientConfig(9).readSocket(false).build(),
            sink,
            new ByteArrayInputStream("x\n".getBytes(StandardCharsets.US_ASCII)));

    client.start();

    assertEquals("x\n", sink.sentText());
    assertEquals(0, sink.received().length);
  }

  @Test
  void start_sourcePort_bindsLocalPort() throws Exception {
    int sourcePort;
    try (DatagramSocket probe = new DatagramSocket(0)) {
      sourcePort = probe.getLocalPort();
    }

    try (DatagramSocket rawServer = new DatagramSocket(0, InetAddress.getByName(LOOPBACK))) {
      rawServer.setSoTimeout(3000);
      Future<Integer> serverTask =
          executor.submit(
              () -> {
                DatagramPacket packet = new DatagramPacket(new byte[256], 256);
                rawServer.receive(packet);
                return packet.getPort();
              });

      UdpClient client =
          UdpClient.open(
              clientConfig(rawServer.getLocalPort())
                  .sourcePort(sourcePort)
                  .quitAfterEof(Duration.ofMillis(100))
                  .build(),
              new RecordingSink(),
              new ByteArrayInputStream("hi\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      assertEquals(Integer.valueOf(sourcePort), serverTask.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }
  }

  @Test
  void close_unblocksReceive() throws Exception {
    UdpClient client =
        UdpClient.open(clientConfig(9).build(), new RecordingSink(), InputStream.nullInputStream());
    Future<?> future =
        executor.submit(
            () -> {
              client.start();
              return null;
            });

    client.close();

    future.get(2, TimeUnit.SECONDS);
    assertFalse(client.isRunning());
  }

  @Test
  void open_unknownHost_throwsIOException() {
    RunConfig config = clientConfig(1234).host("jnetcat-no-such-host.invalid").build();

    assertThrows(
        IOException.class,
        () -> UdpClient.open(config, new RecordingSink(), InputStream.nullInputStream()));
  }

  @Test
  void open_serverConfig_throwsIllegalArgument() {
    RunConfig serverConfig =
        RunConfig.builder().mode(Mode.SERVER).protocol(Protocol.UDP).port(0).build();

    assertThrows(
        IllegalArgumentException.class, () -> UdpClient.open(serverConfig, new RecordingSink()));
  }

  @Test
  void start_withBroadcastFlag_sendsDatagram() throws Exception {
    try (DatagramSocket receiver = new DatagramSocket(0, InetAddress.getByName(LOOPBACK))) {
      receiver.setSoTimeout(2000);

      RunConfig config =
          clientConfig(receiver.getLocalPort())
              .broadcast(true)
              .quitAfterEof(Duration.ofMillis(50))
              .build();
      UdpClient client =
          UdpClient.open(
              config,
              new RecordingSink(),
              new ByteArrayInputStream("b\n".getBytes(StandardCharsets.US_ASCII)));

      client.start();

      DatagramPacket packet = new DatagramPacket(new byte[64], 64);
      receiver.receive(packet);
      assertEquals(
          "b\n", new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII));
    }
  }
}
