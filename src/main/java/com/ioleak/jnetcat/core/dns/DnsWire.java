package com.ioleak.jnetcat.core.dns;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Minimal DNS wire codec for {@code --jn-dns}: encodes one question ({@code RD} set) and decodes
 * response messages (header, answers, authority, additional) with name decompression. RDATA of the
 * supported types (A, AAAA, NS, CNAME, PTR, MX, TXT, SOA) is rendered to text; other types are
 * shown as hex.
 */
public final class DnsWire {

  /** One resource record. */
  public record Record(String name, int type, int recordClass, int ttl, String data) {}

  /** Decoded response message. */
  public record Message(
      int id,
      boolean truncated,
      int rcode,
      List<Record> answers,
      List<Record> authority,
      List<Record> additional) {

    public Message {
      answers = answers == null ? List.of() : List.copyOf(answers);
      authority = authority == null ? List.of() : List.copyOf(authority);
      additional = additional == null ? List.of() : List.copyOf(additional);
    }

    /** Number of records across every section. */
    public int recordCount() {
      return answers.size() + authority.size() + additional.size();
    }
  }

  private static final int MAX_POINTER_JUMPS = 128;
  private static final int MAX_NAME_LENGTH = 255;

  private DnsWire() {}

  /**
   * Encodes a standard recursive query for {@code name} and {@code qtype}.
   *
   * @throws IllegalArgumentException when the name is empty, a label is longer than 63 bytes or the
   *     full name exceeds 255 bytes
   */
  public static byte[] encodeQuery(int id, String name, int qtype) {
    ByteArrayOutputStream out = new ByteArrayOutputStream(64);
    out.write((id >> 8) & 0xff);
    out.write(id & 0xff);
    out.write(0x01); // RD = 1
    out.write(0x00);
    out.write(0x00); // QDCOUNT = 1
    out.write(0x01);
    out.write(0x00); // ANCOUNT = 0
    out.write(0x00);
    out.write(0x00); // NSCOUNT = 0
    out.write(0x00);
    out.write(0x00); // ARCOUNT = 0
    out.write(0x00);
    encodeName(out, name);
    out.write((qtype >> 8) & 0xff);
    out.write(qtype & 0xff);
    out.write(0x00); // QCLASS = IN
    out.write(0x01);
    return out.toByteArray();
  }

