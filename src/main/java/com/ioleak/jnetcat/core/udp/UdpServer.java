package com.ioleak.jnetcat.core.udp;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.DatagramHandler;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import com.ioleak.jnetcat.util.SocketTunings;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;

/**
 * UDP server: one datagram = one message. The reply (if any) is sent back to the sender address.
 * Stdin lines are sent to the last peer a datagram was received from.
 */
public final class UdpServer implements NetworkTool {

  private static final Log LOG = Log.of(UdpServer.class);
  private static final int MAX_PACKET_SIZE = 65507;

  private final RunConfig config;
  private final OutputSink sink;
  private final DatagramHandler handler;
  private final DatagramSocket socket;
  private final InputStream stdin;
  private final AccessPolicyMatcher access;
  private final Object sendLock = new Object();

  private volatile InetSocketAddress lastPeer;
  private volatile boolean closed;
  private Thread stdinPump;
  private boolean stdinPumpStarted;

  private UdpServer(
      RunConfig config,
      OutputSink sink,
      DatagramHandler handler,
      DatagramSocket socket,
      InputStream stdin,
      AccessPolicyMatcher access) {
    this.config = config;
    this.sink = sink;
    this.handler = handler;
    this.socket = socket;
    this.stdin = stdin;
    this.access = access;
  }

  public static UdpServer bind(RunConfig config, OutputSink sink) throws IOException {
    return bind(config, sink, System.in);
  }

  public static UdpServer bind(RunConfig config, OutputSink sink, InputStream stdin)
      throws IOException {
    if (!config.isServer()) {
      throw new IllegalArgumentException("UdpServer requires a server configuration");
    }

    DatagramHandler handler = Handlers.datagramHandler(config);
    AccessPolicyMatcher access =
        AccessPolicyMatcher.compile(config.io().access(), config.endpoint().resolveDns());

    InetAddress bindAddress;
    try {
      bindAddress =
          AddressResolver.resolveLocal(
              config.endpoint().host(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve bind address '"
              + config.endpoint().host()
              + "' ("
              + ex.getMessage()
              + ")",
          ex);
    }

    DatagramSocket socket = new DatagramSocket(null);
    try {
      SocketTunings.apply(socket, config.tuning());
      socket.bind(new InetSocketAddress(bindAddress, config.port()));
      int idleMs = config.timing().idleTimeoutMs();
      if (idleMs > 0) {
        socket.setSoTimeout(idleMs);
      }
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException(
          "Cannot bind UDP server on "
              + bindAddress.getHostAddress()
              + ":"
              + config.port()
              + " ("
              + ex.getMessage()
              + ")",
          ex);
    }

    return new UdpServer(config, sink, handler, socket, stdin, access);
  }

  @Override
  public void start() throws IOException {
    byte[] buffer = new byte[MAX_PACKET_SIZE];

    try {
      LOG.info(
          "UDP server listening on {}:{} ({})",
          config.endpoint().host(),
          localPort(),
          config.handler().kind());

      while (!closed) {
        DatagramPacket request = new DatagramPacket(buffer, buffer.length);

        try {
          socket.receive(request);
        } catch (SocketTimeoutException ex) {
          LOG.info(
              "Idle timeout ({} ms) reached, closing UDP server", config.timing().idleTimeoutMs());
          break;
        } catch (SocketException ex) {
          if (closed) {
            break;
          }
          throw ex;
        }

        if (!access.allows(request.getAddress())) {
          LOG.debug("Datagram from {} denied", request.getAddress().getHostAddress());
          continue;
        }

        lastPeer = new InetSocketAddress(request.getAddress(), request.getPort());
        startStdinPumpOnce();

        LOG.debug(
            "Datagram from {}:{} ({} bytes)",
            request.getAddress().getHostAddress(),
            request.getPort(),
            request.getLength());

        sink.onData(Direction.IN, request.getData(), request.getOffset(), request.getLength());

        byte[] datagram =
            Arrays.copyOfRange(
                request.getData(), request.getOffset(), request.getOffset() + request.getLength());
        byte[] reply = handler.onData(datagram);

        if (reply != null && reply.length > 0) {
          send(reply, request.getAddress(), request.getPort());
          sink.onData(Direction.OUT, reply, 0, reply.length);
        }
      }
    } finally {
      close();
      LOG.info("UDP server stopped");
    }
  }

  private void send(byte[] data, InetAddress address, int port) throws IOException {
    synchronized (sendLock) {
      socket.send(new DatagramPacket(data, data.length, address, port));
    }
  }

  private synchronized void startStdinPumpOnce() {
    if (stdinPumpStarted || !config.io().readStdin()) {
      return;
    }
    stdinPumpStarted = true;
    stdinPump = new Thread(this::pumpStdin, "stdin-pump");
    stdinPump.setDaemon(true);
    stdinPump.start();
  }

  private void pumpStdin() {
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8));

    try {
      String line;
      while (!closed && (line = reader.readLine()) != null) {
        String ending = config.io().crlf() ? "\r\n" : "\n";
        byte[] payload = (line + ending).getBytes(StandardCharsets.UTF_8);
        pause(config.timing().delay());

        InetSocketAddress peer = lastPeer;
        if (peer == null) {
          LOG.debug("No peer yet, stdin line dropped");
          continue;
        }
        try {
          send(payload, peer.getAddress(), peer.getPort());
          sink.onData(Direction.OUT, payload, 0, payload.length);
        } catch (IOException ex) {
          LOG.debug("Cannot send stdin datagram: {}", ex.getMessage());
        }
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("stdin read stopped: {}", ex.getMessage());
      }
    }

    Duration quitAfterEof = config.io().quitAfterEof();
    if (!closed && quitAfterEof != null) {
      LOG.debug("End of stdin, quitting UDP server in {} ms", quitAfterEof.toMillis());
      pause(quitAfterEof);
      close();
    }
  }

  private static void pause(Duration duration) {
    if (duration == null || duration.isZero() || duration.isNegative()) {
      return;
    }
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(socket);

    Thread pump = stdinPump;
    if (pump != null) {
      pump.interrupt();
    }
  }

  @Override
  public int localPort() {
    return closed ? -1 : socket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !socket.isClosed();
  }
}
