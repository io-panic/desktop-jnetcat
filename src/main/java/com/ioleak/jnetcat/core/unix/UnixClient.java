package com.ioleak.jnetcat.core.unix;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.transfer.DirectoryTransfer;
import com.ioleak.jnetcat.core.transfer.FileTransfer;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Unix domain socket client ({@code -U/--unixsock <path>}): stdin lines are sent to the socket,
 * received bytes go to the output sink, like the TCP client. No TLS, proxy, idle timeout (-i) or
 * {@code -e/-c} support.
 */
public final class UnixClient implements NetworkTool {

  private static final Log LOG = Log.of(UnixClient.class);
  private static final int BUFFER_SIZE = 8192;

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private final Object sendLock = new Object();
  private final CountDownLatch stdinEof = new CountDownLatch(1);

  private volatile SocketChannel channel;
  private volatile InputStream input;
  private volatile OutputStream output;
  private volatile boolean closed;
  private volatile boolean connected;
  private Thread stdinPump;

  private UnixClient(RunConfig config, OutputSink sink, InputStream stdin) {
    this.config = config;
    this.sink = sink;
    this.stdin = stdin;
  }

  public static UnixClient open(RunConfig config, OutputSink sink) {
    return open(config, sink, System.in);
  }

  public static UnixClient open(RunConfig config, OutputSink sink, InputStream stdin) {
    if (config.mode() != Mode.CLIENT || !config.endpoint().unix()) {
      throw new IllegalArgumentException("UnixClient requires a Unix socket client configuration");
    }
    return new UnixClient(config, sink, stdin);
  }

  @Override
  public void start() throws IOException {
    if (closed) {
      return;
    }
    String path = config.endpoint().host();
    SocketChannel opened;
    try {
      opened = SocketChannel.open(StandardProtocolFamily.UNIX);
    } catch (UnsupportedOperationException ex) {
      throw new IOException("Unix domain sockets are not supported on this platform", ex);
    }
    try {
      opened.connect(UnixDomainSocketAddress.of(path));
    } catch (IOException | RuntimeException ex) {
      Io.closeQuietly(opened);
      throw new IOException(
          "Cannot connect to Unix socket " + path + " (" + ex.getMessage() + ")", ex);
    }
    channel = opened;
    input = Channels.newInputStream(opened);
    output = Channels.newOutputStream(opened);
    connected = true;
    LOG.info("Connected to Unix socket {}", path);

    try {
      if (config.transfer().isSend()) {
        sendFile();
        return;
      }
      if (config.transfer().isSendDir()) {
        sendDir();
        return;
      }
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

  private void sendFile() throws IOException {
    Path file = config.transfer().sendFile();
    Compression compression = config.transfer().compression();
    FileTransfer.Result result = FileTransfer.send(output, file, compression);
    shutdownOutput();
    LOG.info(
        "Sent {} bytes from {} ({}sha256 {})",
        result.bytes(),
        file,
        compression.logMarker(),
        result.sha256());
    drainResponse();
  }

  private void sendDir() throws IOException {
    Compression compression = config.transfer().compression();
    DirectoryTransfer.Result result =
        DirectoryTransfer.send(output, config.transfer().sendDirs(), compression);
    shutdownOutput();
    LOG.info(
        "Sent {} bytes from {} ({}, {} files, {} dirs, {} skipped, sha256 {})",
        result.bytes(),
        config.transfer().sendDirs(),
        DirectoryTransfer.archiveLabel(result.gzip()),
        result.files(),
        result.dirs(),
        result.skipped(),
        result.sha256());
    drainResponse();
  }

  private void drainResponse() {
    byte[] buffer = new byte[BUFFER_SIZE];
    try {
      while (!closed && input.read(buffer) != -1) {
        // wait for the peer to close the connection
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("Response drain stopped: {}", ex.getMessage());
      }
    }
  }

  private void shutdownOutput() {
    try {
      SocketChannel current = channel;
      if (current != null) {
        current.shutdownOutput();
      }
    } catch (IOException ex) {
      LOG.debug("Cannot half-close Unix socket: {}", ex.getMessage());
    }
  }

  private void readLoop() {
    byte[] buffer = new byte[BUFFER_SIZE];
    Integer limit = config.io().receiveLimit();
    long received = 0;
    try {
      int read;
      while (!closed && (read = input.read(buffer)) != -1) {
        int toDeliver = read;
        boolean limitReached = false;
        if (limit != null) {
          long remaining = limit - received;
          if (remaining <= 0) {
            limitReached = true;
            toDeliver = 0;
          } else if (read >= remaining) {
            toDeliver = (int) remaining;
            limitReached = true;
          }
        }
        if (toDeliver > 0) {
          sink.onData(Direction.IN, buffer, 0, toDeliver);
          received += toDeliver;
        }
        if (limitReached) {
          LOG.info("Receive limit ({} bytes) reached, closing connection", limit);
          break;
        }
        pause(config.timing().delay());
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.warn("Read error on Unix socket: {}", ex.getMessage());
      }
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
        sendLine(line);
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
    if (config.io().shutdownOnEof()) {
      LOG.debug("End of stdin, half-closing Unix socket output");
      shutdownOutput();
    }
    Duration quitAfterEof = config.io().quitAfterEof();
    if (quitAfterEof != null) {
      LOG.debug("End of stdin, quitting in {} ms", quitAfterEof.toMillis());
      pause(quitAfterEof);
      close();
    } else if (!config.io().readSocket()) {
      close();
    }
  }

  private void sendLine(String line) throws IOException {
    pause(config.timing().delay());
    String ending = config.io().crlf() ? "\r\n" : "\n";
    byte[] payload = (line + ending).getBytes(StandardCharsets.UTF_8);
    synchronized (sendLock) {
      output.write(payload);
      output.flush();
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
      TimeUnit.MILLISECONDS.sleep(duration.toMillis());
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(channel);
    stdinEof.countDown();
    Thread pump = stdinPump;
    if (pump != null) {
      pump.interrupt();
    }
  }

  @Override
  public int localPort() {
    return -1;
  }

  @Override
  public boolean isRunning() {
    SocketChannel current = channel;
    return connected && !closed && current != null && current.isOpen();
  }
}
