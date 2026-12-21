package com.ioleak.jnetcat.core.ping;

import com.ioleak.jnetcat.config.PingOptions;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanOptions;
import com.ioleak.jnetcat.core.dns.ReverseLookup;
import com.ioleak.jnetcat.core.proxy.ProxyConnector;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.ReverseDns;
import com.ioleak.jnetcat.util.SocketTunings;
import com.ioleak.jnetcat.util.TargetSpecs;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * {@code --jn-ping} TCP connect benchmark. Every target is probed {@code --jn-ping-count} times on
 * a single port (connect then immediate close, timed in nanoseconds); results are ranked by average
 * latency. Targets are probed concurrently (bounded by {@code --jn-scan-threads} or the scan
 * profile concurrency) while the attempts of one target run sequentially.
 *
 * <p>With {@code --jn-ping-loop} the single target is probed in a watchdog loop instead: one
 * timestamped log line per cycle on stderr, until {@code --jn-ping-fail-stop} consecutive down
 * cycles, the first up cycle when {@code --jn-ping-stop-on-up} is set, or {@link #close()}.
 */
public final class TcpPinger implements Pinger {

  private static final Log LOG = Log.of(TcpPinger.class);

  private final RunConfig config;
  private final List<PingResult> results = new CopyOnWriteArrayList<>();
  private final List<String> errors = new CopyOnWriteArrayList<>();
  private final Set<Closeable> activeSockets = ConcurrentHashMap.newKeySet();

  private volatile boolean closed;
  private volatile Thread runner;

  public TcpPinger(RunConfig config) {
    if (!config.isPing()) {
      throw new IllegalArgumentException("TcpPinger requires a ping configuration (--jn-ping)");
    }
    this.config = config;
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
    int port = config.port();
    int threads =
        config.io().scanThreads() != null
            ? config.io().scanThreads()
            : scan.effectiveProfile().concurrency();
    int connectTimeoutMs = config.timing().connectTimeoutMs();
    InetAddress proxyAddress =
        config.proxy().enabled()
            ? ProxyConnector.resolveProxy(
                config.proxy(), config.endpoint().family(), config.endpoint().resolveDns())
            : null;
    InetAddress sourceAddress = resolveSourceAddress();

    runner = Thread.currentThread();
    try {
      if (ping.loop()) {
        runWatchdog(targets.get(0), ptrs, port, connectTimeoutMs, proxyAddress, sourceAddress);
      } else {
        runBenchmark(targets, ptrs, port, threads, connectTimeoutMs, proxyAddress, sourceAddress);
      }
    } finally {
      runner = null;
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
      List<TargetSpecs.Target> targets,
      Map<InetAddress, String> ptrs,
      int port,
      int threads,
      int connectTimeoutMs,
      InetAddress proxyAddress,
      InetAddress sourceAddress) {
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
                    return measure(
                        target,
                        ptr(ptrs, target),
                        port,
                        connectTimeoutMs,
                        proxyAddress,
                        sourceAddress);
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
        } catch (ExecutionException | CancellationException ex) {
          LOG.debug("Ping task failed: {}", ex.getMessage());
        }
      }
    } finally {
      executor.shutdownNow();
    }
  }

  private void runWatchdog(
      TargetSpecs.Target target,
      Map<InetAddress, String> ptrs,
      int port,
      int connectTimeoutMs,
      InetAddress proxyAddress,
      InetAddress sourceAddress) {
    PingOptions ping = config.ping();
    long periodMs = ping.loopIntervalMs();
    int consecutiveDown = 0;
    while (!closed) {
      PingResult cycle =
          measure(target, ptr(ptrs, target), port, connectTimeoutMs, proxyAddress, sourceAddress);
      if (closed) {
        break;
      }
      results.clear();
      results.add(cycle);
      if (cycle.up()) {
        consecutiveDown = 0;
        LOG.info(
            "{}:{} UP avg {}ms (min {}ms, max {}ms, {}/{})",
            cycle.host(),
            port,
            formatMs(cycle.avgMs()),
            formatMs(cycle.minMs()),
            formatMs(cycle.maxMs()),
            cycle.succeeded(),
            cycle.attempts());
        if (ping.stopOnUp()) {
          break;
        }
      } else {
        consecutiveDown++;
        LOG.info("{}:{} DOWN (0/{} connect succeeded)", cycle.host(), port, cycle.attempts());
        if (ping.failStop() != null && consecutiveDown >= ping.failStop()) {
          break;
        }
      }
      if (!pause(periodMs)) {
        break;
      }
    }
  }

  private PingResult measure(
      TargetSpecs.Target target,
      String ptr,
      int port,
      int connectTimeoutMs,
      InetAddress proxyAddress,
      InetAddress sourceAddress) {
    PingOptions ping = config.ping();
    int count = ping.count();
    int pauseMs = ping.intervalMs();
    long[] samples = new long[count];
    int attempted = 0;
    int succeeded = 0;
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
      long start = System.nanoTime();
      Socket socket = new Socket();
      try {
        activeSockets.add(socket);
        SocketTunings.apply(socket, config.tuning());
        if (sourceAddress != null) {
          socket.bind(new InetSocketAddress(sourceAddress, 0));
        }
        if (proxyAddress != null) {
          ProxyConnector.connect(
              socket, config.proxy(), proxyAddress, target.address(), port, connectTimeoutMs);
        } else {
          InetSocketAddress endpoint = new InetSocketAddress(target.address(), port);
          if (connectTimeoutMs > 0) {
            socket.connect(endpoint, connectTimeoutMs);
          } else {
            socket.connect(endpoint);
          }
        }
        samples[succeeded++] = System.nanoTime() - start;
      } catch (SocketTimeoutException ex) {
        LOG.debug("{}:{} attempt {} timed out", target.label(), port, attempt + 1);
      } catch (IOException ex) {
        LOG.debug(
            "{}:{} attempt {} failed: {}", target.label(), port, attempt + 1, ex.getMessage());
      } finally {
        activeSockets.remove(socket);
        Io.closeQuietly(socket);
      }
    }
    return PingResult.of(
        target.label(),
        target.address().getHostAddress(),
        ptr,
        port,
        attempted,
        Arrays.copyOf(samples, succeeded));
  }

  private static String ptr(Map<InetAddress, String> ptrs, TargetSpecs.Target target) {
    String ptr = ptrs.get(target.address());
    if (ptr != null && ptr.equals(target.label())) {
      return null;
    }
    return ptr;
  }

  private InetAddress resolveSourceAddress() throws IOException {
    String source = config.io().sourceAddress();
    if (source == null) {
      return null;
    }
    try {
      return AddressResolver.resolveLocal(
          source, config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve source address '" + source + "' (" + ex.getMessage() + ")", ex);
    }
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

  /** Results ranked by average latency (see {@link PingResult#ranked(List)}). */
  public List<PingResult> results() {
    return PingResult.ranked(results);
  }

  /** Target resolution errors (unresolved hosts, invalid specifications). */
  public List<String> errors() {
    return List.copyOf(errors);
  }

  public boolean anySucceeded() {
    return results.stream().anyMatch(PingResult::up);
  }

  @Override
  public void close() {
    closed = true;
    for (Closeable socket : activeSockets) {
      Io.closeQuietly(socket);
    }
    Thread thread = runner;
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
