package com.ioleak.jnetcat.core.scan;

import com.ioleak.jnetcat.config.Endpoint;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ScanOptions;
import com.ioleak.jnetcat.config.ScanProfile;
import com.ioleak.jnetcat.config.Timing;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.dns.ReverseLookup;
import com.ioleak.jnetcat.core.proxy.ProxyConnector;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.ReverseDns;
import com.ioleak.jnetcat.util.SocketTunings;
import com.ioleak.jnetcat.util.TargetSpecs;
import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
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
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * {@code -z} port scan, with an Nmap-style subset when {@code --jn-nmap} is set. TCP: connect then
 * close immediately (optional {@code --jn-service} probing, optional {@code --ssl} handshake). UDP:
 * a datagram is sent and the port is reported as succeeded unless sending failed (same caveat as
 * {@code nc -uz}).
 *
 * <p>Probes run on virtual threads bounded by a semaphore: {@code --jn-scan-threads} when set, else
 * the {@code --jn-scan-profile} concurrency (default 16). Hosts are scanned one after the other;
 * results are always published ordered by host then by port.
 */
public final class PortScanner implements NetworkTool {

  public static final int DEFAULT_SCAN_THREADS = 16;

  private record ScanContext(
      int connectTimeoutMs,
      int readTimeoutMs,
      long delayMs,
      boolean service,
      InetAddress proxyAddress) {}

  private record ResolvedTarget(
      String label, InetAddress address, String addressText, String ptr) {}

  private final RunConfig config;
  private final List<ScanResult> results = new CopyOnWriteArrayList<>();
  private final List<String> errors = new CopyOnWriteArrayList<>();
  private final Set<Closeable> activeSockets = ConcurrentHashMap.newKeySet();

  private volatile boolean closed;

  public PortScanner(RunConfig config) {
    if (!config.isScan()) {
      throw new IllegalArgumentException("PortScanner requires a scan configuration (-z)");
    }
    this.config = config;
  }

