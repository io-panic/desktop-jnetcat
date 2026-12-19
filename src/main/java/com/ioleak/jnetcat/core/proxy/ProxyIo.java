package com.ioleak.jnetcat.core.proxy;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** Low-level helpers shared by the proxy client and the proxy server (bounded reads). */
public final class ProxyIo {

  private ProxyIo() {}

  public static byte[] readFully(InputStream input, int length) throws IOException {
    byte[] buffer = new byte[length];
    int total = 0;
    while (total < length) {
      int read = input.read(buffer, total, length - total);
      if (read < 0) {
        throw new EOFException("Connection closed by peer");
      }
      total += read;
    }
    return buffer;
  }

  public static int readByte(InputStream input) throws IOException {
    int value = input.read();
    if (value < 0) {
      throw new EOFException("Connection closed by peer");
    }
    return value;
  }

  /** Reads one CRLF/LF terminated line, bounded; returns {@code null} on EOF before any byte. */
  public static String readLine(InputStream input, int maxLength) throws IOException {
    StringBuilder line = new StringBuilder();
    int value;
    while ((value = input.read()) >= 0) {
      if (value == '\n') {
        int length = line.length();
        if (length > 0 && line.charAt(length - 1) == '\r') {
          line.setLength(length - 1);
        }
        return line.toString();
      }
      line.append((char) value);
      if (line.length() > maxLength) {
        throw new IOException("Line too long");
      }
    }
    return line.length() == 0 ? null : line.toString();
  }

  public static void writeAscii(OutputStream output, String text) throws IOException {
    output.write(text.getBytes(StandardCharsets.US_ASCII));
    output.flush();
  }

  /** Brackets IPv6 literals for use in an HTTP authority or {@code Host} header. */
  public static String hostForUrl(String host) {
    String value = host == null ? "" : host.trim();
    if (value.contains(":") && !value.startsWith("[")) {
      return "[" + value + "]";
    }
    return value;
  }

  public static String basicAuth(String username, String password) {
    return Base64.getEncoder()
        .encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
  }

  public static boolean constantTimeEquals(String first, String second) {
    if (first == null || second == null) {
      return false;
    }
    return MessageDigest.isEqual(
        first.getBytes(StandardCharsets.UTF_8), second.getBytes(StandardCharsets.UTF_8));
  }
}
