package com.ioleak.jnetcat.core.tcp;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.AccessPolicyMatcher;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.core.handler.SocketHandler;
import com.ioleak.jnetcat.core.process.ProcessBridge;
import com.ioleak.jnetcat.core.tls.TlsContexts;
import com.ioleak.jnetcat.core.tls.TlsInfo;
import com.ioleak.jnetcat.core.transfer.DirectoryTransfer;
import com.ioleak.jnetcat.core.transfer.FileTransfer;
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
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLSocket;

/**
 * TCP server. Without {@code keepOpen} it handles one connection then stops. With {@code keepOpen}
 * it accepts several connections concurrently (virtual threads), limited by {@code maxConnections}.
 * Stdin lines are sent to the connected clients (all of them with {@code keepOpen}).
 */
public final class TcpServer implements NetworkTool {

  private static final Log LOG = Log.of(TcpServer.class);
  private static final int BUFFER_SIZE = 8192;
  private static final long PERMIT_POLL_MS = 200;

  private final RunConfig config;
  private final OutputSink sink;
  private final ServerSocket serverSocket;
  private final InputStream stdin;
  private final AccessPolicyMatcher access;
  private final Set<ClientConnection> clients = ConcurrentHashMap.newKeySet();
  private final ExecutorService connections = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore permits;
  private final Object receiveLock = new Object();

  private volatile boolean closed;
  private Thread stdinPump;
  private boolean stdinPumpStarted;

  private static final class ClientConnection {

    private final Socket socket;
    private final Object sendLock = new Object();

    private ClientConnection(Socket socket) {
      this.socket = socket;
    }
  }

  private TcpServer(
      RunConfig config,
      OutputSink sink,
      ServerSocket serverSocket,
      InputStream stdin,
      AccessPolicyMatcher access) {
    this.config = config;
    this.sink = sink;
    this.serverSocket = serverSocket;
    this.stdin = stdin;
    this.access = access;
    this.permits = new Semaphore(config.maxConnections());
  }

  public static TcpServer bind(RunConfig config, OutputSink sink) throws IOException {
    return bind(config, sink, System.in);
  }

