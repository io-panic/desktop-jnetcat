package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.SocketTuning;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import org.junit.jupiter.api.Test;

class SocketTuningsTest {

  @Test
  void apply_socket_setsBufferSizes() throws Exception {
    try (Socket socket = new Socket()) {
      SocketTunings.apply(socket, new SocketTuning(16384, 32768, false));

      assertTrue(
          socket.getReceiveBufferSize() >= 16384, "receive=" + socket.getReceiveBufferSize());
      assertTrue(socket.getSendBufferSize() >= 32768, "send=" + socket.getSendBufferSize());
    }
  }

  @Test
  void apply_serverSocket_setsReceiveBufferSize() throws Exception {
    try (ServerSocket socket = new ServerSocket()) {
      SocketTunings.apply(socket, new SocketTuning(16384, 32768, false));

      assertTrue(
          socket.getReceiveBufferSize() >= 16384, "receive=" + socket.getReceiveBufferSize());
    }
  }

  @Test
  void apply_datagramSocket_setsBuffersAndBroadcast() throws Exception {
    try (DatagramSocket socket = new DatagramSocket(null)) {
      SocketTunings.apply(socket, new SocketTuning(16384, 32768, true));

      assertTrue(
          socket.getReceiveBufferSize() >= 16384, "receive=" + socket.getReceiveBufferSize());
      assertTrue(socket.getSendBufferSize() >= 32768, "send=" + socket.getSendBufferSize());
      assertTrue(socket.getBroadcast());
    }
  }

  @Test
  void apply_nullOrEmptyTuning_doesNothing() throws Exception {
    try (Socket socket = new Socket()) {
      int before = socket.getReceiveBufferSize();

      SocketTunings.apply(socket, null);
      SocketTunings.apply(socket, SocketTuning.none());

      assertEquals(before, socket.getReceiveBufferSize());
    }
  }
}