  @Override
  public void start() throws IOException {
    ScanOptions scan = config.scan();
    List<ResolvedTarget> targets = resolveTargets(config.endpoint(), scan);
    if (targets.isEmpty()) {
      return;
    }

    List<Integer> ports = ports(config.endpoint());
    if (ports.isEmpty()) {
      return;
    }

    ScanProfile profile = scan.effectiveProfile();
    Timing timing = config.timing();
    int threads =
        config.io().scanThreads() != null ? config.io().scanThreads() : profile.concurrency();
    long delayMs = timing.delayMs() > 0 ? timing.delayMs() : profile.delayMs();
    int readTimeoutMs =
        timing.idleTimeoutMs() > 0 ? timing.idleTimeoutMs() : profile.readTimeoutMs();
    InetAddress proxyAddress =
        config.proxy().enabled()
            ? ProxyConnector.resolveProxy(
                config.proxy(), config.endpoint().family(), config.endpoint().resolveDns())
            : null;
    ScanContext context =
        new ScanContext(
            timing.connectTimeoutMs(), readTimeoutMs, delayMs, scan.service(), proxyAddress);
    InetAddress sourceAddress = resolveSourceAddress(config);

    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    Semaphore permits = new Semaphore(Math.max(1, Math.min(threads, ports.size())));
    try {
      for (ResolvedTarget target : targets) {
        if (closed || Thread.currentThread().isInterrupted()) {
          break;
        }
        ScanResult[] ordered = new ScanResult[ports.size()];
        List<Future<ScanResult>> futures = new ArrayList<>(ports.size());
        for (int index = 0; index < ports.size(); index++) {
          int port = ports.get(index);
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
                      if (context.delayMs() > 0) {
                        try {
                          Thread.sleep(context.delayMs());
                        } catch (InterruptedException ex) {
                          Thread.currentThread().interrupt();
                          return null;
                        }
                      }
                      if (closed) {
                        return null;
                      }
                      return config.protocol() == Protocol.TCP
                          ? scanTcp(target, port, context, sourceAddress)
                          : scanUdp(target, port, sourceAddress);
                    } finally {
                      permits.release();
                    }
                  }));
        }

        boolean interrupted = false;
        for (int index = 0; index < futures.size(); index++) {
          try {
            ordered[index] = futures.get(index).get();
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            interrupted = true;
            break;
          } catch (ExecutionException | CancellationException ex) {
            // scanTcp/scanUdp report failures as results; nothing else is expected here
          }
        }

        for (ScanResult result : ordered) {
          if (result != null) {
            results.add(result);
          }
        }
        if (interrupted) {
          break;
        }
      }
    } finally {
      executor.shutdownNow();
    }
  }

  private List<ResolvedTarget> resolveTargets(Endpoint endpoint, ScanOptions scan)
      throws IOException {
    List<String> specs;
    if (scan.nmap()) {
      specs = scan.targets().isEmpty() ? List.of(endpoint.host()) : scan.targets();
    } else {
      specs = List.of(endpoint.host());
    }

    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(specs, scan.exclude(), endpoint.family(), endpoint.resolveDns());
    if (scan.nmap()) {
      errors.addAll(expansion.errors());
    } else if (!expansion.errors().isEmpty()) {
      throw new IOException(expansion.errors().get(0));
    }

    Map<InetAddress, String> ptrs;
    if (scan.reverseDns()) {
      List<InetAddress> addresses = new ArrayList<>(expansion.targets().size());
      for (TargetSpecs.Target target : expansion.targets()) {
        addresses.add(target.address());
      }
      ptrs =
          ReverseLookup.forConfig(
                  config.dns(),
                  config.endpoint().family(),
                  config.endpoint().resolveDns(),
                  ReverseDns.DEFAULT_TIMEOUT_MS)
              .resolveAll(addresses);
    } else {
      ptrs = Map.of();
    }

    List<ResolvedTarget> resolved = new ArrayList<>(expansion.targets().size());
    for (TargetSpecs.Target target : expansion.targets()) {
      String ptr = ptrs.get(target.address());
      if (ptr != null && ptr.equals(target.label())) {
        ptr = null;
      }
      resolved.add(
          new ResolvedTarget(
              target.label(), target.address(), target.address().getHostAddress(), ptr));
    }
    return resolved;
  }

  private static InetAddress resolveSourceAddress(RunConfig config) throws IOException {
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

  private static List<Integer> ports(Endpoint endpoint) {
    Set<Integer> unique = new LinkedHashSet<>();
    for (PortRange range : endpoint.ports()) {
      range.ports().forEach(port -> unique.add(port));
    }
    return List.copyOf(unique);
  }

  private ScanResult scanTcp(
      ResolvedTarget target, int port, ScanContext context, InetAddress sourceAddress) {
    long start = System.nanoTime();
    Socket socket = new Socket();

    try {
      activeSockets.add(socket);
      if (closed) {
        return null;
      }
      SocketTunings.apply(socket, config.tuning());
      if (sourceAddress != null) {
        socket.bind(new InetSocketAddress(sourceAddress, 0));
      }

      if (context.proxyAddress() != null) {
        ProxyConnector.connect(
            socket,
            config.proxy(),
            context.proxyAddress(),
            target.address(),
            port,
            context.connectTimeoutMs());
      } else {
        InetSocketAddress address = new InetSocketAddress(target.address(), port);
        if (context.connectTimeoutMs() > 0) {
          socket.connect(address, context.connectTimeoutMs());
        } else {
          socket.connect(address);
        }
      }
      long latencyMs = elapsedMs(start);

      if (config.tls().enabled()) {
        handshakeTls(socket, target.label(), port);
      }

      ServiceInfo service = null;
      if (context.service()) {
        service =
            config.tls().enabled()
                ? new ServiceInfo("ssl", null, null, null, null)
                : ServiceProbes.detect(socket, target.label(), port, context.readTimeoutMs());
      }

      return closed
          ? null
          : new ScanResult(
              target.label(),
              port,
              ScanResult.Status.SUCCEEDED,
              latencyMs,
              service,
              target.addressText(),
              target.ptr());
    } catch (SocketTimeoutException ex) {
      return closed
          ? null
          : new ScanResult(
              target.label(),
              port,
              ScanResult.Status.TIMED_OUT,
              elapsedMs(start),
              null,
              target.addressText(),
              target.ptr());
    } catch (IOException ex) {
      return closed
          ? null
          : new ScanResult(
              target.label(),
              port,
              ScanResult.Status.FAILED,
              elapsedMs(start),
              null,
              target.addressText(),
              target.ptr());
    } finally {
      activeSockets.remove(socket);
      Io.closeQuietly(socket);
    }
  }

  private void handshakeTls(Socket socket, String host, int port) throws IOException {
    String name = TlsContexts.verificationName(config.tls(), host);
    SSLContext context = TlsContexts.context(config.tls(), false);
    SSLSocket sslSocket =
        (SSLSocket) context.getSocketFactory().createSocket(socket, name, port, true);
    sslSocket.setSSLParameters(TlsContexts.parameters(config.tls(), false, name));
    sslSocket.startHandshake();
  }

  private ScanResult scanUdp(ResolvedTarget target, int port, InetAddress sourceAddress) {
    long start = System.nanoTime();
    DatagramSocket socket = null;

    try {
      socket = new DatagramSocket(null);
      activeSockets.add(socket);
      if (closed) {
        return null;
      }
      SocketTunings.apply(socket, config.tuning());
      socket.bind(new InetSocketAddress(sourceAddress, 0));
      socket.send(new DatagramPacket(new byte[1], 1, target.address(), port));
      return new ScanResult(
          target.label(),
          port,
          ScanResult.Status.SUCCEEDED,
          elapsedMs(start),
          null,
          target.addressText(),
          target.ptr());
    } catch (IOException ex) {
      return closed
          ? null
          : new ScanResult(
              target.label(),
              port,
              ScanResult.Status.FAILED,
              elapsedMs(start),
              null,
              target.addressText(),
              target.ptr());
    } finally {
      if (socket != null) {
        activeSockets.remove(socket);
        Io.closeQuietly(socket);
      }
    }
  }

  public List<ScanResult> results() {
    return List.copyOf(results);
  }

  /** Target resolution errors collected in nmap mode (unresolved hosts, invalid specifications). */
  public List<String> errors() {
    return List.copyOf(errors);
  }

  public boolean anySucceeded() {
    return results.stream().anyMatch(result -> result.status() == ScanResult.Status.SUCCEEDED);
  }

  @Override
  public void close() {
    closed = true;
    for (Closeable socket : activeSockets) {
      Io.closeQuietly(socket);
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

  private static long elapsedMs(long startNanos) {
    return (System.nanoTime() - startNanos) / 1_000_000L;
  }
}
