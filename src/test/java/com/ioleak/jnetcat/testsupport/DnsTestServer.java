package com.ioleak.jnetcat.testsupport;

import com.ioleak.jnetcat.core.dns.DnsWire;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal scripted DNS server for {@code --jn-dns} tests: answers UDP and TCP queries on the same
 * port from a table keyed by {@code name|qtype} (name lower case, no trailing dot), with an
 * NXDOMAIN fallback. Zone transfers ({@code AXFR}) return prepared messages over TCP. Response
 * templates are written with message id 0; the query id is patched in before sending.
 */
public final class DnsTestServer implements AutoCloseable {

  private static final byte[] NXDOMAIN = {0, 0, (byte) 0x81, (byte) 0x83, 0, 0, 0, 0, 0, 0, 0, 0};

  private final DatagramSocket udp;
  private final ServerSocket tcp;
  private final Map<String, byte[]> responses = new ConcurrentHashMap<>();
  private final Map<String, byte[]> tcpResponses = new ConcurrentHashMap<>();
  private final Map<String, List<byte[]>> transfers = new ConcurrentHashMap<>();
  private volatile boolean closed;

  public DnsTestServer() throws IOException {
    InetAddress loopback = InetAddress.getByName("127.0.0.1");
    DatagramSocket createdUdp = null;
    ServerSocket createdTcp = null;
    for (int attempt = 0; attempt < 50 && createdUdp == null; attempt++) {
      ServerSocket candidate = new ServerSocket(0, 20, loopback);
      try {
        DatagramSocket udpCandidate = new DatagramSocket(candidate.getLocalPort(), loopback);
        createdTcp = candidate;
        createdUdp = udpCandidate;
      } catch (IOException ex) {
        candidate.close();
      }
    }
    if (createdTcp == null || createdUdp == null) {
      throw new IOException("Cannot bind a UDP and TCP listener on the same port");
    }
    udp = createdUdp;
    tcp = createdTcp;
    Thread.ofVirtual().name("dns-test-udp").start(this::udpLoop);
    Thread.ofVirtual().name("dns-test-tcp").start(this::tcpLoop);
  }

  /** UDP and TCP port of the server. */
  public int port() {
    return udp.getLocalPort();
  }

  public DnsTestServer answer(String name, int qtype, byte[] responseTemplate) {
    responses.put(key(name, qtype), responseTemplate);
    return this;
  }

  /** TCP-only answer, used to serve the full response after a truncated UDP answer. */
  public DnsTestServer answerTcp(String name, int qtype, byte[] responseTemplate) {
    tcpResponses.put(key(name, qtype), responseTemplate);
    return this;
  }

  public DnsTestServer transfer(String zone, byte[]... messages) {
    transfers.put(key(zone, 252), List.of(messages));
    return this;
  }

