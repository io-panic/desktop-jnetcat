package com.ioleak.jnetcat.core.forward;

import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.SocketTunings;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * UDP port forwarding ({@code -u --jn-forward <local>=<host>:<port>}): each listener relays client
 * datagrams to its fixed target and back. One upstream socket (ephemeral port) is opened per client
 * address, bounded by {@code -m} (default 100); a session ends after the {@code -i} idle timeout
 * when set. {@code --allow/--deny}, {@code -s} and {@code -I/-O} behave like the other tools.
 * Nothing is written to stdout; relay events are logged on stderr.
 */
public final class UdpForwarder implements NetworkTool {

  private static final Log LOG = Log.of(UdpForwarder.class);
  private static final long PERMIT_POLL_MS = 200;
  private static final int MAX_PACKET_SIZE = 65535;

  private final RunConfig config;
  private final List<ListenerState> listeners = new ArrayList<>();
  private final AccessPolicyMatcher access;
  private final InetAddress sourceAddress;
  private final Semaphore permits;
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();

  private volatile boolean closed;

  private UdpForwarder(RunConfig config, AccessPolicyMatcher access, InetAddress sourceAddress) {
    this.config = config;
    this.access = access;
    this.sourceAddress = sourceAddress;
    this.permits = new Semaphore(config.maxConnections());
  }

  private static final class ListenerState {

    private final UdpForwarder owner;
    private final ForwardSpec spec;
    private final DatagramSocket socket;
    private final InetAddress targetAddress;
    private final Map<InetSocketAddress, UdpSession> sessions = new ConcurrentHashMap<>();

    private ListenerState(
        UdpForwarder owner, ForwardSpec spec, DatagramSocket socket, InetAddress targetAddress) {
      this.owner = owner;
      this.spec = spec;
      this.socket = socket;
      this.targetAddress = targetAddress;
    }

    private void run() {
      byte[] buffer = new byte[MAX_PACKET_SIZE];
      while (!owner.closed) {
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
          socket.receive(packet);
        } catch (IOException ex) {
          if (!owner.closed) {
            LOG.warn(
                "UDP forward receive failed on port {}: {}",
                socket.getLocalPort(),
                ex.getMessage());
          }
          break;
        }
        InetAddress clientAddress = packet.getAddress();
        if (!owner.access.allows(clientAddress)) {
          LOG.debug("Datagram from {} denied", clientAddress.getHostAddress());
          continue;
        }
        InetSocketAddress client = new InetSocketAddress(clientAddress, packet.getPort());
        UdpSession session = sessions.get(client);
        if (session == null) {
          session = openSession(client);
          if (session == null) {
            continue;
          }
        }
        byte[] payload =
            Arrays.copyOfRange(
                packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength());
        session.forwardToTarget(payload);
      }
      for (UdpSession session : new ArrayList<>(sessions.values())) {
        closeSession(session, false);
      }
    }

    private UdpSession openSession(InetSocketAddress client) {
      if (!owner.acquirePermit()) {
        return null;
      }
      DatagramSocket upstream = null;
      try {
        upstream = new DatagramSocket(null);
        SocketTunings.apply(upstream, owner.config.tuning());
        if (owner.sourceAddress != null) {
          upstream.bind(new InetSocketAddress(owner.sourceAddress, 0));
        }
      } catch (IOException ex) {
        Io.closeQuietly(upstream);
        owner.permits.release();
        LOG.warn("Cannot open UDP upstream socket for {}: {}", spec.describe(), ex.getMessage());
        return null;
      }
      UdpSession session = new UdpSession(this, client, upstream);
      sessions.put(client, session);
      LOG.info("Forward UDP {} from {}", spec.describe(), client);
      try {
        owner.connections.submit(() -> pumpReplies(session));
      } catch (RuntimeException ex) {
        closeSession(session, true);
        return null;
      }
      return session;
    }

    private void closeSession(UdpSession session, boolean log) {
      if (sessions.remove(session.client, session)) {
        Io.closeQuietly(session.upstream);
        owner.permits.release();
        if (log) {
          LOG.info(
              "Forward UDP {} -> {}:{} closed for {} ({} bytes in, {} bytes out)",
              spec.bindPort(),
              spec.targetHost(),
              spec.targetPort(),
              session.client,
              session.bytesClientToTarget,
              session.bytesTargetToClient);
        }
      }
    }

