package com.ioleak.jnetcat.core.udp;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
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
import java.util.concurrent.CountDownLatch;

/**
 * UDP client on an ephemeral (or {@code -p}/{@code -s}) local port. UDP having no connection end,
 * {@link #start()} returns when the socket is closed, on {@code -q} after stdin EOF, or when the
 * idle timeout expires.
 */
public final class UdpClient implements NetworkTool {

  private static final Log LOG = Log.of(UdpClient.class);
  private static final int BUFFER_SIZE = 65507;

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private final DatagramSocket socket;
  private final InetSocketAddress target;
  private final Object sendLock = new Object();
  private final CountDownLatch stdinEof = new CountDownLatch(1);

  private volatile boolean closed;
  private Thread stdinPump;

  private UdpClient(
      RunConfig config,
      OutputSink sink,
      InputStream stdin,
      DatagramSocket socket,
      InetSocketAddress target) {
    this.config = config;
    this.sink = sink;
    this.stdin = stdin;
    this.socket = socket;
    this.target = target;
  }

  public static UdpClient open(RunConfig config, OutputSink sink) throws IOException {
    return open(config, sink, System.in);
  }

  public static UdpClient open(RunConfig config, OutputSink sink, InputStream stdin)
      throws IOException {
    if (config.isServer() || config.isScan()) {
      throw new IllegalArgumentException("UdpClient requires a client configuration");
    }

    InetAddress destination;
    try {
      destination =
          AddressResolver.resolveDestination(
              config.endpoint().host(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve host " + config.endpoint().host() + " (" + ex.getMessage() + ")", ex);
    }

    DatagramSocket socket = new DatagramSocket(null);
    try {
      SocketTunings.apply(socket, config.tuning());
      String sourceAddress = config.io().sourceAddress();
      InetAddress local =
          sourceAddress != null
              ? AddressResolver.resolveLocal(
                  sourceAddress, config.endpoint().family(), config.endpoint().resolveDns())
              : AddressResolver.wildcard(config.endpoint().family());
      Integer sourcePort = config.io().sourcePort();
      socket.bind(new InetSocketAddress(local, sourcePort == null ? 0 : sourcePort));
      socket.setSoTimeout(config.timing().idleTimeoutMs());
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException("Cannot open UDP socket (" + ex.getMessage() + ")", ex);
    }

    return new UdpClient(
        config, sink, stdin, socket, new InetSocketAddress(destination, config.port()));
  }

  @Override
  public void start() throws IOException {
    if (closed) {
      return;
    }

    LOG.info(
        "UDP client sending to {}:{} (local port {})",
        config.endpoint().host(),
        config.port(),
        socket.getLocalPort());

    try {
      if (config.io().readStdin()) {
        startStdinPump();
      }
      if (!config.io().readSocket()) {
        awaitStdinEof();
        return;
      }
      readLoop();
    } finally {
      close();
    }
  }

  private void readLoop() {
    byte[] buffer = new byte[BUFFER_SIZE];

    while (!closed) {
      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);

      try {
        socket.receive(packet);
      } catch (SocketTimeoutException ex) {
        LOG.info(
            "Idle timeout ({} ms) reached, closing UDP client", config.timing().idleTimeoutMs());
        return;
      } catch (SocketException ex) {
        if (!closed) {
          LOG.warn("UDP socket error: {}", ex.getMessage());
        }
        return;
      } catch (IOException ex) {
        if (!closed) {
          LOG.warn("UDP receive error: {}", ex.getMessage());
        }
        return;
      }

      sink.onData(Direction.IN, packet.getData(), packet.getOffset(), packet.getLength());
      pause(config.timing().delay());
    }
  }

  private void startStdinPump() {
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
        try {
          sendLine(line);
        } catch (IOException ex) {
          if (!closed) {
            LOG.warn("Cannot send UDP datagram ({} bytes): {}", line.length(), ex.getMessage());
          }
        }
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("stdin read stopped: {}", ex.getMessage());
      }
    }

    if (!closed) {
      handleEof();
    }
    stdinEof.countDown();
  }

  private void handleEof() {
    Duration quitAfterEof = config.io().quitAfterEof();
    if (quitAfterEof != null) {
      LOG.debug("End of stdin, quitting in {} ms", quitAfterEof.toMillis());
      pause(quitAfterEof);
      close();
    } else if (!config.io().readSocket()) {
      close();
    } else {
      LOG.debug("End of stdin: UDP has no connection end, still waiting for datagrams");
    }
  }

  private void sendLine(String line) throws IOException {
    pause(config.timing().delay());
    String ending = config.io().crlf() ? "\r\n" : "\n";
    byte[] payload = (line + ending).getBytes(StandardCharsets.UTF_8);

    synchronized (sendLock) {
      socket.send(new DatagramPacket(payload, payload.length, target));
    }

    sink.onData(Direction.OUT, payload, 0, payload.length);
  }

  private void awaitStdinEof() {
    try {
      stdinEof.await();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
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
    stdinEof.countDown();

    Thread pump = stdinPump;
    if (pump != null) {
      pump.interrupt();
    }
  }

  @Override
  public int localPort() {
    return socket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !socket.isClosed();
  }
}
