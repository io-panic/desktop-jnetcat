package com.ioleak.jnetcat.util;

import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;

import com.ioleak.jnetcat.config.SocketTuning;

public final class SocketTunings {

  private SocketTunings() {
  }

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
  }

  public static void apply(ServerSocket socket, SocketTuning tuning) throws SocketException {
    if (tuning == null) {
      return;
    }
    if (tuning.receiveBufferSize() != null) {
      socket.setReceiveBufferSize(tuning.receiveBufferSize());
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
  }
}
