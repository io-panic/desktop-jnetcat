package com.ioleak.jnetcat.core.forward;

import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.SocketPump;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.SocketTunings;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * TCP port forwarding ({@code --jn-forward <local>=<host>:<port>}): each listener relays every
 * client to its fixed target. Multi-client by design, bounded by {@code -m} (default 100) via
 * virtual threads and a semaphore; {@code --allow/--deny}, {@code -w} connect timeout, {@code -i}
 * idle timeout and {@code -s} source address behave like the other tools. Nothing is written to
 * stdout; relay events are logged on stderr.
 */
public final class TcpForwarder implements NetworkTool {

  private static final Log LOG = Log.of(TcpForwarder.class);
  private static final long PERMIT_POLL_MS = 200;

  private record Listener(ForwardSpec spec, ServerSocket serverSocket, InetAddress targetAddress) {}

  private final RunConfig config;
  private final List<Listener> listeners;
  private final AccessPolicyMatcher access;
  private final InetAddress sourceAddress;
  private final Semaphore permits;
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();

  private volatile boolean closed;

  private TcpForwarder(
      RunConfig config,
      List<Listener> listeners,
      AccessPolicyMatcher access,
      InetAddress sourceAddress) {
    this.config = config;
    this.listeners = listeners;
    this.access = access;
    this.sourceAddress = sourceAddress;
    this.permits = new Semaphore(config.maxConnections());
  }

  public static TcpForwarder bind(RunConfig config) throws IOException {
    if (!config.isForward()) {
      throw new IllegalArgumentException("TcpForwarder requires a forward configuration");
    }
    AccessPolicyMatcher access =
        AccessPolicyMatcher.compile(config.io().access(), config.endpoint().resolveDns());

    InetAddress source = null;
    if (config.io().sourceAddress() != null) {
      try {
        source =
            AddressResolver.resolveLocal(
                config.io().sourceAddress(),
                config.endpoint().family(),
                config.endpoint().resolveDns());
      } catch (UnknownHostException ex) {
        throw new IOException(
            "Cannot resolve source address '"
                + config.io().sourceAddress()
                + "' ("
                + ex.getMessage()
                + ")",
            ex);
      }
    }

    List<Listener> listeners = new ArrayList<>();
    try {
      for (ForwardSpec spec : config.forward().specs()) {
        InetAddress target = resolveTarget(spec, config);
        String bindName = spec.bindHost() != null ? spec.bindHost() : config.endpoint().host();
        InetAddress bindAddress =
            AddressResolver.resolveLocal(
                bindName, config.endpoint().family(), config.endpoint().resolveDns());
        ServerSocket serverSocket = new ServerSocket();
        SocketTunings.apply(serverSocket, config.tuning());
        try {
          serverSocket.bind(new InetSocketAddress(bindAddress, spec.bindPort()));
        } catch (IOException ex) {
          Io.closeQuietly(serverSocket);
          throw new IOException(
              "Cannot bind forward on "
                  + bindAddress.getHostAddress()
                  + ":"
                  + spec.bindPort()
                  + " ("
                  + ex.getMessage()
                  + ")",
              ex);
        }
        listeners.add(new Listener(spec, serverSocket, target));
        LOG.info(
            "Forwarding {} (bound to {}:{})",
            spec.describe(),
            serverSocket.getInetAddress().getHostAddress(),
            serverSocket.getLocalPort());
      }
    } catch (IOException | RuntimeException ex) {
      for (Listener listener : listeners) {
        Io.closeQuietly(listener.serverSocket());
      }
      throw ex;
    }

    return new TcpForwarder(config, listeners, access, source);
  }

