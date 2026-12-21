package com.ioleak.jnetcat.core.ping;

import com.ioleak.jnetcat.config.PingOptions;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanOptions;
import com.ioleak.jnetcat.core.dns.ReverseLookup;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.ReverseDns;
import com.ioleak.jnetcat.util.TargetSpecs;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * {@code --jn-ping --jn-ping-icmp} ICMP echo benchmark: every attempt runs the OS {@code ping}
 * binary once (no privileges, no raw sockets in Java) on the resolved numeric address, so the
 * external tool never does DNS. RTT and TTL come from the reply line ({@link PingOutputParser}).
 * Targets are resolved concurrently by {@link TargetSpecs}, probed concurrently (bounded by {@code
 * --jn-scan-threads} or the scan profile) and ranked by average latency, exactly like {@link
 * TcpPinger}; {@code --jn-ping-loop} gives the same watchdog behaviour.
 *
 * <p>The ping process is killed when it exceeds the echo timeout plus a margin. A ping binary that
 * cannot be started fails the run with an explicit error instead of reporting every target down.
 */
public final class IcmpPinger implements Pinger {

  private static final Log LOG = Log.of(IcmpPinger.class);

  private final RunConfig config;
  private final ProcessRunner runner;
  private final SystemPing.Os os;
  private final List<PingResult> results = new CopyOnWriteArrayList<>();
  private final List<String> errors = new CopyOnWriteArrayList<>();

  private volatile boolean closed;
  private volatile Thread runnerThread;

  public IcmpPinger(RunConfig config) {
    this(config, ProcessRunner.system(), SystemPing.currentOs());
  }

  /** Test constructor: injects the process runner (no real ping binary needed). */
  IcmpPinger(RunConfig config, ProcessRunner runner, SystemPing.Os os) {
    if (!config.isPing()) {
      throw new IllegalArgumentException("IcmpPinger requires a ping configuration (--jn-ping)");
    }
    this.config = config;
    this.runner = runner;
    this.os = os;
  }

  @Override
  public void start() throws IOException {
    PingOptions ping = config.ping();
    ScanOptions scan = config.scan();
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            targetSpecs(ping, scan),
            scan.exclude(),
            config.endpoint().family(),
            config.endpoint().resolveDns());
    errors.addAll(expansion.errors());
    List<TargetSpecs.Target> targets = expansion.targets();
    if (targets.isEmpty()) {
      return;
    }
    if (ping.loop() && targets.size() != 1) {
      throw new IllegalArgumentException(
          "--jn-ping-loop requires a single target (got " + targets.size() + ")");
    }

    Map<InetAddress, String> ptrs = resolvePtrs(targets, scan.reverseDns());
    int threads =
        config.io().scanThreads() != null
            ? config.io().scanThreads()
            : scan.effectiveProfile().concurrency();