  private static void encodeName(ByteArrayOutputStream out, String name) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("DNS name must not be empty");
    }
    String value = name.trim();
    if (value.equals(".")) {
      out.write(0);
      return;
    }
    while (value.endsWith(".")) {
      value = value.substring(0, value.length() - 1);
    }
    if (value.isEmpty()) {
      out.write(0);
      return;
    }
    byte[] encoded = value.getBytes(StandardCharsets.ISO_8859_1);
    if (encoded.length > MAX_NAME_LENGTH - 1) {
      throw new IllegalArgumentException("DNS name too long: '" + name + "'");
    }
    int total = 1;
    for (String label : value.split("\\.", -1)) {
      if (label.isEmpty()) {
        throw new IllegalArgumentException(
            "Invalid DNS name '" + name + "' (empty label between two dots)");
      }
      if (label.equals(".")) {
        continue;
      }
      byte[] bytes = label.getBytes(StandardCharsets.ISO_8859_1);
      if (bytes.length > 63) {
        throw new IllegalArgumentException(
            "DNS label too long (" + bytes.length + " bytes): '" + label + "'");
      }
      total += 1 + bytes.length;
      if (total > MAX_NAME_LENGTH) {
        throw new IllegalArgumentException("DNS name too long: '" + name + "'");
      }
      out.write(bytes.length);
      out.writeBytes(bytes);
    }
    out.write(0);
  }

  /**
   * Decodes a DNS response message.
   *
   * @throws IOException when the message is malformed or truncated
   */
  public static Message decode(byte[] data) throws IOException {
    if (data == null || data.length < 12) {
      throw new IOException(
          "DNS response too short (" + (data == null ? 0 : data.length) + " bytes)");
    }
    Cursor cursor = new Cursor(data);
    int id = cursor.u16();
    int flags = cursor.u16();
    int questionCount = cursor.u16();
    int answerCount = cursor.u16();
    int authorityCount = cursor.u16();
    int additionalCount = cursor.u16();
    for (int index = 0; index < questionCount; index++) {
      cursor.name();
      cursor.u16();
      cursor.u16();
    }
    List<Record> answers = readSection(cursor, answerCount);
    List<Record> authority = readSection(cursor, authorityCount);
    List<Record> additional = readSection(cursor, additionalCount);
    return new Message(id, (flags & 0x0200) != 0, flags & 0x0f, answers, authority, additional);
  }

  private static List<Record> readSection(Cursor cursor, int count) throws IOException {
    List<Record> records = new ArrayList<>(Math.min(count, 64));
    for (int index = 0; index < count; index++) {
      records.add(readRecord(cursor));
    }
    return records;
  }

  private static Record readRecord(Cursor cursor) throws IOException {
    String name = cursor.name();
    int type = cursor.u16();
    int recordClass = cursor.u16();
    long ttl = cursor.u32();
    int rdataLength = cursor.u16();
    int rdataStart = cursor.position();
    if (rdataStart + rdataLength > cursor.length()) {
      throw new IOException("Truncated DNS record data");
    }
    String data = readRdata(cursor, type, rdataStart, rdataLength);
    cursor.seek(rdataStart + rdataLength);
    return new Record(name, type, recordClass, (int) Math.min(Integer.MAX_VALUE, ttl), data);
  }

  private static String readRdata(Cursor cursor, int type, int start, int length)
      throws IOException {
    switch (type) {
      case 1 -> {
        if (length != 4) {
          return cursor.hex(start, length);
        }
        return InetAddress.getByAddress(cursor.slice(start, length)).getHostAddress();
      }
      case 28 -> {
        if (length != 16) {
          return cursor.hex(start, length);
        }
        return InetAddress.getByAddress(cursor.slice(start, length)).getHostAddress();
      }
      case 2, 5, 12 -> {
        return cursor.name();
      }
      case 15 -> {
        int preference = cursor.u16();
        String exchange = cursor.name();
        return preference + " " + exchange;
      }
      case 16 -> {
        return readTxt(cursor, start, length);
      }
      case 6 -> {
        String mname = cursor.name();
        String rname = cursor.name();
        long serial = cursor.u32();
        long refresh = cursor.u32();
        long retry = cursor.u32();
        long expire = cursor.u32();
        long minimum = cursor.u32();
        return mname + " " + rname + " " + serial + " " + refresh + " " + retry + " " + expire + " "
            + minimum;
      }
      default -> {
        return cursor.hex(start, length);
      }
    }
  }

  private static String readTxt(Cursor cursor, int start, int length) throws IOException {
    int end = start + length;
    StringBuilder text = new StringBuilder();
    while (cursor.position() < end) {
      int partLength = cursor.u8();
      if (partLength > end - cursor.position()) {
        throw new IOException("Truncated DNS TXT record");
      }
      byte[] part = cursor.bytes(partLength);
      if (text.length() > 0) {
        text.append(' ');
      }
      text.append('"');
      for (byte value : part) {
        int unsigned = value & 0xff;
        if (unsigned == '"' || unsigned == '\\') {
          text.append('\\').append((char) unsigned);
        } else if (unsigned >= 0x20 && unsigned < 0x7f) {
          text.append((char) unsigned);
        } else {
          text.append(String.format("\\%03d", unsigned));
        }
      }
      text.append('"');
    }
    return text.toString();
  }

  /** Text for an RCODE value. */
  public static String rcodeText(int rcode) {
    return switch (rcode) {
      case 0 -> "NOERROR";
      case 1 -> "FORMERR";
      case 2 -> "SERVFAIL";
      case 3 -> "NXDOMAIN";
      case 4 -> "NOTIMP";
      case 5 -> "REFUSED";
      case 6 -> "YXDOMAIN";
      case 7 -> "YXRRSET";
      case 8 -> "NXRRSET";
      case 9 -> "NOTAUTH";
      case 10 -> "NOTZONE";
      default -> "RCODE" + rcode;
    };
  }

  /** Record type mnemonic, {@code TYPE<n>} for unknown codes. */
  public static String typeName(int type) {
    return switch (type) {
      case 1 -> "A";
      case 2 -> "NS";
      case 5 -> "CNAME";
      case 6 -> "SOA";
      case 12 -> "PTR";
      case 15 -> "MX";
      case 16 -> "TXT";
      case 28 -> "AAAA";
      case 252 -> "AXFR";
      case 255 -> "ANY";
      default -> "TYPE" + type;
    };
  }

  /** Class mnemonic, {@code CLASS<n>} for unknown codes. */
  public static String className(int recordClass) {
    return switch (recordClass) {
      case 1 -> "IN";
      case 3 -> "CH";
      case 4 -> "HS";
      default -> "CLASS" + recordClass;
    };
  }

  private static final class Cursor {

    private final byte[] data;
    private int position;

    private Cursor(byte[] data) {
      this.data = data;
    }

    int position() {
      return position;
    }

    int length() {
      return data.length;
    }

    void seek(int position) {
      this.position = position;
    }

    int u8() throws IOException {
      if (position >= data.length) {
        throw new IOException("Truncated DNS response");
      }
      return data[position++] & 0xff;
    }

    int u16() throws IOException {
      return (u8() << 8) | u8();
    }

    long u32() throws IOException {
      return ((long) u16() << 16) | u16();
    }

    byte[] slice(int start, int length) throws IOException {
      if (start < 0 || length < 0 || start + length > data.length) {
        throw new IOException("Truncated DNS response");
      }
      return Arrays.copyOfRange(data, start, start + length);
    }

    byte[] bytes(int length) throws IOException {
      byte[] result = slice(position, length);
      position += length;
      return result;
    }

    String hex(int start, int length) throws IOException {
      return HexFormat.of().formatHex(slice(start, length));
    }

    String name() throws IOException {
      StringBuilder result = new StringBuilder();
      int saved = position;
      int jumps = 0;
      boolean jumped = false;
      int total = 0;
      while (true) {
        if (position >= data.length) {
          throw new IOException("Truncated DNS name");
        }
        int length = data[position++] & 0xff;
        if (length == 0) {
          break;
        }
        if ((length & 0xc0) == 0xc0) {
          if (position >= data.length) {
            throw new IOException("Truncated DNS name pointer");
          }
          int pointer = ((length & 0x3f) << 8) | (data[position++] & 0xff);
          if (!jumped) {
            saved = position;
            jumped = true;
          }
          jumps++;
          if (jumps > MAX_POINTER_JUMPS) {
            throw new IOException("DNS name compression loop");
          }
          if (pointer >= data.length) {
            throw new IOException("Invalid DNS name pointer");
          }
          position = pointer;
          continue;
        }
        if ((length & 0xc0) != 0) {
          throw new IOException("Invalid DNS label length byte 0x" + Integer.toHexString(length));
        }
        if (position + length > data.length) {
          throw new IOException("Truncated DNS label");
        }
        total += length + 1;
        if (total > MAX_NAME_LENGTH) {
          throw new IOException("DNS name too long");
        }
        if (result.length() > 0) {
          result.append('.');
        }
        result.append(new String(data, position, length, StandardCharsets.ISO_8859_1));
        position += length;
      }
      if (jumped) {
        position = saved;
      }
      return result.length() == 0 ? "." : result.toString();
    }
  }
}
