package com.ioleak.jnetcat.core.ping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class IcmpPingerTest {

  private static final String TIMEOUT = "Request timed out.\r\n";

  private static RunConfig config(String host, int count, String... moreTargets) {
    RunConfig.Builder builder =
        RunConfig.builder()
            .mode(Mode.PING)
            .host(host)
            .pingIcmp(true)
            .pingCount(count)
            .connectTimeout(Duration.ofSeconds(2));
    if (moreTargets.length > 0) {
      List<String> targets = new ArrayList<>();
      targets.add(host);
      targets.addAll(List.of(moreTargets));
      builder.scanTargets(targets);
    }
    return builder.build();
  }

  private static String reply(String address, int rttMs, int ttl) {
    return "Reply from " + address + ": bytes=32 time=" + rttMs + "ms TTL=" + ttl + "\r\n";
  }

  @Test
  void start_replies_collectStatsAndTtl() throws Exception {
    List<List<String>> invocations = new ArrayList<>();
    ProcessRunner runner =
        (command, timeoutMs) -> {
          invocations.add(command);
          int rtt = invocations.size() == 1 ? 10 : 20;
          return new ProcessRunner.Outcome(0, reply("127.0.0.1", rtt, 128), false);
        };
    IcmpPinger pinger = new IcmpPinger(config("127.0.0.1", 2), runner, SystemPing.Os.UNIX);

    pinger.start();
    pinger.close();

    assertEquals(2, invocations.size());
    assertTrue(
        invocations.get(0).containsAll(List.of("-c", "1", "-W", "2", "127.0.0.1")),
        invocations.get(0).toString());
    PingResult result = pinger.results().get(0);
    assertEquals("127.0.0.1", result.host());
    assertEquals(0, result.port());
    assertEquals(2, result.attempts());
    assertEquals(2, result.succeeded());
    assertEquals(10.0, result.minMs());
    assertEquals(15.0, result.avgMs());
    assertEquals(20.0, result.maxMs());
    assertEquals(128, result.ttl());
    assertTrue(pinger.anySucceeded());
  }

  @Test
  void start_mixedReplyAndTimeout_reportsPartialLoss() throws Exception {
    List<ProcessRunner.Outcome> outcomes =
        new ArrayList<>(
            List.of(
                new ProcessRunner.Outcome(0, reply("10.0.0.1", 5, 64), false),
                new ProcessRunner.Outcome(1, TIMEOUT, false)));
    ProcessRunner runner = (command, timeoutMs) -> outcomes.remove(0);
    IcmpPinger pinger = new IcmpPinger(config("10.0.0.1", 2), runner, SystemPing.Os.WINDOWS);

    pinger.start();

    PingResult result = pinger.results().get(0);
    assertEquals(2, result.attempts());
    assertEquals(1, result.succeeded());
    assertEquals(50, result.lossPct());
    assertEquals(5.0, result.avgMs());
    assertEquals(64, result.ttl());
  }

  @Test
  void start_allTimeouts_reportsDownWithoutTtl() throws Exception {
    ProcessRunner runner = (command, timeoutMs) -> new ProcessRunner.Outcome(1, TIMEOUT, false);
    IcmpPinger pinger = new IcmpPinger(config("10.0.0.9", 2), runner, SystemPing.Os.UNIX);

    pinger.start();

    PingResult result = pinger.results().get(0);
    assertEquals(2, result.attempts());
    assertEquals(0, result.succeeded());
    assertFalse(result.up());
    assertNull(result.ttl());
    assertEquals(100, result.lossPct());
    assertFalse(pinger.anySucceeded());
  }

  @Test
  void start_processTimeout_isCountedAsFailedAttempt() throws Exception {
    ProcessRunner runner = (command, timeoutMs) -> new ProcessRunner.Outcome(-1, "", true);
    IcmpPinger pinger = new IcmpPinger(config("10.0.0.1", 1), runner, SystemPing.Os.UNIX);

    pinger.start();

    assertEquals(0, pinger.results().get(0).succeeded());
    assertNull(pinger.results().get(0).ttl());
  }

  @Test
  void start_missingBinary_failsWithExplicitMessage() {
    ProcessRunner runner =
        (command, timeoutMs) -> {
          throw new IOException("Cannot run program \"ping\"");
        };
    IcmpPinger pinger = new IcmpPinger(config("10.0.0.1", 1), runner, SystemPing.Os.UNIX);

    IOException ex = assertThrows(IOException.class, pinger::start);
    assertTrue(ex.getMessage().contains("--jn-ping-icmp-bin"), ex.getMessage());
  }

  @Test
  void start_multipleTargets_ranksReachableFirst() throws Exception {
    ProcessRunner runner =
        (command, timeoutMs) -> {
          String address = command.get(command.size() - 1);
          if ("127.0.0.1".equals(address)) {
            return new ProcessRunner.Outcome(
                0, "Reply from 127.0.0.1: bytes=32 time=2ms TTL=128", false);
          }
          return new ProcessRunner.Outcome(1, TIMEOUT, false);
        };
    IcmpPinger pinger =
        new IcmpPinger(config("10.0.0.9", 1, "127.0.0.1"), runner, SystemPing.Os.UNIX);

    pinger.start();

    List<PingResult> results = pinger.results();
    assertEquals(2, results.size());
    assertEquals("127.0.0.1", results.get(0).host());
    assertTrue(results.get(0).up());
    assertEquals("10.0.0.9", results.get(1).host());
    assertFalse(results.get(1).up());
  }

  @Test
  void start_customBinary_isUsed() throws Exception {
    List<String> command = new ArrayList<>();
    ProcessRunner runner =
        (argv, timeoutMs) -> {
          command.addAll(argv);
          return new ProcessRunner.Outcome(0, reply("127.0.0.1", 1, 128), false);
        };
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("127.0.0.1")
            .pingIcmp(true)
            .pingIcmpBinary("/opt/ping")
            .pingCount(1)
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    IcmpPinger pinger = new IcmpPinger(config, runner, SystemPing.Os.UNIX);

    pinger.start();

    assertEquals("/opt/ping", command.get(0));
    assertTrue(pinger.results().get(0).up());
  }

  @Test
  void start_loopWithStopOnUp_stopsAtFirstReply() throws Exception {
    ProcessRunner runner =
        (command, timeoutMs) -> new ProcessRunner.Outcome(0, reply("127.0.0.1", 3, 128), false);
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("127.0.0.1")
            .pingIcmp(true)
            .pingCount(1)
            .pingLoop(true)
            .pingStopOnUp(true)
            .pingInterval(Duration.ofMillis(10))
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    IcmpPinger pinger = new IcmpPinger(config, runner, SystemPing.Os.UNIX);

    pinger.start();

    assertEquals(1, pinger.results().size());
    assertTrue(pinger.results().get(0).up());
    assertEquals(128, pinger.results().get(0).ttl());
  }

  @Test
  void start_loopWithFailStop_stopsAfterConsecutiveTimeouts() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    ProcessRunner runner =
        (command, timeoutMs) -> {
          calls.incrementAndGet();
          return new ProcessRunner.Outcome(1, TIMEOUT, false);
        };
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PING)
            .host("10.0.0.9")
            .pingIcmp(true)
            .pingCount(1)
            .pingLoop(true)
            .pingFailStop(2)
            .pingInterval(Duration.ofMillis(10))
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    IcmpPinger pinger = new IcmpPinger(config, runner, SystemPing.Os.UNIX);

    pinger.start();

    assertEquals(2, calls.get());
    assertFalse(pinger.results().get(0).up());
  }

  @Test
  void start_unresolvedTarget_reportsErrorWithoutRunningPing() throws Exception {
    ProcessRunner runner =
        (command, timeoutMs) -> {
          throw new AssertionError("ping must not run for an unresolved target");
        };
    IcmpPinger pinger =
        new IcmpPinger(config("no-such-host.invalid", 1), runner, SystemPing.Os.UNIX);

    pinger.start();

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

    assertThrows(
        IllegalArgumentException.class,
        () ->
            new IcmpPinger(
                clientConfig,
                (command, timeoutMs) -> new ProcessRunner.Outcome(0, "", false),
                SystemPing.Os.UNIX));
  }

  @Test
  void start_realSystemPing_answersLoopback() throws Exception {
    IcmpPinger pinger =
        new IcmpPinger(
            RunConfig.builder()
                .mode(Mode.PING)
                .host("127.0.0.1")
                .pingIcmp(true)
                .pingCount(1)
                .connectTimeout(Duration.ofSeconds(2))
                .build());
    try {
      pinger.start();
    } catch (IOException ex) {
      Assumptions.assumeTrue(false, "system ping binary not available: " + ex.getMessage());
      return;
    }

    PingResult result = pinger.results().get(0);
    Assumptions.assumeTrue(result.up(), "system ping did not answer loopback: " + result);
    assertEquals(1, result.succeeded());
    assertTrue(result.avgMs() >= 0.0);
    assertNotNull(result.ttl());
  }
}
