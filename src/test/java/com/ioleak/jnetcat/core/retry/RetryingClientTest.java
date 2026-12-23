package com.ioleak.jnetcat.core.retry;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RetryConfig;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RetryingClientTest {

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

  private static RunConfig.Builder clientConfig(int port, int attempts, Duration interval) {
    return RunConfig.builder()
        .mode(Mode.CLIENT)
        .host(LOOPBACK)
        .port(port)
        .outputFormat(OutputFormat.SILENT)
        .connectTimeout(Duration.ofMillis(500))
        .retry(attempts, interval);
  }

  private static int closedPort() throws IOException {
    try (ServerSocket probe = new ServerSocket(0)) {
      return probe.getLocalPort();
    }
  }

  private static long elapsedMs(long startNanos) {
    return (System.nanoTime() - startNanos) / 1_000_000L;
  }

  @Test
  void retriesAfterSession_onlyWhenStdinIsNotConsumed() {
    assertFalse(
        RetryingClient.retriesAfterSession(clientConfig(80, 3, Duration.ofMillis(10)).build()));
    assertTrue(
        RetryingClient.retriesAfterSession(
            clientConfig(80, 3, Duration.ofMillis(10)).readStdin(false).build()));
    assertTrue(
        RetryingClient.retriesAfterSession(
            clientConfig(80, 3, Duration.ofMillis(10))
                .execMode(ExecMode.SH_EXEC)
                .execCommand("echo hi")
                .build()));
  }

  @Test
  void start_connectFailureThenServerUp_connectsOnRetry() throws Exception {
    int port = closedPort();
    RunConfig config = clientConfig(port, 8, Duration.ofMillis(100)).build();

    Future<String> server =
        executor.submit(
            () -> {
              Thread.sleep(250);
              try (ServerSocket serverSocket =
                      new ServerSocket(port, 5, InetAddress.getByName(LOOPBACK));
                  Socket socket = serverSocket.accept()) {
                socket.getOutputStream().write("hi".getBytes());
                socket.getOutputStream().flush();
                socket.shutdownOutput();
                socket.setSoTimeout(2000);
                socket.getInputStream().read();
                return "served";
              }
            });

    long start = System.nanoTime();
    new RetryingClient(config, new RecordingSink(), InputStream.nullInputStream()).start();

    assertTrue(elapsedMs(start) >= 150, "elapsed=" + elapsedMs(start));
    assertEquals("served", server.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
  }

  @Test
  void start_exhaustedAttempts_throwIOExceptionAfterIntervals() throws Exception {
    int port = closedPort();
    RunConfig config = clientConfig(port, 3, Duration.ofMillis(60)).build();
    RetryingClient client =
        new RetryingClient(config, new RecordingSink(), InputStream.nullInputStream());

    long start = System.nanoTime();
    IOException ex = assertThrows(IOException.class, client::start);

    assertTrue(ex.getMessage().contains("Cannot connect"), ex.getMessage());
    assertTrue(elapsedMs(start) >= 100, "elapsed=" + elapsedMs(start));
  }

  @Test
  void closeDuringRetryInterval_stopsWithoutError() throws Exception {
    int port = closedPort();
    RunConfig config = clientConfig(port, 100, Duration.ofSeconds(5)).build();
    RetryingClient client =
        new RetryingClient(config, new RecordingSink(), InputStream.nullInputStream());
    executor.submit(
        () -> {
          Thread.sleep(150);
          client.close();
          return null;
        });

    long start = System.nanoTime();
    assertDoesNotThrow(client::start);

    assertTrue(elapsedMs(start) < 3000, "elapsed=" + elapsedMs(start));
  }

  @Test
  void bindWithRetry_failsThenSucceeds() throws IOException {
    int[] attempts = {0};
    NetworkTool tool =
        RetrySupport.bindWithRetry(
            new RetryConfig(3, Duration.ofMillis(10)),
            () -> {
              attempts[0]++;
              if (attempts[0] < 3) {
                throw new IOException("Address already in use");
              }
              return new StubTool();
            });

    assertEquals(3, attempts[0]);
    assertNotNull(tool);
  }

  @Test
  void bindWithRetry_exhausted_throwsLastError() {
    int[] attempts = {0};
    IOException ex =
        assertThrows(
            IOException.class,
            () ->
                RetrySupport.bindWithRetry(
                    new RetryConfig(2, Duration.ofMillis(10)),
                    () -> {
                      attempts[0]++;
                      throw new IOException("Address already in use");
                    }));

    assertEquals(2, attempts[0]);
    assertEquals("Address already in use", ex.getMessage());
  }

  private static final class StubTool implements NetworkTool {

    @Override
    public void start() {}

    @Override
    public void close() {}

    @Override
    public int localPort() {
      return 0;
    }

    @Override
    public boolean isRunning() {
      return false;
    }
  }
}
