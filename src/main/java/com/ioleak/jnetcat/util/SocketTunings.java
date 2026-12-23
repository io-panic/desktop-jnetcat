package com.ioleak.jnetcat.util;

import com.ioleak.jnetcat.config.SocketTuning;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketOption;
import jdk.net.ExtendedSocketOptions;

/**
 * Applies {@link SocketTuning} to sockets. Keepalive idle/interval/count use the extended options
 * of the {@code jdk.net} module and are skipped with a warning when the platform does not support
 * them. {@code SO_REUSEADDR} must be applied before {@code bind} (callers do).
 */
public final class SocketTunings {

  private static final Log LOG = Log.of(SocketTunings.class);

  private SocketTunings() {}

  public static void apply(Socket socket, SocketTuning tuning) throws SocketException {
    if (tuning == null) {
      return;
    }
    if (tuning.receiveBufferSize() != null) {
      socket.setReceiveBufferSize(tuning.receiveBufferSize());
    }
    if (tuning.sendBufferSize() != null) {
      socket.setSendBufferSize(tuning.sendBufferSize());
    }
    if (tuning.noDelay()) {
      socket.setTcpNoDelay(true);
    }
    if (tuning.keepAlive() != null) {
      applyKeepAlive(socket, tuning.keepAlive());
    }
  }

  public static void apply(ServerSocket socket, SocketTuning tuning) throws SocketException {
    if (tuning == null) {
      return;
    }
    if (tuning.receiveBufferSize() != null) {
      socket.setReceiveBufferSize(tuning.receiveBufferSize());
    }
    if (tuning.reuseAddress()) {
      socket.setReuseAddress(true);
    }
  }

  public static void apply(DatagramSocket socket, SocketTuning tuning) throws SocketException {
    if (tuning == null) {
      return;
    }
    if (tuning.receiveBufferSize() != null) {
      socket.setReceiveBufferSize(tuning.receiveBufferSize());
    }
    if (tuning.sendBufferSize() != null) {
      socket.setSendBufferSize(tuning.sendBufferSize());
    }
    if (tuning.broadcast()) {
      socket.setBroadcast(true);
    }
    if (tuning.reuseAddress()) {
      socket.setReuseAddress(true);
    }
  }

  private static void applyKeepAlive(Socket socket, SocketTuning.KeepAlive keepAlive)
      throws SocketException {
    socket.setKeepAlive(true);
    setKeepOption(socket, ExtendedSocketOptions.TCP_KEEPIDLE, keepAlive.idleSeconds());
    setKeepOption(socket, ExtendedSocketOptions.TCP_KEEPINTERVAL, keepAlive.intervalSeconds());
    setKeepOption(socket, ExtendedSocketOptions.TCP_KEEPCOUNT, keepAlive.count());
  }

  private static void setKeepOption(Socket socket, SocketOption<Integer> option, Integer value) {
    if (value == null) {
      return;
    }
    if (!socket.supportedOptions().contains(option)) {
      LOG.warn("Socket option {} is not supported on this platform, ignored", option.name());
      return;
    }
    try {
      socket.setOption(option, value);
    } catch (IOException | IllegalArgumentException ex) {
      LOG.warn("Cannot set socket option {}: {}", option.name(), ex.getMessage());
    }
  }
}
