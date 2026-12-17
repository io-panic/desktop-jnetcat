package com.ioleak.jnetcat.core.tcp;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.core.handler.SocketHandler;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.Io;

/**
 * TCP server: one connection at a time, sequential. When {@code keepListening} is false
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

    SocketHandler handler = Handlers.socketHandler(config);
    ServerSocket serverSocket = new ServerSocket();

    try {
      serverSocket.bind(new InetSocketAddress(config.host(), config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(serverSocket);
      throw new IOException("Cannot bind TCP server on " + config.host() + ":" + config.port()
              + " (" + ex.getMessage() + ")", ex);
    }

    return new TcpServer(config, sink, handler, serverSocket);
  }

  @Override
  public void start() throws IOException {
    try {
      LOG.info("TCP server listening on {}:{} ({})", config.host(), localPort(), config.serverKind());

      while (!closed) {
        Socket client = accept();
        if (client == null) {
          break;
        }

        currentClient = client;
        LOG.info("Connection from {}", client.getRemoteSocketAddress());

        try (client) {
          serve(client);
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

        if (!config.keepListening()) {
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