  private static InetAddress resolveTarget(ForwardSpec spec, RunConfig config) throws IOException {
    try {
      return AddressResolver.resolveDestination(
          spec.targetHost(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve forward target " + spec.targetHost() + " (" + ex.getMessage() + ")", ex);
    }
  }

  @Override
  public void start() throws IOException {
    List<Thread> acceptors = new ArrayList<>(listeners.size());
    for (Listener listener : listeners) {
      Thread acceptor =
          Thread.ofVirtual()
              .name("forward-accept-" + listener.spec().bindPort())
              .start(() -> acceptLoop(listener));
      acceptors.add(acceptor);
    }
    try {
      for (Thread acceptor : acceptors) {
        acceptor.join();
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void close() {
    closed = true;
    for (Listener listener : listeners) {
      Io.closeQuietly(listener.serverSocket());
    }
    for (Socket socket : activeSockets) {
      Io.closeQuietly(socket);
    }
    connections.shutdownNow();
  }

  @Override
  public int localPort() {
    if (closed || listeners.isEmpty()) {
      return -1;
    }
    return listeners.get(0).serverSocket().getLocalPort();
  }

  /** Bound local ports of every listener, in {@code --jn-forward} order. */
  public List<Integer> localPorts() {
    if (closed) {
      return List.of();
    }
    List<Integer> ports = new ArrayList<>(listeners.size());
    for (Listener listener : listeners) {
      ports.add(listener.serverSocket().getLocalPort());
    }
    return List.copyOf(ports);
  }

  @Override
  public boolean isRunning() {
    return !closed;
  }

  private void acceptLoop(Listener listener) {
    while (!closed) {
      Socket client;
      try {
        client = listener.serverSocket().accept();
      } catch (SocketException ex) {
        return;
      } catch (IOException ex) {
        if (!closed) {
          LOG.warn(
              "Accept failed on forward port {}: {}", listener.spec().bindPort(), ex.getMessage());
        }
        return;
      }
      if (closed) {
        Io.closeQuietly(client);
        return;
      }
      if (!access.allows(client.getInetAddress())) {
        LOG.warn(
            "Refused client {} on forward port {}",
            client.getInetAddress().getHostAddress(),
            listener.spec().bindPort());
        Io.closeQuietly(client);
        continue;
      }
      if (!acquirePermit()) {
        Io.closeQuietly(client);
        return;
      }
      activeSockets.add(client);
      try {
        connections.submit(() -> handle(listener, client));
      } catch (RuntimeException ex) {
        activeSockets.remove(client);
        Io.closeQuietly(client);
        permits.release();
        if (closed) {
          return;
        }
      }
    }
  }

  private void handle(Listener listener, Socket client) {
    Socket target = new Socket();
    String clientAddress = client.getInetAddress().getHostAddress();
    try {
      activeSockets.add(target);
      applyIdleTimeout(client);
      connectTarget(listener, target);
      applyIdleTimeout(target);
      LOG.info(
          "Forward {}:{} -> {}:{} from {}",
          listener.spec().bindPort(),
          listener.serverSocket().getLocalPort(),
          listener.spec().targetHost(),
          listener.spec().targetPort(),
          clientAddress);
      SocketPump.Result result = SocketPump.relay(client, target, connections, "forward");
      LOG.info(
          "Forward {} -> {}:{} closed for {} ({} bytes in, {} bytes out)",
          listener.spec().bindPort(),
          listener.spec().targetHost(),
          listener.spec().targetPort(),
          clientAddress,
          result.firstToSecond(),
          result.secondToFirst());
    } catch (IOException ex) {
      if (!closed) {
        LOG.warn(
            "Forward to {}:{} failed for {}: {}",
            listener.spec().targetHost(),
            listener.spec().targetPort(),
            clientAddress,
            ex.getMessage());
      }
      Io.closeQuietly(client);
      Io.closeQuietly(target);
    } finally {
      activeSockets.remove(client);
      activeSockets.remove(target);
      permits.release();
    }
  }

  private void connectTarget(Listener listener, Socket target) throws IOException {
    SocketTunings.apply(target, config.tuning());
    if (sourceAddress != null) {
      target.bind(new InetSocketAddress(sourceAddress, 0));
    }
    InetSocketAddress endpoint =
        new InetSocketAddress(listener.targetAddress(), listener.spec().targetPort());
    int timeout = config.timing().connectTimeoutMs();
    if (timeout > 0) {
      target.connect(endpoint, timeout);
    } else {
      target.connect(endpoint);
    }
  }

  private void applyIdleTimeout(Socket socket) throws IOException {
    int idle = config.timing().idleTimeoutMs();
    socket.setSoTimeout(idle > 0 ? idle : 0);
  }

  private boolean acquirePermit() {
    while (!closed) {
      try {
        if (permits.tryAcquire(PERMIT_POLL_MS, TimeUnit.MILLISECONDS)) {
          return true;
        }
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return false;
  }
}
