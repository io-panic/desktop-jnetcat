package com.ioleak.jnetcat.core.stdin;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.config.StdinMode;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StdinIntegrationTest {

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

  private static RunConfig.Builder serverConfig(StdinMode mode) {
    return RunConfig.builder()
        .mode(Mode.SERVER)
        .host(LOOPBACK)
        .port(0)
        .serverKind(ServerKind.BASIC)
        .stdinMode(mode)
        .outputFormat(OutputFormat.SILENT);
  }

  private static byte[] readAll(Socket socket, int expected, byte[] buffer) throws Exception {
    InputStream in = socket.getInputStream();
    socket.setSoTimeout(3000);
    int read = 0;
    while (read < expected) {
      int n = in.read(buffer, read, expected - read);
      if (n < 0) {
        break;
      }
      read += n;
    }
    return Arrays.copyOf(buffer, read);
  }

  @Test
  void tcpServer_rawStdin_broadcastsBinaryBytes() throws Exception {
    byte[] payload = {0x00, 0x01, (byte) 0xFF, '\r', '\n', 'a', 0x7F};
    TcpServer server =
        TcpServer.bind(
            serverConfig(StdinMode.RAW).build(),
            new RecordingSink(),
            new ByteArrayInputStream(payload));
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });
    try (Socket client = new Socket()) {
      client.connect(
          new InetSocketAddress(InetAddress.getByName(LOOPBACK), server.localPort()), 3000);
      byte[] received = readAll(client, payload.length, new byte[payload.length]);

      assertArrayEquals(payload, received);
    } finally {
      server.close();
    }
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }

  @Test
  void tcpServer_linesStdin_sendsLinesWithLf() throws Exception {
    TcpServer server =
        TcpServer.bind(
            serverConfig(StdinMode.LINES).build(),
            new RecordingSink(),
            new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
    Future<?> serverFuture =
        executor.submit(
            () -> {
              server.start();
              return null;
            });
    try (Socket client = new Socket()) {
      client.connect(
          new InetSocketAddress(InetAddress.getByName(LOOPBACK), server.localPort()), 3000);
      byte[] received = readAll(client, 6, new byte[6]);

      assertEquals("hello\n", new String(received, StandardCharsets.UTF_8));
    } finally {
      server.close();
    }
    serverFuture.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
  }
}
