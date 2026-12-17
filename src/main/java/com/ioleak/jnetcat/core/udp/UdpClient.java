package com.ioleak.jnetcat.core.udp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.Io;

/**
 * UDP client on an ephemeral local port. UDP having no connection end, {@link #start()} returns
 * when the socket is closed or when the idle timeout expires.
 */
public final class UdpClient implements NetworkTool {

  private static final Logger LOG = LogManager.getLogger(UdpClient.class);
  private static final int BUFFER_SIZE = 65507;

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private final DatagramSocket socket;
  private final InetSocketAddress target;
  private final Object sendLock = new Object();

  private volatile boolean closed;
  private Thread stdinPump;

  private UdpClient(RunConfig config, OutputSink sink, InputStream stdin, DatagramSocket socket,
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

  public static UdpClient open(RunConfig config, OutputSink sink, InputStream stdin) throws IOException {
    if (config.isServer()) {
      throw new IllegalArgumentException("UdpClient requires a client configuration");
    }

    InetSocketAddress target = new InetSocketAddress(config.host(), config.port());
    if (target.isUnresolved()) {
      throw new IOException("Cannot resolve host " + config.host());
    }

    DatagramSocket socket = new DatagramSocket();
    try {
      socket.setSoTimeout(config.soTimeoutMs());
    } catch (SocketException ex) {
      Io.closeQuietly(socket);
      throw new IOException("Cannot configure UDP socket (" + ex.getMessage() + ")", ex);
    }

    return new UdpClient(config, sink, stdin, socket, target);
  }

  @Override
  public void start() throws IOException {
    if (closed) {
      return;
    }

    LOG.info("UDP client sending to {}:{} (local port {})", config.host(), config.port(), socket.getLocalPort());

    try {
      if (config.interactive()) {
        startStdinPump();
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
        LOG.info("Idle timeout ({} ms) reached, closing UDP client", config.soTimeoutMs());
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
    }
  }

  private void startStdinPump() {
    stdinPump = new Thread(() -> {
      BufferedReader reader = new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8));

      try {
        String line;
        while (!closed && (line = reader.readLine()) != null) {
          sendLine(line);
        }

        if (!closed) {
          LOG.debug("End of stdin: UDP has no connection end, still waiting for datagrams");
        }
      } catch (IOException ex) {
        if (!closed) {
          LOG.debug("stdin read stopped: {}", ex.getMessage());
        }
      }
    }, "stdin-pump");

    stdinPump.setDaemon(true);
    stdinPump.start();
  }

  private void sendLine(String line) throws IOException {
    byte[] payload = (line + "\n").getBytes(StandardCharsets.UTF_8);

    synchronized (sendLock) {
      socket.send(new DatagramPacket(payload, payload.length, target));
    }

    sink.onData(Direction.OUT, payload, 0, payload.length);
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
    return socket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !socket.isClosed();
  }
}
