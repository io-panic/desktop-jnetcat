package com.ioleak.jnetcat.core.ping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.testsupport.EchoServer;
import com.ioleak.jnetcat.util.HostTemplate;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class TcpPingerTest {

  private static int freePort() throws IOException {
    try (ServerSocket probe = new ServerSocket(0)) {
      return probe.getLocalPort();
    }
  }

  private static RunConfig.Builder pingConfig(String host, int port) {
    return RunConfig.builder()
        .mode(Mode.PING)
        .host(host)
        .port(port)
        .connectTimeout(Duration.ofSeconds(2));
  }

  @Test
  void start_openPort_measuresEveryAttempt() throws Exception {
    try (EchoServer server = new EchoServer()) {
      TcpPinger pinger = new TcpPinger(pingConfig("127.0.0.1", server.port()).pingCount(3).build());

      pinger.start();
      pinger.close();

      List<PingResult> results = pinger.results();
      assertEquals(1, results.size());
      PingResult result = results.get(0);
      assertEquals("127.0.0.1", result.host());
      assertEquals("127.0.0.1", result.address());
      assertEquals(server.port(), result.port());
      assertEquals(3, result.attempts());
      assertEquals(3, result.succeeded());
      assertTrue(result.up());
      assertEquals(0, result.lossPct());
      assertTrue(result.avgMs() >= 0.0, "avg latency must be measured");
      assertTrue(pinger.anySucceeded());
    }
  }

  @Test
  void start_closedPort_reportsDownTarget() throws Exception {
    int closedPort = freePort();
    TcpPinger pinger = new TcpPinger(pingConfig("127.0.0.1", closedPort).pingCount(2).build());

    pinger.start();
    pinger.close();

    PingResult result = pinger.results().get(0);
    assertEquals(2, result.attempts());
    assertEquals(0, result.succeeded());
    assertFalse(result.up());
    assertEquals(100, result.lossPct());
    assertEquals(0.0, result.avgMs());
    assertFalse(pinger.anySucceeded());
  }

  @Test
  void start_multipleTargets_ranksReachableFirst() throws Exception {
    try (EchoServer server = new EchoServer()) {
      RunConfig config =
          RunConfig.builder()
              .mode(Mode.PING)
              .host("203.0.113.1")
              .port(server.port())
              .scanTargets(List.of("203.0.113.1", "127.0.0.1"))
              .connectTimeout(Duration.ofMillis(300))
              .pingCount(1)
              .build();
      TcpPinger pinger = new TcpPinger(config);

      pinger.start();
      pinger.close();

      List<PingResult> results = pinger.results();
      assertEquals(2, results.size());
      assertEquals("127.0.0.1", results.get(0).host());
      assertTrue(results.get(0).up());
      assertEquals("203.0.113.1", results.get(1).host());
      assertFalse(results.get(1).up());
    }
  }

  @Test
  void start_withHostTemplate_expandsTargets() throws Exception {
    try (EchoServer server = new EchoServer()) {
      RunConfig config =
          RunConfig.builder()
              .mode(Mode.PING)
              .port(server.port())
              .pingTemplate(HostTemplate.parse("127.0.0.%d", "1-1"))
              .pingCount(1)
              .connectTimeout(Duration.ofSeconds(2))
              .build();
      TcpPinger pinger = new TcpPinger(config);

      pinger.start();
      pinger.close();

      assertEquals(1, pinger.results().size());
      assertEquals("127.0.0.1", pinger.results().get(0).host());
      assertTrue(pinger.anySucceeded());
    }
  }

  @Test
  void start_loopWithFailStop_stopsAfterConsecutiveFailures() throws Exception {
    int closedPort = freePort();
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("127.0.0.1")
            .port(closedPort)
            .pingCount(1)
            .pingLoop(true)
            .pingFailStop(1)
            .pingInterval(Duration.ofMillis(10))
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    TcpPinger pinger = new TcpPinger(config);

    pinger.start();
    pinger.close();

    List<PingResult> results = pinger.results();
    assertEquals(1, results.size());
    assertFalse(results.get(0).up());
    assertFalse(pinger.anySucceeded());
  }

  @Test
  void start_loopWithStopOnUp_stopsAtFirstSuccess() throws Exception {
    try (EchoServer server = new EchoServer()) {
      RunConfig config =
          RunConfig.builder()
              .mode(Mode.PING)
              .host("127.0.0.1")
              .port(server.port())
              .pingCount(1)
              .pingLoop(true)
              .pingStopOnUp(true)
              .pingInterval(Duration.ofMillis(10))
              .connectTimeout(Duration.ofSeconds(2))
              .build();
      TcpPinger pinger = new TcpPinger(config);

      pinger.start();
      pinger.close();

      assertEquals(1, pinger.results().size());
      assertTrue(pinger.results().get(0).up());
    }
  }

  @Test
  void start_loopWithExpandedMultipleTargets_throws() {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("10.0.0.1-2")
            .port(443)
            .scanTargets(List.of("10.0.0.1-2"))
            .pingCount(1)
            .pingLoop(true)
            .build();
    TcpPinger pinger = new TcpPinger(config);

    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, pinger::start);
    assertTrue(ex.getMessage().contains("single target"), ex.getMessage());
  }

  @Test
  void start_unresolvedTarget_reportsErrorAndNoResult() throws Exception {
    TcpPinger pinger = new TcpPinger(pingConfig("no-such-host.invalid", 80).pingCount(1).build());

    pinger.start();
    pinger.close();

    assertTrue(pinger.results().isEmpty());
    assertFalse(pinger.anySucceeded());
    assertEquals(1, pinger.errors().size());
    assertTrue(
        pinger.errors().get(0).startsWith("Cannot resolve host no-such-host.invalid"),
        pinger.errors().get(0));
  }

  @Test
  void new_withNonPingConfig_throws() {
    RunConfig clientConfig = RunConfig.builder().host("127.0.0.1").port(80).build();

    assertThrows(IllegalArgumentException.class, () -> new TcpPinger(clientConfig));
  }

  @Test
  void close_beforeStart_isNotRunningAnymore() {
    TcpPinger pinger = new TcpPinger(pingConfig("127.0.0.1", 80).pingCount(1).build());

    assertTrue(pinger.isRunning());
    pinger.close();

    assertFalse(pinger.isRunning());
    assertEquals(-1, pinger.localPort());
  }
}
