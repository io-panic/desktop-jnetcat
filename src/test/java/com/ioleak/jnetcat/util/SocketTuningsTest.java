package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

  @Test
  void apply_socket_setsNoDelayAndKeepAlive() throws Exception {
    try (ServerSocket server = new ServerSocket(0)) {
      try (Socket client = new Socket("127.0.0.1", server.getLocalPort())) {
        SocketTunings.apply(
            client,
            new SocketTuning(null, null, false, true, SocketTuning.KeepAlive.enabled(), false));

        assertTrue(client.getTcpNoDelay());
        assertTrue(client.getKeepAlive());
      }
    }
  }

  @Test
  void apply_socket_keepAliveWithTuningOptions_doesNotThrow() throws Exception {
    try (ServerSocket server = new ServerSocket(0)) {
      try (Socket client = new Socket("127.0.0.1", server.getLocalPort())) {
        SocketTunings.apply(
            client,
            new SocketTuning(
                null, null, false, false, new SocketTuning.KeepAlive(30, 10, 3), false));

        assertTrue(client.getKeepAlive());
      }
    }
  }

  @Test
  void apply_serverSocket_setsReuseAddress() throws Exception {
    try (ServerSocket socket = new ServerSocket()) {
      SocketTunings.apply(socket, new SocketTuning(null, null, false, false, null, true));

      assertTrue(socket.getReuseAddress());
    }
  }

  @Test
  void apply_datagramSocket_setsReuseAddress() throws Exception {
    try (DatagramSocket socket = new DatagramSocket(null)) {
      SocketTunings.apply(socket, new SocketTuning(null, null, false, false, null, true));

      assertTrue(socket.getReuseAddress());
    }
  }

  @Test
  void socketTuning_rejectsInvalidKeepAliveValues() {
    assertThrows(IllegalArgumentException.class, () -> new SocketTuning.KeepAlive(0, null, null));
    assertThrows(IllegalArgumentException.class, () -> new SocketTuning.KeepAlive(null, 0, null));
    assertThrows(IllegalArgumentException.class, () -> new SocketTuning.KeepAlive(null, null, 300));
  }
}
