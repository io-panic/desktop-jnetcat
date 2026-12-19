package com.ioleak.jnetcat.core.proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.OutputFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ProxyServerUdpTest {

  private static final String LOOPBACK = "127.0.0.1";

  /** Small UDP echo server that upper-cases the payload. */
  private static final class UdpEcho implements AutoCloseable {

    private final DatagramSocket socket;

    private UdpEcho() throws IOException {
      socket = new DatagramSocket(0, InetAddress.getByName(LOOPBACK));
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

  private static ProxyServer startProxy() throws IOException {
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.PROXY)
            .port(0)
            .connectTimeout(Duration.ofSeconds(2))
            .outputFormat(OutputFormat.SILENT)
            .build();
    ProxyServer proxy = ProxyServer.bind(config);
    Thread thread =
        new Thread(
            () -> {
              try {
                proxy.start();
              } catch (IOException ignored) {
                // closed
              }
            },
            "proxy-udp-test");
    thread.setDaemon(true);
    thread.start();
    return proxy;
  }

  private static byte[] readFully(InputStream input, int length) throws IOException {
    byte[] buffer = new byte[length];
    int total = 0;
    while (total < length) {
      int read = input.read(buffer, total, length - total);
      if (read < 0) {
        throw new IOException("Expected " + length + " bytes, got " + total);
      }
      total += read;
    }
    return buffer;
  }

  private static InetSocketAddress socks5UdpAssociate(Socket control) throws IOException {
    OutputStream output = control.getOutputStream();
    InputStream input = control.getInputStream();
    output.write(new byte[] {5, 1, 0});
    output.flush();
    assertEquals(0, readFully(input, 2)[1] & 0xff);
    // UDP ASSOCIATE, client address 0.0.0.0:0 (do not care)
    output.write(new byte[] {5, 3, 0, 1, 0, 0, 0, 0, 0, 0});
    output.flush();
    byte[] header = readFully(input, 4);
    assertEquals(5, header[0] & 0xff);
    int status = header[1] & 0xff;
    if (status != 0) {
      throw new IOException("UDP ASSOCIATE refused with code " + status);
    }
    int addressType = header[3] & 0xff;
    byte[] address;
    if (addressType == 1) {
      address = readFully(input, 4);
    } else if (addressType == 4) {
      address = readFully(input, 16);
    } else {
      throw new IOException("Unexpected relay address type " + addressType);
    }
    byte[] portBytes = readFully(input, 2);
    int port = ((portBytes[0] & 0xff) << 8) | (portBytes[1] & 0xff);
    return new InetSocketAddress(InetAddress.getByAddress(address), port);
  }

  private static byte[] udpDatagram(InetAddress target, int port, byte[] payload) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(0);
    out.write(0);
    out.write(0);
    out.write(1);
    out.writeBytes(target.getAddress());
    out.write((port >> 8) & 0xff);
    out.write(port & 0xff);
    out.writeBytes(payload);
    return out.toByteArray();
  }

  private record UdpReply(byte[] payload, InetAddress source, int sourcePort) {}

  private static UdpReply receiveUdpReply(DatagramSocket client, DatagramPacket reply)
      throws IOException {
    client.receive(reply);
    byte[] data = reply.getData();
    int offset = reply.getOffset();
    int length = reply.getLength();
    if (length < 10 || data[offset] != 0 || data[offset + 1] != 0 || data[offset + 2] != 0) {
      throw new IOException("Invalid SOCKS5 UDP reply header");
    }
    int addressType = data[offset + 3] & 0xff;
    int addressLength = addressType == 1 ? 4 : 16;
    if (offset + 4 + addressLength + 2 > offset + length) {
      throw new IOException("Truncated SOCKS5 UDP reply");
    }
    InetAddress source =
        InetAddress.getByAddress(
            java.util.Arrays.copyOfRange(data, offset + 4, offset + 4 + addressLength));
    int sourcePort =
        ((data[offset + 4 + addressLength] & 0xff) << 8)
            | (data[offset + 5 + addressLength] & 0xff);
    byte[] payload =
        java.util.Arrays.copyOfRange(data, offset + 6 + addressLength, offset + length);
    return new UdpReply(payload, source, sourcePort);
  }

  @Test
  void udpAssociate_relaysDatagramsToDestinationAndBack() throws Exception {
    try (UdpEcho echo = new UdpEcho();
        ProxyServer proxy = startProxy()) {
      try (Socket control = new Socket(LOOPBACK, proxy.localPort())) {
        control.setSoTimeout(3000);
        InetSocketAddress relay = socks5UdpAssociate(control);

        try (DatagramSocket client = new DatagramSocket(0, InetAddress.getByName(LOOPBACK))) {
          client.setSoTimeout(3000);
          InetAddress echoAddress = InetAddress.getByName(LOOPBACK);
          byte[] payload = "hello".getBytes(StandardCharsets.US_ASCII);
          byte[] datagram = udpDatagram(echoAddress, echo.port(), payload);
          client.send(new DatagramPacket(datagram, datagram.length, relay));

          UdpReply reply = receiveUdpReply(client, new DatagramPacket(new byte[2048], 2048));
          assertEquals("HELLO", new String(reply.payload(), StandardCharsets.US_ASCII));
          assertEquals(echoAddress, reply.source());
          assertEquals(echo.port(), reply.sourcePort());
        }
      }
    }
  }

  @Test
  void udpAssociate_dropsFragmentedDatagrams() throws Exception {
    try (UdpEcho echo = new UdpEcho();
        ProxyServer proxy = startProxy()) {
      try (Socket control = new Socket(LOOPBACK, proxy.localPort())) {
        control.setSoTimeout(3000);
        InetSocketAddress relay = socks5UdpAssociate(control);
        try (DatagramSocket client = new DatagramSocket(0, InetAddress.getByName(LOOPBACK))) {
          client.setSoTimeout(300);
          byte[] datagram =
              udpDatagram(
                  InetAddress.getByName(LOOPBACK),
                  echo.port(),
                  "frag".getBytes(StandardCharsets.US_ASCII));
          datagram[2] = 1; // FRAG != 0
          client.send(new DatagramPacket(datagram, datagram.length, relay));
          assertThrows(
              SocketTimeoutException.class,
              () -> client.receive(new DatagramPacket(new byte[512], 512)));
        }
      }
    }
  }
}
