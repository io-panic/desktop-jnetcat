package com.ioleak.jnetcat.core.tcp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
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
 * TCP client. In interactive mode, lines read from stdin are sent to the server;
 * closing stdin half-closes the connection so the server can finish its reply.
 * With {@code soTimeoutMs} &gt; 0, the connect and every read are bounded by that timeout
 * (an idle connection is closed when the timeout expires).
 */
public final class TcpClient implements NetworkTool {

  private static final Logger LOG = LogManager.getLogger(TcpClient.class);
  private static final int BUFFER_SIZE = 8192;
  private static final int DEFAULT_CONNECT_TIMEOUT_MS = 10_000;

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private final Socket socket = new Socket();
  private final Object sendLock = new Object();

  private volatile boolean closed;
  private volatile boolean connected;
  private Thread stdinPump;

  public TcpClient(RunConfig config, OutputSink sink) {
    this(config, sink, System.in);
  }

  public TcpClient(RunConfig config, OutputSink sink, InputStream stdin) {
    if (config.isServer()) {
      throw new IllegalArgumentException("TcpClient requires a client configuration");
    }

    this.config = config;
    this.sink = sink;
    this.stdin = stdin;
  }

  @Override
  public void start() throws IOException {
    if (closed) {
      return;
    }

    int connectTimeoutMs = config.soTimeoutMs() > 0 ? config.soTimeoutMs() : DEFAULT_CONNECT_TIMEOUT_MS;

    try {
      socket.setSoTimeout(config.soTimeoutMs());
      socket.connect(new InetSocketAddress(config.host(), config.port()), connectTimeoutMs);
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException("Cannot connect to " + config.host() + ":" + config.port()
              + " (" + ex.getMessage() + ")", ex);
    }

    connected = true;
    LOG.info("Connected to {}:{} (local port {})", config.host(), config.port(), socket.getLocalPort());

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

    try {
      int read;
      while (!closed && (read = socket.getInputStream().read(buffer)) != -1) {
        sink.onData(Direction.IN, buffer, 0, read);
      }
    } catch (SocketTimeoutException ex) {
      LOG.info("Idle timeout ({} ms) reached, closing connection", config.soTimeoutMs());
    } catch (SocketException ex) {
      if (!closed) {
        LOG.warn("Connection lost: {}", ex.getMessage());
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.warn("Read error: {}", ex.getMessage());
      }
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
          LOG.debug("End of stdin, half-closing connection output");
          socket.shutdownOutput();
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
      socket.getOutputStream().write(payload);
      socket.getOutputStream().flush();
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
    return connected && !closed && !socket.isClosed();
  }
}
