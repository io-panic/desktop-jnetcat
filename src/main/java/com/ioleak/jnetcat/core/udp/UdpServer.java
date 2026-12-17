package com.ioleak.jnetcat.core.udp;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Arrays;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.core.NetworkTool;
import com.ioleak.jnetcat.core.handler.DatagramHandler;
import com.ioleak.jnetcat.core.handler.Handlers;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.AddressResolver;
import com.ioleak.jnetcat.util.Io;

/**
 * UDP server: one datagram = one message. The reply (if any) is sent back to the sender address.
 */
public final class UdpServer implements NetworkTool {

  private static final Logger LOG = LogManager.getLogger(UdpServer.class);
  private static final int MAX_PACKET_SIZE = 65507;

  private final RunConfig config;
  private final OutputSink sink;
  private final DatagramHandler handler;
  private final DatagramSocket socket;

  private volatile boolean closed;

  private UdpServer(RunConfig config, OutputSink sink, DatagramHandler handler, DatagramSocket socket) {
    this.config = config;
    this.sink = sink;
    this.handler = handler;
    this.socket = socket;
  }

  public static UdpServer bind(RunConfig config, OutputSink sink) throws IOException {
    if (!config.isServer()) {
      throw new IllegalArgumentException("UdpServer requires a server configuration");
    }

    DatagramHandler handler = Handlers.datagramHandler(config);

    InetAddress bindAddress;
    try {
      bindAddress = AddressResolver.resolveLocal(config.endpoint().host(),
                                                config.endpoint().family(),
                                                config.endpoint().resolveDns());
    } catch (UnknownHostException ex) {
      throw new IOException("Cannot resolve bind address '" + config.endpoint().host()
              + "' (" + ex.getMessage() + ")", ex);
    }

    DatagramSocket socket = new DatagramSocket(null);
    try {
      socket.bind(new InetSocketAddress(bindAddress, config.port()));
    } catch (IOException ex) {
      Io.closeQuietly(socket);
      throw new IOException("Cannot bind UDP server on " + bindAddress.getHostAddress() + ":" + config.port()
              + " (" + ex.getMessage() + ")", ex);
    }

    return new UdpServer(config, sink, handler, socket);
  }

  @Override
  public void start() throws IOException {
    byte[] buffer = new byte[MAX_PACKET_SIZE];

    try {
      LOG.info("UDP server listening on {}:{} ({})", config.endpoint().host(), localPort(), config.handler().kind());

      while (!closed) {
        DatagramPacket request = new DatagramPacket(buffer, buffer.length);

        try {
          socket.receive(request);
        } catch (SocketException ex) {
          if (closed) {
            break;
          }
          throw ex;
        }

        LOG.debug("Datagram from {}:{} ({} bytes)", request.getAddress().getHostAddress(),
                  request.getPort(), request.getLength());

        sink.onData(Direction.IN, request.getData(), request.getOffset(), request.getLength());

        byte[] datagram = Arrays.copyOfRange(request.getData(), request.getOffset(),
                                             request.getOffset() + request.getLength());
        byte[] reply = handler.onData(datagram);

        if (reply != null && reply.length > 0) {
          socket.send(new DatagramPacket(reply, reply.length, request.getAddress(), request.getPort()));
          sink.onData(Direction.OUT, reply, 0, reply.length);
        }
      }
    } finally {
      close();
      LOG.info("UDP server stopped");
    }
  }

  @Override
  public void close() {
    closed = true;
    Io.closeQuietly(socket);
  }

  @Override
  public int localPort() {
    return closed ? -1 : socket.getLocalPort();
  }

  @Override
  public boolean isRunning() {
    return !closed && !socket.isClosed();
  }
}
