package com.ioleak.jnetcat.core.unix;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.core.handler.SocketHandler;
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
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Unix domain socket server ({@code -lU <path>}): accepts connections on the socket path, runs the
 * configured handler ({@code basic}, {@code echo}, {@code shell}) and forwards stdin lines to the
 * connected clients. With {@code -k} several clients are served concurrently (bounded by {@code
 * -m}). The socket file is removed when the server stops. No TLS, {@code -e/-c}, {@code http}
 * handler, idle timeout (-i) or access policy support.
 */
public final class UnixServer implements NetworkTool {

  private static final Log LOG = Log.of(UnixServer.class);
  private static final int BUFFER_SIZE = 8192;
  private static final long PERMIT_POLL_MS = 200;

  private static final class ClientConnection {

    private final SocketChannel channel;
    private final OutputStream output;

    private ClientConnection(SocketChannel channel, OutputStream output) {
      this.channel = channel;
      this.output = output;
    }
  }

  private final RunConfig config;
  private final OutputSink sink;
  private final ServerSocketChannel serverChannel;
  private final Path socketPath;
  private final InputStream stdin;
  private final Set<ClientConnection> clients = ConcurrentHashMap.newKeySet();
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore permits;
  private final Object receiveLock = new Object();

  private volatile boolean closed;
  private Thread stdinPump;
  private boolean stdinPumpStarted;

  private UnixServer(
      RunConfig config,
      OutputSink sink,
      ServerSocketChannel serverChannel,
      Path socketPath,
      InputStream stdin) {
    this.config = config;
    this.sink = sink;
    this.serverChannel = serverChannel;
    this.socketPath = socketPath;
    this.stdin = stdin;
    this.permits = new Semaphore(config.maxConnections());
  }

  public static UnixServer bind(RunConfig config, OutputSink sink) throws IOException {
    return bind(config, sink, System.in);
  }

  public static UnixServer bind(RunConfig config, OutputSink sink, InputStream stdin)
      throws IOException {
    if (!config.isServer() || !config.endpoint().unix()) {
      throw new IllegalArgumentException("UnixServer requires a Unix socket server configuration");
    }
    if (!config.handler().hasExec()) {
      Handlers.socketHandler(config);
    }
    Path path = Path.of(config.endpoint().host());
    ServerSocketChannel channel;
    try {
      channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
    } catch (UnsupportedOperationException ex) {
      throw new IOException("Unix domain sockets are not supported on this platform", ex);
    }
    try {
      channel.bind(UnixDomainSocketAddress.of(path));
    } catch (IOException | RuntimeException ex) {
      Io.closeQuietly(channel);
      throw new IOException("Cannot bind Unix socket " + path + " (" + ex.getMessage() + ")", ex);
    }
    LOG.info("Unix socket server listening on {}", path);
    return new UnixServer(config, sink, channel, path, stdin);
  }

  @Override
  public void start() throws IOException {
    try {
      while (!closed) {
        SocketChannel client;
        try {
          client = serverChannel.accept();
        } catch (IOException ex) {
          if (closed) {
            break;
          }
          LOG.warn("Unix socket accept failed: {}", ex.getMessage());
          continue;
        }
        if (!acquirePermit()) {
          Io.closeQuietly(client);
          break;
        }
        ClientConnection connection =
            new ClientConnection(client, Channels.newOutputStream(client));
        clients.add(connection);
        startStdinPumpOnce();
        LOG.info("Connection on Unix socket {} (active: {})", socketPath, clients.size());
        if (config.io().keepListening()) {
          connections.submit(() -> handle(connection));
        } else {
          handle(connection);
          break;
        }
      }
    } finally {
      close();
      LOG.info("Unix socket server stopped");
    }
  }