    runnerThread = Thread.currentThread();
    try {
      if (ping.loop()) {
        runWatchdog(targets.get(0), ptrs);
      } else {
        runBenchmark(targets, ptrs, threads);
      }
    } finally {
      runnerThread = null;
    }
  }

  private List<String> targetSpecs(PingOptions ping, ScanOptions scan) {
    if (ping.hostTemplate() != null) {
      return ping.hostTemplate().expand();
    }
    if (!scan.targets().isEmpty()) {
      return scan.targets();
    }
    return List.of(config.endpoint().host());
  }

  private Map<InetAddress, String> resolvePtrs(
      List<TargetSpecs.Target> targets, boolean reverseDns) {
    if (!reverseDns) {
      return Map.of();
    }
    List<InetAddress> addresses = new ArrayList<>(targets.size());
    for (TargetSpecs.Target target : targets) {
      addresses.add(target.address());
    }
    return ReverseLookup.forConfig(
            config.dns(),
            config.endpoint().family(),
            config.endpoint().resolveDns(),
            ReverseDns.DEFAULT_TIMEOUT_MS)
        .resolveAll(addresses);
  }

  private void runBenchmark(
      List<TargetSpecs.Target> targets, Map<InetAddress, String> ptrs, int threads)
      throws IOException {
    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    Semaphore permits = new Semaphore(Math.max(1, Math.min(threads, targets.size())));
    try {
      List<Future<PingResult>> futures = new ArrayList<>(targets.size());
      for (TargetSpecs.Target target : targets) {
        futures.add(
            executor.submit(
                () -> {
                  try {
                    permits.acquire();
                  } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return null;
                  }
                  try {
                    if (closed) {
                      return null;
                    }
                    return measure(target, ptr(ptrs, target));
                  } finally {
                    permits.release();
                  }
                }));
      }
      for (Future<PingResult> future : futures) {
        if (closed) {
          break;
        }
        try {
          PingResult result = future.get();
          if (result != null) {
            results.add(result);
          }
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          break;
        } catch (ExecutionException ex) {
          if (ex.getCause() instanceof IOException io) {
            throw io;
          }
          LOG.debug("ICMP ping task failed: {}", ex.getMessage());
        } catch (CancellationException ex) {
          LOG.debug("ICMP ping task cancelled");
        }
      }
    } finally {
      executor.shutdownNow();
    }
  }

  private void runWatchdog(TargetSpecs.Target target, Map<InetAddress, String> ptrs)
      throws IOException {
    PingOptions ping = config.ping();
    long periodMs = ping.loopIntervalMs();
    int consecutiveDown = 0;
    while (!closed) {
      PingResult cycle = measure(target, ptr(ptrs, target));
      if (closed) {
        break;
      }
      results.clear();
      results.add(cycle);
      if (cycle.up()) {
        consecutiveDown = 0;
        LOG.info(
            "{} ICMP UP avg {}ms (min {}ms, max {}ms, {}/{}){}",
            cycle.host(),
            formatMs(cycle.avgMs()),
            formatMs(cycle.minMs()),
            formatMs(cycle.maxMs()),
            cycle.succeeded(),
            cycle.attempts(),
            cycle.ttl() == null ? "" : ", ttl " + cycle.ttl());
        if (ping.stopOnUp()) {
          break;
        }
      } else {
        consecutiveDown++;
        LOG.info("{} ICMP DOWN (0/{} echo replies)", cycle.host(), cycle.attempts());
        if (ping.failStop() != null && consecutiveDown >= ping.failStop()) {
          break;
        }
      }
      if (!pause(periodMs)) {
        break;
      }
    }
  }

  private PingResult measure(TargetSpecs.Target target, String ptr) throws IOException {
    PingOptions ping = config.ping();
    int count = ping.count();
    int pauseMs = ping.intervalMs();
    int timeoutMs = config.timing().connectTimeoutMs();
    int processTimeoutMs = SystemPing.processTimeoutMs(timeoutMs);
    long[] samples = new long[count];
    int attempted = 0;
    int succeeded = 0;
    Integer ttl = null;
    for (int attempt = 0; attempt < count; attempt++) {
      if (closed) {
        break;
      }
      if (attempt > 0 && pauseMs > 0 && !pause(pauseMs)) {
        break;
      }
      if (closed) {
        break;
      }
      attempted++;
      List<String> command =
          SystemPing.command(ping.icmpBinary(), os, timeoutMs, target.address().getHostAddress());
      ProcessRunner.Outcome outcome;
      try {
        outcome = runner.run(command, processTimeoutMs);
      } catch (IOException ex) {
        throw new IOException(
            "Cannot run ping command '"
                + command.get(0)
                + "' ("
                + ex.getMessage()
                + "); use --jn-ping-icmp-bin <path>",
            ex);
      }
      if (outcome.timedOut()) {
        LOG.debug("{} ICMP attempt {} timed out", target.label(), attempt + 1);
        continue;
      }
      Optional<PingOutputParser.Reply> reply = PingOutputParser.parse(outcome.output());
      if (reply.isEmpty()) {
        LOG.debug(
            "{} ICMP attempt {} failed (exit {}): {}",
            target.label(),
            attempt + 1,
            outcome.exitCode(),
            firstLine(outcome.output()));
        continue;
      }
      samples[succeeded++] = Math.round(reply.get().rttMs() * 1_000_000.0);
      if (ttl == null) {
        ttl = reply.get().ttl();
      }
    }
    return PingResult.of(
        target.label(),
        target.address().getHostAddress(),
        ptr,
        0,
        attempted,
        Arrays.copyOf(samples, succeeded),
        ttl);
  }

  private static String ptr(Map<InetAddress, String> ptrs, TargetSpecs.Target target) {
    String ptr = ptrs.get(target.address());
    if (ptr != null && ptr.equals(target.label())) {
      return null;
    }
    return ptr;
  }

  private static boolean pause(long millis) {
    try {
      Thread.sleep(millis);
      return true;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static String formatMs(double value) {
    return String.format(Locale.ROOT, "%.1f", value);
  }

  private static String firstLine(String output) {
    if (output == null || output.isBlank()) {
      return "";
    }
    String trimmed = output.trim();
    int newline = trimmed.indexOf('\n');
    String line = newline < 0 ? trimmed : trimmed.substring(0, newline);
    return line.length() > 160 ? line.substring(0, 160) + "..." : line;
  }

  @Override
  public List<PingResult> results() {
    return PingResult.ranked(results);
  }

  @Override
  public List<String> errors() {
    return List.copyOf(errors);
  }

  @Override
  public boolean anySucceeded() {
    return results.stream().anyMatch(PingResult::up);
  }

  @Override
  public void close() {
    closed = true;
    Thread thread = runnerThread;
    if (thread != null && thread != Thread.currentThread()) {
      thread.interrupt();
    }
  }

  @Override
  public int localPort() {
    return -1;
  }

  @Override
  public boolean isRunning() {
    return !closed;
  }
}
