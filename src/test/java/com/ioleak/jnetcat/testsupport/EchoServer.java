package com.ioleak.jnetcat.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Small local echo TCP server for forwarding and proxy tests. Each received chunk is sent
 * back (optionally prefixed) until the client closes its sending side.
 */
public final class EchoServer implements AutoCloseable {

  private final ServerSocket server;
  private final byte[] prefix;
  private volatile boolean closed;

  public EchoServer() throws IOException {
    this("");
  }

  public EchoServer(String prefix) throws IOException {
    this.prefix = prefix == null ? new byte[0] : prefix.getBytes(StandardCharsets.US_ASCII);
    this.server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
    Thread acceptor = new Thread(this::acceptLoop, "echo-test-accept");
    acceptor.setDaemon(true);
    acceptor.start();
  }

  public int port() {
    return server.getLocalPort();
  }

  private void acceptLoop() {
    while (!closed) {
      Socket client;
      try {
        client = server.accept();
      } catch (IOException ex) {
        return;
      }
      Thread handler = new Thread(() -> handle(client), "echo-test-client");
      handler.setDaemon(true);
      handler.start();
    }
  }

  private void handle(Socket client) {
    try (Socket socket = client) {
      InputStream input = socket.getInputStream();
      OutputStream output = socket.getOutputStream();
      byte[] buffer = new byte[1024];
      int read;
      while ((read = input.read(buffer)) >= 0) {
        if (prefix.length > 0) {
          output.write(prefix);
        }
        output.write(buffer, 0, read);
        output.flush();
      }
    } catch (IOException ignored) {
      // client closed
    }
  }

  @Override
  public void close() {
    closed = true;
    try {
      server.close();
    } catch (IOException ignored) {
      // test cleanup
    }
  }
}