  private static String key(String name, int qtype) {
    String normalized = name.toLowerCase(Locale.ROOT);
    while (normalized.endsWith(".")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    return normalized + "|" + qtype;
  }

  private void udpLoop() {
    byte[] buffer = new byte[4096];
    while (!closed) {
      DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
      try {
        udp.receive(packet);
      } catch (IOException ex) {
        return;
      }
      try {
        byte[] query =
            Arrays.copyOfRange(
                packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength());
        byte[] template = responses.getOrDefault(queryKey(query), NXDOMAIN);
        byte[] response = patchId(template, query);
        udp.send(
            new DatagramPacket(response, response.length, packet.getAddress(), packet.getPort()));
      } catch (Exception ignored) {
        // malformed query: no answer
      }
    }
  }

  private void tcpLoop() {
    while (!closed) {
      Socket socket;
      try {
        socket = tcp.accept();
      } catch (IOException ex) {
        return;
      }
      Thread.ofVirtual().name("dns-test-tcp-client").start(() -> handleTcp(socket));
    }
  }

  private void handleTcp(Socket socket) {
    try (Socket client = socket) {
      InputStream input = client.getInputStream();
      OutputStream output = client.getOutputStream();
      byte[] lengthBytes = input.readNBytes(2);
      if (lengthBytes.length < 2) {
        return;
      }
      int length = ((lengthBytes[0] & 0xff) << 8) | (lengthBytes[1] & 0xff);
      byte[] query = input.readNBytes(length);
      if (query.length < length) {
        return;
      }
      String key = queryKey(query);
      List<byte[]> transfer = transfers.get(key);
      if (transfer != null) {
        for (byte[] template : transfer) {
          writeTcpMessage(output, patchId(template, query));
        }
        return;
      }
      byte[] template = tcpResponses.getOrDefault(key, responses.getOrDefault(key, NXDOMAIN));
      writeTcpMessage(output, patchId(template, query));
    } catch (IOException ignored) {
      // client closed
    }
  }

  private static void writeTcpMessage(OutputStream output, byte[] message) throws IOException {
    output.write((message.length >> 8) & 0xff);
    output.write(message.length & 0xff);
    output.write(message);
    output.flush();
  }

  private static byte[] patchId(byte[] template, byte[] query) {
    byte[] response = template.clone();
    response[0] = query[0];
    response[1] = query[1];
    return response;
  }

  private static String queryKey(byte[] query) throws IOException {
    int position = 12;
    StringBuilder name = new StringBuilder();
    while (true) {
      if (position >= query.length) {
        throw new IOException("Truncated query");
      }
      int length = query[position++] & 0xff;
      if (length == 0) {
        break;
      }
      if (name.length() > 0) {
        name.append('.');
      }
      name.append(new String(query, position, length, StandardCharsets.ISO_8859_1));
      position += length;
    }
    int qtype = ((query[position] & 0xff) << 8) | (query[position + 1] & 0xff);
    return key(name.toString(), qtype);
  }

  // ---- response builders (id left at 0; the server patches it) ----

  /** DNS name encoded as uncompressed labels. */
  public static byte[] name(String host) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (String label : host.split("\\.")) {
      if (label.isEmpty()) {
        continue;
      }
      byte[] bytes = label.getBytes(StandardCharsets.ISO_8859_1);
      out.write(bytes.length);
      out.writeBytes(bytes);
    }
    out.write(0);
    return out.toByteArray();
  }

  /** Resource record whose owner is a compression pointer to the question name at offset 12. */
  public static byte[] rrPointer(int type, int ttl, byte[] rdata) {
    return rr(new byte[] {(byte) 0xc0, 0x0c}, type, ttl, rdata);
  }

  /** Resource record with an uncompressed owner name. */
  public static byte[] rr(String owner, int type, int ttl, byte[] rdata) {
    return rr(name(owner), type, ttl, rdata);
  }

  private static byte[] rr(byte[] owner, int type, int ttl, byte[] rdata) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(owner);
    out.write((type >> 8) & 0xff);
    out.write(type & 0xff);
    out.write(0);
    out.write(1);
    out.write((ttl >> 24) & 0xff);
    out.write((ttl >> 16) & 0xff);
    out.write((ttl >> 8) & 0xff);
    out.write(ttl & 0xff);
    out.write((rdata.length >> 8) & 0xff);
    out.write(rdata.length & 0xff);
    out.writeBytes(rdata);
    return out.toByteArray();
  }

  /** Builds a response message echoing the query question and appending raw answer records. */
  public static byte[] response(
      String qname, int qtype, int rcode, boolean truncated, byte[]... answers) {
    byte[] base = DnsWire.encodeQuery(0, qname, qtype);
    int flags = 0x8180 | (rcode & 0x0f) | (truncated ? 0x0200 : 0);
    base[2] = (byte) ((flags >> 8) & 0xff);
    base[3] = (byte) (flags & 0xff);
    base[6] = (byte) ((answers.length >> 8) & 0xff);
    base[7] = (byte) (answers.length & 0xff);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.writeBytes(base);
    for (byte[] answer : answers) {
      out.writeBytes(answer);
    }
    return out.toByteArray();
  }

  @Override
  public void close() {
    closed = true;
    udp.close();
    try {
      tcp.close();
    } catch (IOException ignored) {
      // closing
    }
  }
}
