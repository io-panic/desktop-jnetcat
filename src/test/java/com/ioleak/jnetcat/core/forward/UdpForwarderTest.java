package com.ioleak.jnetcat.core.forward;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.config.ForwardSpec;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.OutputFormat;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class UdpForwarderTest {

  private static final String LOOPBACK = "127.0.0.1";

  /** Small UDP echo server that upper-cases the payload. */
  private static final class UdpEcho implements AutoCloseable {

    private final DatagramSocket socket;
    private final Thread thread;

    private UdpEcho() throws IOException {
      socket = new DatagramSocket(0, InetAddress.getByName(LOOPBACK));
      thread =
          Thread.ofVirtual()
              .start(
                  () -> {
                    byte[] buffer = new byte[2048];
                    while (!socket.isClosed()) {
                      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                      try {
                        socket.receive(packet);
                      } catch (IOException ex) {
                        return;
                      }
                      String text =
                          new String(
                                  packet.getData(),
                                  packet.getOffset(),
                                  packet.getLength(),
                                  StandardCharsets.US_ASCII)
                              .toUpperCase(java.util.Locale.ROOT);
                      byte[] reply = text.getBytes(StandardCharsets.US_ASCII);
                      try {
                        socket.send(
                            new DatagramPacket(
                                reply, reply.length, packet.getAddress(), packet.getPort()));
                      } catch (IOException ignored) {
                        // closing
                      }
                    }
                  });
    }

    int port() {
      return socket.getLocalPort();
    }

    @Override
    public void close() {
      socket.close();
    }
  }

  private static RunConfig.Builder baseConfig(ForwardSpec spec) {
    return RunConfig.builder()
        .mode(Mode.FORWARD)
        .protocol(Protocol.UDP)
        .forwards(List.of(spec))
        .connectTimeout(Duration.ofSeconds(2))
        .outputFormat(OutputFormat.SILENT);
  }

  private static UdpForwarder start(RunConfig config) throws IOException {
    UdpForwarder forwarder = UdpForwarder.bind(config);
    Thread thread =
        new Thread(
            () -> {
              try {
                forwarder.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "udp-forwarder-test");
    thread.setDaemon(true);
    thread.start();
    return forwarder;
  }

  private static String roundTrip(int port, String payload) throws IOException {
    try (DatagramSocket client = new DatagramSocket()) {
      client.setSoTimeout(3000);
      byte[] data = payload.getBytes(StandardCharsets.US_ASCII);
      client.send(new DatagramPacket(data, data.length, InetAddress.getByName(LOOPBACK), port));
      byte[] buffer = new byte[2048];
      DatagramPacket reply = new DatagramPacket(buffer, buffer.length);
      client.receive(reply);
      return new String(
          reply.getData(), reply.getOffset(), reply.getLength(), StandardCharsets.US_ASCII);
    }
  }

  @Test
  void relay_forwardsDatagramsBothWaysForSeveralClients() throws Exception {
    try (UdpEcho echo = new UdpEcho()) {
      UdpForwarder forwarder =
          start(baseConfig(new ForwardSpec(LOOPBACK, 0, LOOPBACK, echo.port())).build());
      try {
        int port = forwarder.localPort();
        assertEquals(List.of(port), forwarder.localPorts());
        assertEquals("HELLO", roundTrip(port, "hello"));
        assertEquals("WORLD", roundTrip(port, "world"));
      } finally {
        forwarder.close();
      }
    }
  }

  @Test
  void relay_deniesClientsOutsideAllowList() throws Exception {
    try (UdpEcho echo = new UdpEcho()) {
      RunConfig config =
          baseConfig(new ForwardSpec(LOOPBACK, 0, LOOPBACK, echo.port()))
              .accessPolicy(new AccessPolicy(List.of("10.0.0.0/8"), List.of()))
              .build();
      UdpForwarder forwarder = start(config);
      try (DatagramSocket client = new DatagramSocket()) {
        client.setSoTimeout(300);
        byte[] data = "blocked".getBytes(StandardCharsets.US_ASCII);
        client.send(
            new DatagramPacket(
                data, data.length, InetAddress.getByName(LOOPBACK), forwarder.localPort()));
        DatagramPacket reply = new DatagramPacket(new byte[64], 64);
        assertThrows(SocketTimeoutException.class, () -> client.receive(reply));
      } finally {
        forwarder.close();
      }
    }
  }

  @Test
  void bind_requiresForwardConfiguration() {
    RunConfig client = RunConfig.builder().host(LOOPBACK).port(9000).build();

    IllegalArgumentException error =
        assertThrows(IllegalArgumentException.class, () -> UdpForwarder.bind(client));
    assertTrue(error.getMessage().contains("forward"), error.getMessage());
  }
}
