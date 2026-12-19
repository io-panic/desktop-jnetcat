package com.ioleak.jnetcat.core.http;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Percent-encoding helpers for URL paths ({@code %XX} in UTF-8; {@code +} stays a plus sign, unlike
 * form encoding).
 */
public final class UrlPaths {

  private static final char[] HEX = "0123456789ABCDEF".toCharArray();

  private UrlPaths() {}

  /**
   * Decodes the {@code %XX} sequences of a raw request path.
   *
   * @throws IllegalArgumentException on a malformed percent escape
   */
  public static String decode(String raw) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
    for (int index = 0; index < raw.length(); index++) {
      char current = raw.charAt(index);
      if (current == '%') {
        if (index + 2 >= raw.length()) {
          throw new IllegalArgumentException("Incomplete percent escape");
        }
        int high = hexValue(raw.charAt(index + 1));
        int low = hexValue(raw.charAt(index + 2));
        if (high < 0 || low < 0) {
          throw new IllegalArgumentException("Invalid percent escape");
        }
        bytes.write((high << 4) | low);
        index += 2;
      } else {
        bytes.write(current & 0xFF);
      }
    }
    return bytes.toString(StandardCharsets.UTF_8);
  }

  /** Encodes a decoded path or file name for an href attribute or a Location header. */
  public static String encodePath(String path) {
    byte[] bytes = path.getBytes(StandardCharsets.UTF_8);
    StringBuilder encoded = new StringBuilder(bytes.length + 8);
    for (byte value : bytes) {
      int octet = value & 0xFF;
      if (isUnreserved(octet) || octet == '/') {
        encoded.append((char) octet);
      } else {
        encoded.append('%').append(HEX[octet >> 4]).append(HEX[octet & 0x0F]);
      }
    }
    return encoded.toString();
  }

  private static boolean isUnreserved(int octet) {
    return (octet >= 'A' && octet <= 'Z')
        || (octet >= 'a' && octet <= 'z')
        || (octet >= '0' && octet <= '9')
        || octet == '-'
        || octet == '.'
        || octet == '_'
        || octet == '~';
  }

  private static int hexValue(char character) {
    if (character >= '0' && character <= '9') {
      return character - '0';
    }
    if (character >= 'a' && character <= 'f') {
      return character - 'a' + 10;
    }
    if (character >= 'A' && character <= 'F') {
      return character - 'A' + 10;
    }
    return -1;
  }
}
