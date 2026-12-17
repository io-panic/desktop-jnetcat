package com.ioleak.jnetcat.core.tcp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.core.handler.SocketHandler;
import com.ioleak.jnetcat.core.process.ProcessBridge;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;

/**
 * TCP server: one connection at a time, sequential. When {@code keepOpen} is false
 * the server stops after the first connection ends.
 */
public final class TcpServer implements NetworkTool {

  private static final Logger LOG = LogManager.getLogger(TcpServer.class);
  private static final int BUFFER_SIZE = 8192;

  private final RunConfig config;
  private final OutputSink sink;
  private final SocketHandler handler;
  private final ServerSocket serverSocket;

  private volatile Socket currentClient;
  private volatile boolean closed;

  private TcpServer(RunConfig config, OutputSink sink, SocketHandler handler, ServerSocket serverSocket) {
    this.config = config;
    this.sink = sink;
    this.handler = handler;
    this.serverSocket = serverSocket;
  }

  public static TcpServer bind(RunConfig config, OutputSink sink) throws IOException {
    if (!config.isServer()) {
      throw new IllegalArgumentException("TcpServer requires a server configuration");
    }

    SocketHandler handler = config.handler().hasExec() ? null : Handlers.socketHandler(config);

    InetAddress bindAddress;
    try {
      bindAddress = AddressResolver.resolveLocal(config.endpoint().host(),
                                                config.endpoint().family(),
                                                config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException("Cannot resolve bind address '" + config.endpoint().host()
              + "' (" + ex.getMessage() + ")", ex);
    }

    ServerSocket serverSocket = new ServerSocket();
    try {
      serverSocket.bind(new InetSocketAddress(bindAddress, config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(serverSocket);
      throw new IOException("Cannot bind TCP server on " + bindAddress.getHostAddress() + ":" + config.port()
              + " (" + ex.getMessage() + ")", ex);
    }

    return new TcpServer(config, sink, handler, serverSocket);
  }

  @Override
  public void start() throws IOException {
    try {
      LOG.info("TCP server listening on {}:{} ({})",
               serverSocket.getInetAddress().getHostAddress(), localPort(), config.handler().kind());

      while (!closed) {
        Socket client = accept();
        if (client == null) {
          break;
        }

        currentClient = client;
        LOG.info("Connection from {}", client.getRemoteSocketAddress());

        try (client) {
          if (closed) {
            break;
          }
          int idleMs = config.timing().idleTimeoutMs();
          if (idleMs > 0) {
            client.setSoTimeout(idleMs);
          }
          if (config.handler().hasExec()) {
            ProcessBridge.run(client, config, sink);
          } else {
            serve(client);
          }
        } catch (IOException ex) {
          if (closed) {
            LOG.debug("Connection closed while stopping: {}", ex.getMessage());
          } else {
            LOG.warn("Connection error with {}: {}", client.getRemoteSocketAddress(), ex.getMessage());
          }
        } finally {
          currentClient = null;
          LOG.info("Connection closed ({})", client.getRemoteSocketAddress());
        }

        if (!config.io().keepListening()) {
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

  private void serve(Socket client) throws IOException {
    InputStream in = client.getInputStream();
    OutputStream out = client.getOutputStream();
    byte[] buffer = new byte[BUFFER_SIZE];

    try {
      int read;
      while (!closed && (read = in.read(buffer)) != -1) {
        sink.onData(Direction.IN, buffer, 0, read);

        byte[] reply = handler.onData(buffer, read);
        if (reply != null && reply.length > 0) {
          out.write(reply);
          out.flush();
          sink.onData(Direction.OUT, reply, 0, reply.length);
        }
      }
    } catch (SocketTimeoutException ex) {
      LOG.info("Idle timeout ({} ms) reached, closing connection {}",
               config.timing().idleTimeoutMs(), client.getRemoteSocketAddress());
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(serverSocket);

    Socket client = currentClient;
    if (client != null) {
      Io.closeQuietly(client);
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