  public static TcpServer bind(RunConfig config, OutputSink sink, InputStream stdin)
      throws IOException {
    if (!config.isServer()) {
      throw new IllegalArgumentException("TcpServer requires a server configuration");
    }

    if (!config.handler().hasExec()) {
      // Validate the handler kind for TCP at bind time; a fresh handler is created per connection.
      Handlers.socketHandler(config);
    }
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

    ServerSocket serverSocket = createServerSocket(config);
    try {
      SocketTunings.apply(serverSocket, config.tuning());
      serverSocket.bind(new InetSocketAddress(bindAddress, config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(serverSocket);
      throw new IOException(
          "Cannot bind TCP server on "
              + bindAddress.getHostAddress()
              + ":"
              + config.port()
              + " ("
              + ex.getMessage()
              + ")",
          ex);
    }

    return new TcpServer(config, sink, serverSocket, stdin, access);
  }

  private static ServerSocket createServerSocket(RunConfig config) throws IOException {
    ServerSocket socket = TlsContexts.createServerSocket(config.tls());
    if (config.tls().enabled()) {
      LOG.info("TLS enabled");
    }
    return socket;
  }

  @Override
  public void start() throws IOException {
    try {
      LOG.info(
          "TCP server listening on {}:{} ({}, max {})",
          serverSocket.getInetAddress().getHostAddress(),
          localPort(),
          config.handler().kind(),
          config.maxConnections());

      while (!closed) {
        Socket client = accept();
        if (client == null) {
          break;
        }

        if (!access.allows(client.getInetAddress())) {
          LOG.info("Connection from {} denied", client.getRemoteSocketAddress());
          Io.closeQuietly(client);
          continue;
        }

        if (!acquirePermit()) {
          Io.closeQuietly(client);
          break;
        }

        try {
          SocketTunings.apply(client, config.tuning());
        } catch (SocketException ex) {
          LOG.warn("Cannot apply socket tuning: {}", ex.getMessage());
        }

        ClientConnection connection = new ClientConnection(client);
        clients.add(connection);
        startStdinPumpOnce();
        LOG.info(
            "Connection from {} (active: {})", client.getRemoteSocketAddress(), clients.size());

        if (config.io().keepListening()) {
          connections.submit(() -> handle(connection));
        } else {
          handle(connection);
          break;
        }
      }
    } finally {
      close();
      LOG.info("TCP server stopped");
    }
  }

  private Socket accept() throws IOException {
    try {
      return serverSocket.accept();
    } catch (SocketException ex) {
      if (closed) {
        return null;
      }
      throw ex;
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
    Socket client = Objects.requireNonNull(connection.socket, "socket");
    String peer = String.valueOf(client.getRemoteSocketAddress());
    try (Socket socket = client) {
      if (closed) {
        return;
      }
      if (socket instanceof SSLSocket sslSocket) {
        try {
          sslSocket.startHandshake();
        } catch (IOException ex) {
          LOG.warn("TLS handshake failed with {}: {}", peer, ex.getMessage());
          return;
        }
        if (config.tls().info()) {
          TlsInfo.log(LOG, sslSocket);
        }
      }
      int idleMs = config.timing().idleTimeoutMs();
      if (idleMs > 0) {
        socket.setSoTimeout(idleMs);
      }
      if (config.transfer().isReceive()) {
        synchronized (receiveLock) {
          receiveFile(socket);
        }
      } else if (config.transfer().isReceiveDir()) {
        synchronized (receiveLock) {
          receiveDir(socket);
        }
      } else if (config.handler().hasExec()) {
        ProcessBridge.run(socket, config, sink);
      } else if (config.io().readSocket()) {
        serve(connection);
      } else {
        drain(socket);
      }
    } catch (IOException ex) {
      if (closed) {
        LOG.debug("Connection closed while stopping: {}", ex.getMessage());
      } else {
        LOG.warn("Connection error with {}: {}", peer, ex.getMessage());
      }
    } finally {
      clients.remove(connection);
      permits.release();
      LOG.info("Connection closed ({})", peer);
    }
  }

  private void receiveFile(Socket client) throws IOException {
    Path file = config.transfer().receiveFile();
    Compression compression = config.transfer().compression();
    FileTransfer.Result result = FileTransfer.receive(client.getInputStream(), file, compression);
    LOG.info(
        "Received {} bytes into {} ({}sha256 {})",
        result.bytes(),
        file,
        compression.logMarker(),
        result.sha256());
  }

  private void receiveDir(Socket client) throws IOException {
    Path destination = config.transfer().receiveDir();
    DirectoryTransfer.Result result =
        DirectoryTransfer.receive(
            client.getInputStream(), destination, config.transfer().compression());
    LOG.info(
        "Received {} bytes into {} ({}, {} files, {} dirs, sha256 {})",
        result.bytes(),
        destination,
        DirectoryTransfer.archiveLabel(result.gzip()),
        result.files(),
        result.dirs(),
        result.sha256());
  }

  private void serve(ClientConnection connection) throws IOException {
    Socket client = connection.socket;
    SocketHandler handler = Handlers.socketHandler(config);
    InputStream in = client.getInputStream();
    byte[] buffer = new byte[BUFFER_SIZE];

    try {
      int read;
      while (!closed && (read = in.read(buffer)) != -1) {
        sink.onData(Direction.IN, buffer, 0, read);

        sendReply(connection, handler.onData(buffer, read));
      }
      if (!closed) {
        sendReply(connection, handler.onEndOfStream());
      }
    } catch (SocketTimeoutException ex) {
      LOG.info(
          "Idle timeout ({} ms) reached, closing connection {}",
          config.timing().idleTimeoutMs(),
          client.getRemoteSocketAddress());
    }
  }

  private void drain(Socket client) throws IOException {
    InputStream in = client.getInputStream();
    byte[] buffer = new byte[BUFFER_SIZE];
    while (!closed && in.read(buffer) != -1) {
      // --send-only in listen mode: received data is discarded
    }
  }

  private static void writeToClient(ClientConnection connection, byte[] data) throws IOException {
    synchronized (connection.sendLock) {
      OutputStream out = connection.socket.getOutputStream();
      out.write(data);
      out.flush();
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
        LOG.debug(
            "Cannot write to client {}: {}",
            connection.socket.getRemoteSocketAddress(),
            ex.getMessage());
      }
    }
    sink.onData(Direction.OUT, payload, 0, payload.length);
  }

  private void handleStdinEof() {
    if (config.io().shutdownOnEof()) {
      for (ClientConnection connection : new ArrayList<>(clients)) {
        try {
          connection.socket.shutdownOutput();
        } catch (IOException ex) {
          LOG.debug("Cannot half-close client: {}", ex.getMessage());
        }
      }
    }

    Duration quitAfterEof = config.io().quitAfterEof();
    if (quitAfterEof != null) {
      LOG.debug("End of stdin, quitting server in {} ms", quitAfterEof.toMillis());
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
    Io.closeQuietly(serverSocket);
    for (ClientConnection connection : new ArrayList<>(clients)) {
      Io.closeQuietly(connection.socket);
    }
    clients.clear();
    connections.shutdownNow();

    Thread pump = stdinPump;
    if (pump != null) {
      pump.interrupt();
    }
  }

  @Override
  public int localPort() {
    return closed ? -1 : serverSocket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !serverSocket.isClosed();
  }
}
