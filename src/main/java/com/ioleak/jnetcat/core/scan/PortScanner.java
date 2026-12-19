package com.ioleak.jnetcat.core.scan;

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
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

import com.ioleak.jnetcat.config.Endpoint;
import com.ioleak.jnetcat.config.PortRange;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;

/**
 * {@code -z} zero-I/O port scan. TCP: connect then close immediately. UDP: a datagram is sent
 * and the port is reported as succeeded unless sending failed (same caveat as {@code nc -uz}).
 * Ports are scanned with {@code --jn-scan-threads} concurrent connections (default 16);
 * results are always published ordered by port.
 */
public final class PortScanner implements NetworkTool {

  public static final int DEFAULT_SCAN_THREADS = 16;

  private final RunConfig config;
  private final List<ScanResult> results = new CopyOnWriteArrayList<>();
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
    Endpoint endpoint = config.endpoint();

    InetAddress address;
    try {
      address = AddressResolver.resolveDestination(endpoint.host(), endpoint.family(), endpoint.resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException("Cannot resolve host " + endpoint.host() + " (" + ex.getMessage() + ")", ex);
    }

    int timeoutMs = config.timing().connectTimeoutMs();
    List<Integer> ports = new ArrayList<>();
    for (PortRange range : endpoint.ports()) {
      range.ports().forEach(ports::add);
    }
    if (ports.isEmpty()) {
      return;
    }

    int threads = config.io().scanThreads() == null ? DEFAULT_SCAN_THREADS : config.io().scanThreads();
    int poolSize = Math.max(1, Math.min(threads, ports.size()));
    ScanResult[] ordered = new ScanResult[ports.size()];
    ExecutorService executor = Executors.newFixedThreadPool(poolSize, runnable -> {
      Thread thread = new Thread(runnable, "port-scan");
      thread.setDaemon(true);
      return thread;
    });

    try {
      List<Future<?>> futures = new ArrayList<>(ports.size());
      for (int index = 0; index < ports.size(); index++) {
        int resultIndex = index;
        int port = ports.get(index);
        futures.add(executor.submit(() -> {
          if (!closed) {
            ordered[resultIndex] = config.protocol() == Protocol.TCP
                    ? scanTcp(endpoint.host(), address, port, timeoutMs)
                    : scanUdp(endpoint.host(), address, port);
          }
        }));
      }

      for (Future<?> future : futures) {
        try {
          future.get();
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          break;
        } catch (ExecutionException ex) {
          // scanTcp/scanUdp report failures as results; nothing else is expected here
        }
      }
    } finally {
      executor.shutdownNow();
    }

    for (ScanResult result : ordered) {
      if (result != null) {
        results.add(result);
      }
    }
  }

  private ScanResult scanTcp(String host, InetAddress address, int port, int timeoutMs) {
    long start = System.nanoTime();
    Socket socket = new Socket();

    try {
      activeSockets.add(socket);
      if (closed) {
        return null;
      }

      InetSocketAddress target = new InetSocketAddress(address, port);
      if (timeoutMs > 0) {
        socket.connect(target, timeoutMs);
      } else {
        socket.connect(target);
      }

      if (config.tls().enabled()) {
        String name = TlsContexts.verificationName(config.tls(), host);
        SSLContext context = TlsContexts.context(config.tls(), false);
        SSLSocket sslSocket = (SSLSocket) context.getSocketFactory().createSocket(socket, name, port, true);
        sslSocket.setSSLParameters(TlsContexts.parameters(config.tls(), false, name));
        sslSocket.startHandshake();
      }

      return new ScanResult(host, port, ScanResult.Status.SUCCEEDED, elapsedMs(start));
    } catch (SocketTimeoutException ex) {
      return closed ? null : new ScanResult(host, port, ScanResult.Status.TIMED_OUT, elapsedMs(start));
    } catch (IOException ex) {
      return closed ? null : new ScanResult(host, port, ScanResult.Status.FAILED, elapsedMs(start));
    } finally {
      activeSockets.remove(socket);
      Io.closeQuietly(socket);
    }
  }

  private ScanResult scanUdp(String host, InetAddress address, int port) {
    long start = System.nanoTime();
    DatagramSocket socket = null;

    try {
      socket = new DatagramSocket();
      activeSockets.add(socket);
      if (closed) {
        return null;
      }
      socket.send(new DatagramPacket(new byte[1], 1, address, port));
      return new ScanResult(host, port, ScanResult.Status.SUCCEEDED, elapsedMs(start));
    } catch (IOException ex) {
      return closed ? null : new ScanResult(host, port, ScanResult.Status.FAILED, elapsedMs(start));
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
