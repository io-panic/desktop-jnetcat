package com.ioleak.jnetcat.core.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ProxyType;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.proxy.ProxyServer;
import com.ioleak.jnetcat.core.tcp.TcpServer;
import com.ioleak.jnetcat.format.OutputFormat;
import com.ioleak.jnetcat.testsupport.EchoServer;
import com.ioleak.jnetcat.testsupport.RecordingSink;
import com.ioleak.jnetcat.testsupport.TlsFixtures;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class PortScannerTest {

  private static int freePort() throws IOException {
    try (ServerSocket probe = new ServerSocket(0)) {
      return probe.getLocalPort();
    }
  }

  /** Accepts and closes connections in the background so the OS accept backlog never fills up. */
  private static void acceptInBackground(ServerSocket server) {
    Thread thread =
        new Thread(
            () -> {
              while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                  // accepted and immediately closed by try-with-resources
                } catch (IOException ex) {
                  return;
                }
              }
            },
            "scan-test-acceptor");
    thread.setDaemon(true);
    thread.start();
  }

  private static RunConfig scanConfig(Protocol protocol, List<PortRange> ports) {
    return RunConfig.builder()
        .mode(Mode.SCAN)
        .protocol(protocol)
        .host("127.0.0.1")
        .ports(ports)
        .connectTimeout(Duration.ofSeconds(2))
        .outputFormat(OutputFormat.SILENT)
        .build();
  }

  @Test
  void start_openAndClosedPorts_reportsSucceededAndFailed() throws Exception {
    int closedPort = freePort();

    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();
      acceptInBackground(openServer);
      PortScanner scanner =
          new PortScanner(
              scanConfig(Protocol.TCP, List.of(PortRange.of(openPort), PortRange.of(closedPort))));

      scanner.start();
      scanner.close();

      List<ScanResult> results = scanner.results();
      assertEquals(2, results.size());
      assertEquals(openPort, results.get(0).port());
      assertEquals(ScanResult.Status.SUCCEEDED, results.get(0).status());
      assertEquals(closedPort, results.get(1).port());
      assertEquals(ScanResult.Status.FAILED, results.get(1).status());
      assertTrue(scanner.anySucceeded());
    }
  }

  @Test
  void start_onlyClosedPort_anySucceededIsFalse() throws Exception {
    int closedPort = freePort();
    PortScanner scanner =
        new PortScanner(scanConfig(Protocol.TCP, List.of(PortRange.of(closedPort))));

    scanner.start();

    assertEquals(ScanResult.Status.FAILED, scanner.results().get(0).status());
    assertFalse(scanner.anySucceeded());
  }

  @Test
  void start_range_expandsAllPorts() throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();
      acceptInBackground(openServer);
      int low = Math.max(1, openPort - 1);

      PortScanner scanner =
          new PortScanner(scanConfig(Protocol.TCP, List.of(new PortRange(low, openPort + 1))));
      scanner.start();

      List<ScanResult> results = scanner.results();
      assertEquals(openPort - low + 2, results.size());
      ScanResult openResult =
          results.stream().filter(result -> result.port() == openPort).findFirst().orElseThrow();
      assertEquals(ScanResult.Status.SUCCEEDED, openResult.status());
    }
  }

  @Test
  void start_udp_reportsSucceeded() throws IOException {
    PortScanner scanner = new PortScanner(scanConfig(Protocol.UDP, List.of(PortRange.of(9))));

    scanner.start();

    assertEquals(ScanResult.Status.SUCCEEDED, scanner.results().get(0).status());
    assertTrue(scanner.anySucceeded());
  }

  @Test
  void new_withNonScanConfig_throws() {
    RunConfig clientConfig = RunConfig.builder().host("127.0.0.1").port(80).build();

    assertThrows(IllegalArgumentException.class, () -> new PortScanner(clientConfig));
  }

  @Test
  void close_asSoonAsCreated_isNotRunningAnymore() {
    PortScanner scanner = new PortScanner(scanConfig(Protocol.TCP, List.of(PortRange.of(80))));

    assertTrue(scanner.isRunning());

    scanner.close();

    assertFalse(scanner.isRunning());
    assertEquals(-1, scanner.localPort());
  }

  @Test
  void scan_tlsServer_succeedsWithTrustAndFailsWithout() throws Exception {
    RunConfig serverConfig =
        RunConfig.builder()
            .mode(Mode.SERVER)
            .host("localhost")
            .port(0)
            .serverKind(ServerKind.ECHO)
            .keepListening(true)
            .readStdin(false)
            .outputFormat(OutputFormat.SILENT)
            .ssl(true)
            .sslCert(TlsFixtures.cert())
            .sslKey(TlsFixtures.key())
            .build();
    TcpServer server = TcpServer.bind(serverConfig, new RecordingSink());
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      Future<?> serverFuture =
          executor.submit(
              () -> {
                server.start();
                return null;
              });
      int port = server.localPort();

      PortScanner trusting =
          new PortScanner(
              RunConfig.builder()
                  .mode(Mode.SCAN)
                  .host("localhost")
                  .port(port)
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .ssl(true)
                  .sslTrustfile(TlsFixtures.cert())
                  .build());
      trusting.start();
      assertEquals(ScanResult.Status.SUCCEEDED, trusting.results().get(0).status());

      PortScanner untrusted =
          new PortScanner(
              RunConfig.builder()
                  .mode(Mode.SCAN)
                  .host("localhost")
                  .port(port)
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .ssl(true)
                  .build());
      untrusted.start();
      assertEquals(ScanResult.Status.FAILED, untrusted.results().get(0).status());

      server.close();
      serverFuture.get(3, TimeUnit.SECONDS);
    } finally {
      server.close();
      executor.shutdownNow();
    }
  }

  @Test
  void start_parallelScan_publishesSameOrderedResults() throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();
      acceptInBackground(openServer);
      int low = Math.max(1, openPort - 2);
      List<PortRange> ports = List.of(new PortRange(low, openPort + 2));

      PortScanner sequential =
          new PortScanner(
              RunConfig.builder()
                  .mode(Mode.SCAN)
                  .host("127.0.0.1")
                  .ports(ports)
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .scanThreads(1)
                  .build());
      sequential.start();

      PortScanner parallel =
          new PortScanner(
              RunConfig.builder()
                  .mode(Mode.SCAN)
                  .host("127.0.0.1")
                  .ports(ports)
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .scanThreads(8)
                  .build());
      parallel.start();

      List<ScanResult> expected = sequential.results();
      List<ScanResult> actual = parallel.results();
      assertEquals(expected.size(), actual.size());
      for (int index = 0; index < expected.size(); index++) {
        assertEquals(expected.get(index).port(), actual.get(index).port());
        assertEquals(
            expected.get(index).status(),
            actual.get(index).status(),
            "port " + expected.get(index).port());
      }
      assertEquals(openPort, actual.get(openPort - low).port());
      assertEquals(ScanResult.Status.SUCCEEDED, actual.get(openPort - low).status());
    }
  }

  @Test
  void start_nmapMultipleTargets_ordersByHostThenPort() throws Exception {
    int closedPort = freePort();
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("127.0.0.1")
            .ports(List.of(PortRange.of(closedPort)))
            .scanNmap(true)
            .scanTargets(List.of("127.0.0.1", "127.0.0.2"))
            .connectTimeout(Duration.ofSeconds(2))
            .outputFormat(OutputFormat.SILENT)
            .build();
    PortScanner scanner = new PortScanner(config);

    scanner.start();

    List<ScanResult> results = scanner.results();
    assertEquals(2, results.size());
    assertEquals("127.0.0.1", results.get(0).host());
    assertEquals("127.0.0.2", results.get(1).host());
    assertTrue(scanner.errors().isEmpty());
  }

  @Test
  void start_nmapExclude_skipsExcludedTargets() throws Exception {
    int closedPort = freePort();
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("127.0.0.1")
            .ports(List.of(PortRange.of(closedPort)))
            .scanNmap(true)
            .scanTargets(List.of("127.0.0.1", "127.0.0.2"))
            .scanExclude(List.of("127.0.0.2"))
            .connectTimeout(Duration.ofSeconds(2))
            .outputFormat(OutputFormat.SILENT)
            .build();
    PortScanner scanner = new PortScanner(config);

    scanner.start();

    assertEquals(1, scanner.results().size());
    assertEquals("127.0.0.1", scanner.results().get(0).host());
  }

  @Test
  void start_nmapUnresolvedTarget_collectsError() throws Exception {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("no-such-host.invalid")
            .ports(List.of(PortRange.of(80)))
            .scanNmap(true)
            .scanTargets(List.of("no-such-host.invalid"))
            .resolveDns(false)
            .connectTimeout(Duration.ofSeconds(2))
            .outputFormat(OutputFormat.SILENT)
            .build();
    PortScanner scanner = new PortScanner(config);

    scanner.start();

    assertTrue(scanner.results().isEmpty());
    assertEquals(1, scanner.errors().size());
    assertTrue(
        scanner.errors().get(0).startsWith("Cannot resolve host no-such-host.invalid"),
        scanner.errors().get(0));
  }

  @Test
  void start_serviceDetection_fillsServiceInfo() throws Exception {
    try (ServerSocket bannerServer = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
      int port = bannerServer.getLocalPort();
      Thread thread =
          new Thread(
              () -> {
                try (Socket client = bannerServer.accept()) {
                  client
                      .getOutputStream()
                      .write("SSH-2.0-OpenSSH_9.6\r\n".getBytes(StandardCharsets.US_ASCII));
                  client.getOutputStream().flush();
                } catch (IOException ignored) {
                  // test helper
                }
              });
      thread.setDaemon(true);
      thread.start();

      RunConfig config =
          RunConfig.builder()
              .mode(Mode.SCAN)
              .host("127.0.0.1")
              .port(port)
              .scanNmap(true)
              .scanService(true)
              .connectTimeout(Duration.ofSeconds(2))
              .outputFormat(OutputFormat.SILENT)
              .build();
      PortScanner scanner = new PortScanner(config);

      scanner.start();

      ScanResult result = scanner.results().get(0);
      assertEquals(ScanResult.Status.SUCCEEDED, result.status());
      assertNotNull(result.service());
      assertEquals("ssh", result.service().name());
      assertEquals("OpenSSH", result.service().product());
      assertEquals("9.6", result.service().version());
    }
  }

  @Test
  void start_nmapReverseDns_fillsAddressAndPtr() throws Exception {
    int closedPort = freePort();
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.SCAN)
            .host("127.0.0.1")
            .ports(List.of(PortRange.of(closedPort)))
            .scanNmap(true)
            .scanTargets(List.of("127.0.0.1"))
            .scanReverseDns(true)
            .connectTimeout(Duration.ofSeconds(2))
            .outputFormat(OutputFormat.SILENT)
            .build();
    PortScanner scanner = new PortScanner(config);

    scanner.start();

    ScanResult result = scanner.results().get(0);
    assertEquals("127.0.0.1", result.address());
    assertTrue(result.ptr() == null || !result.ptr().isBlank());
    assertTrue(result.ptr() == null || !result.ptr().equals("127.0.0.1"));
  }

  @Test
  void start_throughProxy_scansOpenAndClosedPortsForHttpAndSocks5() throws Exception {
    try (EchoServer echo = new EchoServer()) {
      int closedPort = freePort();
      for (ProxyType type : List.of(ProxyType.HTTP, ProxyType.SOCKS5)) {
        RunConfig proxyConfig =
            RunConfig.builder()
                .mode(Mode.PROXY)
                .port(0)
                .connectTimeout(Duration.ofSeconds(2))
                .outputFormat(OutputFormat.SILENT)
                .build();
        ProxyServer proxy = ProxyServer.bind(proxyConfig);
        Thread thread =
            new Thread(
                () -> {
                  try {
                    proxy.start();
                  } catch (IOException ignored) {
                    // closed
                  }
                },
                "scan-proxy-test");
        thread.setDaemon(true);
        thread.start();
        try {
          RunConfig scanConfig =
              RunConfig.builder()
                  .mode(Mode.SCAN)
                  .host("127.0.0.1")
                  .ports(List.of(PortRange.of(echo.port()), PortRange.of(closedPort)))
                  .proxyType(type)
                  .proxyHost("127.0.0.1")
                  .proxyPort(proxy.localPort())
                  .connectTimeout(Duration.ofSeconds(2))
                  .outputFormat(OutputFormat.SILENT)
                  .build();
          PortScanner scanner = new PortScanner(scanConfig);

          scanner.start();

          List<ScanResult> results = scanner.results();
          assertEquals(ScanResult.Status.SUCCEEDED, results.get(0).status(), type + " open port");
          assertEquals(ScanResult.Status.FAILED, results.get(1).status(), type + " closed port");
        } finally {
          proxy.close();
          thread.join(2000);
        }
      }
    }
  }
}
