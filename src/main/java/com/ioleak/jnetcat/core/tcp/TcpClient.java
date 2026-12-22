package com.ioleak.jnetcat.core.tcp;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.process.ProcessBridge;
import com.ioleak.jnetcat.core.proxy.ProxyConnector;
import com.ioleak.jnetcat.core.tls.StartTls;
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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * TCP client. Like netcat/Ncat, stdin is connected to the socket by default: lines read from stdin
 * are sent, received data is written to the output sink. EOF on stdin half-closes the connection
 * (unless {@code --no-shutdown}) and {@code -q} delays the final close.
 */
public final class TcpClient implements NetworkTool {

  private static final Log LOG = Log.of(TcpClient.class);
  private static final int BUFFER_SIZE = 8192;

  private final RunConfig config;
  private final OutputSink sink;
  private final InputStream stdin;
  private volatile Socket socket = new Socket();
  private final Object sendLock = new Object();
  private final CountDownLatch stdinEof = new CountDownLatch(1);

  private volatile boolean closed;
  private volatile boolean connected;
  private Thread stdinPump;

  public TcpClient(RunConfig config, OutputSink sink) {
    this(config, sink, System.in);
  }

  public TcpClient(RunConfig config, OutputSink sink, InputStream stdin) {
    if (config.isServer() || config.isScan()) {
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

    InetAddress destination;
    try {
      destination =
          AddressResolver.resolveDestination(
              config.endpoint().host(), config.endpoint().family(), config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve host " + config.endpoint().host() + " (" + ex.getMessage() + ")", ex);
    }

    try {
      socket.setSoTimeout(config.timing().idleTimeoutMs());
      SocketTunings.apply(socket, config.tuning());
      bindLocal();

      int connectTimeoutMs = config.timing().connectTimeoutMs();
      if (config.proxy().enabled()) {
        InetAddress proxyAddress =
            ProxyConnector.resolveProxy(
                config.proxy(), config.endpoint().family(), config.endpoint().resolveDns());
        ProxyConnector.connect(
            socket, config.proxy(), proxyAddress, destination, config.port(), connectTimeoutMs);
        socket.setSoTimeout(config.timing().idleTimeoutMs());
      } else {
        InetSocketAddress target = new InetSocketAddress(destination, config.port());
        if (connectTimeoutMs > 0) {
          socket.connect(target, connectTimeoutMs);
        } else {
          socket.connect(target);
        }
      }
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException(
          "Cannot connect to "
              + config.endpoint().host()
              + ":"
              + config.port()
              + " ("
              + ex.getMessage()
              + ")",
          ex);
    }

    if (config.tls().startTls() != null) {
      negotiateStartTls();
    }
    if (config.tls().enabled()) {
      wrapTls();
    }

    connected = true;
    LOG.info(
        "Connected to {}:{} (local port {})",
        config.endpoint().host(),
        config.port(),
        socket.getLocalPort());

    try {
      if (config.transfer().isSend()) {
        sendFile();
        return;
      }
      if (config.transfer().isSendDir()) {
        sendDir();
        return;
      }
      if (config.handler().hasExec()) {
        ProcessBridge.run(socket, config, sink);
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
    FileTransfer.Result result = FileTransfer.send(socket.getOutputStream(), file, compression);
    socket.shutdownOutput();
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
        DirectoryTransfer.send(socket.getOutputStream(), config.transfer().sendDirs(), compression);
    socket.shutdownOutput();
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
      while (!closed && socket.getInputStream().read(buffer) != -1) {
        // wait for the peer to close the connection
      }
    } catch (IOException ex) {
      if (!closed) {
        LOG.debug("Response drain stopped: {}", ex.getMessage());
      }
    }
  }

  private void negotiateStartTls() throws IOException {
    String protocol = config.tls().startTls().name().toLowerCase(java.util.Locale.ROOT);
    try {
      StartTls.negotiate(config.tls().startTls(), socket, config.endpoint().host());
      LOG.info(
          "STARTTLS {} negotiated with {}:{}", protocol, config.endpoint().host(), config.port());
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException(
          "STARTTLS "
              + protocol
              + " with "
              + config.endpoint().host()
              + ":"
              + config.port()
              + " failed ("
              + ex.getMessage()
              + ")",
          ex);
    }
  }

  private void wrapTls() throws IOException {
    SSLSocket sslSocket = null;
    try {
      String name = TlsContexts.verificationName(config.tls(), config.endpoint().host());
      SSLContext context = TlsContexts.context(config.tls(), false);
      sslSocket =
          (SSLSocket) context.getSocketFactory().createSocket(socket, name, config.port(), true);
      sslSocket.setSSLParameters(TlsContexts.parameters(config.tls(), false, name));
      sslSocket.startHandshake();
      socket = sslSocket;
      LOG.info("TLS established with {} (protocol {})", name, sslSocket.getSession().getProtocol());
      if (config.tls().info()) {
        TlsInfo.log(LOG, sslSocket);
      }
    } catch (IOException ex) {
      Io.closeQuietly(sslSocket != null ? sslSocket : socket);
      throw new IOException(
          "TLS handshake with "
              + config.endpoint().host()
              + ":"
              + config.port()
              + " failed ("
              + ex.getMessage()
              + ")",
          ex);
    }
  }

  private void bindLocal() throws IOException {
    String sourceAddress = config.io().sourceAddress();
    Integer sourcePort = config.io().sourcePort();
    if (sourceAddress == null && sourcePort == null) {
      return;
    }

    InetAddress local;
    try {
      local =
          sourceAddress != null
              ? AddressResolver.resolveLocal(
                  sourceAddress, config.endpoint().family(), config.endpoint().resolveDns())
              : AddressResolver.wildcard(config.endpoint().family());
    } catch (UnknownHostException ex) {
      throw new IOException(
          "Cannot resolve source address '" + sourceAddress + "' (" + ex.getMessage() + ")", ex);
    }

    socket.bind(new InetSocketAddress(local, sourcePort == null ? 0 : sourcePort));
  }

  private void readLoop() {
    byte[] buffer = new byte[BUFFER_SIZE];
    Integer limit = config.io().receiveLimit();
    long received = 0;

    try {
      int read;
      while (!closed && (read = socket.getInputStream().read(buffer)) != -1) {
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
    } catch (SocketTimeoutException ex) {
      LOG.info("Idle timeout ({} ms) reached, closing connection", config.timing().idleTimeoutMs());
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
      try {
        LOG.debug("End of stdin, half-closing connection output");
        socket.shutdownOutput();
      } catch (IOException ex) {
        LOG.debug("Cannot half-close connection: {}", ex.getMessage());
      }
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
      socket.getOutputStream().write(payload);
      socket.getOutputStream().flush();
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
    return connected && !closed && !socket.isClosed();
  }
}
