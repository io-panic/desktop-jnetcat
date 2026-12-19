package com.ioleak.jnetcat.core.dns;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Arrays;

/** UDP and TCP transport of DNS messages ({@code --jn-dns}). */
public final class DnsClient {

  private static final int MAX_UDP_RESPONSE = 65535;

  private DnsClient() {}

  /**
   * Sends one UDP query and waits for the response carrying the same message id (datagrams with
   * another id are ignored).
   */
  public static byte[] queryUdp(InetSocketAddress server, byte[] query, int id, int timeoutMs)
      throws IOException {
    try (DatagramSocket socket = new DatagramSocket()) {
      socket.setSoTimeout(Math.max(1, timeoutMs));
      socket.send(new DatagramPacket(query, query.length, server));
      byte[] buffer = new byte[MAX_UDP_RESPONSE];
      long deadline = System.nanoTime() + Math.max(1, timeoutMs) * 1_000_000L;
      while (true) {
        DatagramPacket response = new DatagramPacket(buffer, buffer.length);
        try {
          socket.receive(response);
        } catch (SocketTimeoutException ex) {
          throw new IOException("query timed out after " + timeoutMs + " ms", ex);
        }
        byte[] data =
            Arrays.copyOfRange(
                response.getData(),
                response.getOffset(),
                response.getOffset() + response.getLength());
        if (data.length >= 2 && (((data[0] & 0xff) << 8) | (data[1] & 0xff)) == id) {
          return data;
        }
        if (System.nanoTime() > deadline) {
          throw new IOException("query timed out after " + timeoutMs + " ms");
        }
      }
    }
  }

  /** Opens a TCP connection to a DNS server (used for AXFR and truncated responses). */
  public static Socket openTcp(InetSocketAddress server, int timeoutMs) throws IOException {
    Socket socket = new Socket();
    try {
      socket.connect(server, Math.max(1, timeoutMs));
      socket.setSoTimeout(Math.max(1, timeoutMs));
      return socket;
    } catch (IOException ex) {
      try {
        socket.close();
      } catch (IOException ignored) {
        // best effort
      }
      throw ex;
    }
  }

  /** Sends one length-prefixed query on an open TCP socket and reads one length-prefixed reply. */
  public static byte[] queryTcp(Socket socket, byte[] query) throws IOException {
    OutputStream output = socket.getOutputStream();
    output.write((query.length >> 8) & 0xff);
    output.write(query.length & 0xff);
    output.write(query);
    output.flush();
    return readTcpMessage(socket.getInputStream());
  }

  /** Reads one length-prefixed DNS message from a TCP stream. */
  public static byte[] readTcpMessage(InputStream input) throws IOException {
    byte[] lengthBytes = readFully(input, 2);
    int length = ((lengthBytes[0] & 0xff) << 8) | (lengthBytes[1] & 0xff);
    if (length < 12) {
      throw new IOException("DNS response too short (" + length + " bytes)");
    }
    return readFully(input, length);
  }

  private static byte[] readFully(InputStream input, int length) throws IOException {
    byte[] buffer = new byte[length];
    int total = 0;
    while (total < length) {
      int read = input.read(buffer, total, length - total);
      if (read < 0) {
        throw new IOException("connection closed by DNS server");
      }
      total += read;
    }
    return buffer;
  }
}