    private void pumpReplies(UdpSession session) {
      byte[] buffer = new byte[MAX_PACKET_SIZE];
      int idleMs = owner.config.timing().idleTimeoutMs();
      try {
        while (!owner.closed && !session.upstream.isClosed()) {
          if (idleMs > 0) {
            long elapsedMs = (System.nanoTime() - session.lastActivity) / 1_000_000L;
            long remaining = idleMs - elapsedMs;
            if (remaining <= 0) {
              LOG.debug("UDP forward session {} idle timeout", session.client);
              closeSession(session, true);
              return;
            }
            session.upstream.setSoTimeout((int) Math.max(1, remaining));
          }
          DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
          try {
            session.upstream.receive(reply);
          } catch (SocketTimeoutException ex) {
            continue;
          }
          session.lastActivity = System.nanoTime();
          byte[] payload =
              Arrays.copyOfRange(
                  reply.getData(), reply.getOffset(), reply.getOffset() + reply.getLength());
          session.bytesTargetToClient += payload.length;
          socket.send(
              new DatagramPacket(
                  payload, payload.length, session.client.getAddress(), session.client.getPort()));
        }
      } catch (IOException ex) {
        if (!owner.closed) {
          LOG.debug("UDP forward reply pump stopped: {}", ex.getMessage());
        }
      } finally {
        closeSession(session, owner.closed);
      }
    }
  }

  private static final class UdpSession {

    private final ListenerState listener;
    private final InetSocketAddress client;
    private final DatagramSocket upstream;
    private volatile long lastActivity = System.nanoTime();
    private long bytesClientToTarget;
    private long bytesTargetToClient;

    private UdpSession(ListenerState listener, InetSocketAddress client, DatagramSocket upstream) {
      this.listener = listener;
      this.client = client;
      this.upstream = upstream;
    }

    private void forwardToTarget(byte[] payload) {
      try {
        upstream.send(
            new DatagramPacket(
                payload, payload.length, listener.targetAddress, listener.spec.targetPort()));
        lastActivity = System.nanoTime();
        bytesClientToTarget += payload.length;
      } catch (IOException ex) {
        LOG.debug(
            "Cannot forward UDP datagram to {}:{}: {}",
            listener.spec.targetHost(),
            listener.spec.targetPort(),
            ex.getMessage());
      }
    }
  }

  public static UdpForwarder bind(RunConfig config) throws IOException {
    if (!config.isForward()) {
      throw new IllegalArgumentException("UdpForwarder requires a forward configuration");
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

    UdpForwarder forwarder = new UdpForwarder(config, access, source);
    try {
      for (ForwardSpec spec : config.forward().specs()) {
        InetAddress target;
        try {
          target =
              AddressResolver.resolveDestination(
                  spec.targetHost(), config.endpoint().family(), config.endpoint().resolveDns());
        } catch (UnknownHostException ex) {
          throw new IOException(
              "Cannot resolve forward target " + spec.targetHost() + " (" + ex.getMessage() + ")",
              ex);
        }
        String bindName = spec.bindHost() != null ? spec.bindHost() : config.endpoint().host();
        InetAddress bindAddress =
            AddressResolver.resolveLocal(
                bindName, config.endpoint().family(), config.endpoint().resolveDns());
        DatagramSocket socket = new DatagramSocket(null);
        try {
          SocketTunings.apply(socket, config.tuning());
          socket.bind(new InetSocketAddress(bindAddress, spec.bindPort()));
        } catch (IOException ex) {
          Io.closeQuietly(socket);
          throw new IOException(
              "Cannot bind UDP forward on "
                  + bindAddress.getHostAddress()
                  + ":"
                  + spec.bindPort()
                  + " ("
                  + ex.getMessage()
                  + ")",
              ex);
        }
        LOG.info(
            "Forwarding UDP {} (bound to {}:{})",
            spec.describe(),
            socket.getLocalAddress().getHostAddress(),
            socket.getLocalPort());
        forwarder.listeners.add(new ListenerState(forwarder, spec, socket, target));
      }
    } catch (IOException | RuntimeException ex) {
      forwarder.close();
      throw ex;
    }
    return forwarder;
  }

  @Override
  public void start() throws IOException {
    List<Thread> acceptors = new ArrayList<>(listeners.size());
    for (ListenerState listener : listeners) {
      acceptors.add(
          Thread.ofVirtual()
              .name("forward-udp-" + listener.socket.getLocalPort())
              .start(listener::run));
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
    for (ListenerState listener : listeners) {
      Io.closeQuietly(listener.socket);
      for (UdpSession session : new ArrayList<>(listener.sessions.values())) {
        Io.closeQuietly(session.upstream);
      }
    }
    connections.shutdownNow();
  }

  @Override
  public int localPort() {
    if (closed || listeners.isEmpty()) {
      return -1;
    }
    return listeners.get(0).socket.getLocalPort();
  }

  /** Bound local ports of every listener, in {@code --jn-forward} order. */
  public List<Integer> localPorts() {
    if (closed) {
      return List.of();
    }
    List<Integer> ports = new ArrayList<>(listeners.size());
    for (ListenerState listener : listeners) {
      ports.add(listener.socket.getLocalPort());
    }
    return List.copyOf(ports);
  }

  @Override
  public boolean isRunning() {
    return !closed;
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