  private boolean acquirePermit() {
    try {
      while (!closed) {
        if (permits.tryAcquire(PERMIT_POLL_MS, TimeUnit.MILLISECONDS)) {
          if (closed) {
            permits.release();
            return false;
          }
          return true;
        }
      }
      return false;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private void handle(ClientConnection connection) {
    SocketChannel channel = connection.channel;
    try {
      if (closed) {
        return;
      }
      InputStream in = Channels.newInputStream(channel);
      if (config.transfer().isReceive()) {
        synchronized (receiveLock) {
          Path file = config.transfer().receiveFile();
          Compression compression = config.transfer().compression();
          FileTransfer.Result result = FileTransfer.receive(in, file, compression);
          LOG.info(
              "Received {} bytes into {} ({}sha256 {})",
              result.bytes(),
              file,
              compression.logMarker(),
              result.sha256());
        }
      } else if (config.transfer().isReceiveDir()) {
        synchronized (receiveLock) {
          Path destination = config.transfer().receiveDir();
          DirectoryTransfer.Result result =
              DirectoryTransfer.receive(in, destination, config.transfer().compression());
          LOG.info(
              "Received {} bytes into {} ({}, {} files, {} dirs, sha256 {})",
              result.bytes(),
              destination,
              DirectoryTransfer.archiveLabel(result.gzip()),
              result.files(),
              result.dirs(),
              result.sha256());
        }
      } else if (config.io().readSocket()) {
        serve(connection, in);
      } else {
        byte[] buffer = new byte[BUFFER_SIZE];
        while (!closed && in.read(buffer) != -1) {
          // --send-only in listen mode: received data is discarded
        }
      }
    } catch (IOException ex) {
      if (closed) {
        LOG.debug("Connection closed while stopping: {}", ex.getMessage());
      } else {
        LOG.warn("Connection error on Unix socket: {}", ex.getMessage());
      }
    } finally {
      clients.remove(connection);
      Io.closeQuietly(channel);
      permits.release();
      LOG.info("Connection closed (Unix socket)");
    }
  }

  private void serve(ClientConnection connection, InputStream in) throws IOException {
    SocketHandler handler = Handlers.socketHandler(config);
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    while (!closed && (read = in.read(buffer)) != -1) {
      sink.onData(Direction.IN, buffer, 0, read);
      sendReply(connection, handler.onData(buffer, read));
    }
    if (!closed) {
      sendReply(connection, handler.onEndOfStream());
    }
  }

  private static void writeToClient(ClientConnection connection, byte[] data) throws IOException {
    synchronized (connection.output) {
      connection.output.write(data);
      connection.output.flush();
    }
  }

  private void sendReply(ClientConnection connection, byte[] reply) throws IOException {
    if (reply != null && reply.length > 0) {
      writeToClient(connection, reply);
      sink.onData(Direction.OUT, reply, 0, reply.length);
    }
  }

  private synchronized void startStdinPumpOnce() {
    if (stdinPumpStarted
        || !config.io().readStdin()
        || config.handler().hasExec()
        || config.transfer().isActive()) {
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
        broadcast(payload);
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("stdin read stopped: {}", ex.getMessage());
      }
    }
    if (!closed) {
      handleStdinEof();
    }
  }

  private void broadcast(byte[] payload) {
    List<ClientConnection> snapshot = new ArrayList<>(clients);
    if (snapshot.isEmpty()) {
      LOG.debug("No client connected, stdin line dropped");
      return;
    }
    for (ClientConnection connection : snapshot) {
      try {
        writeToClient(connection, payload);
      } catch (IOException ex) {
        LOG.debug("Cannot write to Unix socket client: {}", ex.getMessage());
      }
    }
    sink.onData(Direction.OUT, payload, 0, payload.length);
  }

  private void handleStdinEof() {
    if (config.io().shutdownOnEof()) {
      for (ClientConnection connection : new ArrayList<>(clients)) {
        try {
          connection.channel.shutdownOutput();
        } catch (IOException ex) {
          LOG.debug("Cannot half-close Unix socket client: {}", ex.getMessage());
        }
      }
    }
    Duration quitAfterEof = config.io().quitAfterEof();
    if (quitAfterEof != null) {
      LOG.debug("End of stdin, quitting Unix socket server in {} ms", quitAfterEof.toMillis());
      pause(quitAfterEof);
      close();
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
    Io.closeQuietly(serverChannel);
    for (ClientConnection connection : new ArrayList<>(clients)) {
      Io.closeQuietly(connection.channel);
    }
    clients.clear();
    connections.shutdownNow();
    Thread pump = stdinPump;
    if (pump != null) {
      pump.interrupt();
    }
    try {
      Files.deleteIfExists(socketPath);
    } catch (IOException ex) {
      LOG.debug("Cannot remove Unix socket {}: {}", socketPath, ex.getMessage());
    }
  }

  @Override
  public int localPort() {
    return -1;
  }

  @Override
  public boolean isRunning() {
    return !closed && serverChannel.isOpen();
  }
}
