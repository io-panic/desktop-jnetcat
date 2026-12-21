package com.ioleak.jnetcat.util;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Reverse DNS helper: turns an IP literal into its {@code in-addr.arpa}/{@code ip6.arpa} query name
 * ({@code --jn-dns PTR 10.0.0.5}, automatic PTR lookups). Host names and names already in the
 * {@code .arpa} zones are returned unchanged.
 */
public final class ReverseName {

  private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
  private static final Pattern IPV6_CHARS = Pattern.compile("[0-9a-fA-F:.]+");
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private ReverseName() {}

  /** True when {@code text} is an IPv4 or IPv6 literal (no DNS lookup is performed). */
  public static boolean isIpLiteral(String text) {
    return parseLiteral(text) != null;
  }

  /**
   * DNS query name for a PTR lookup: IPv4 literals become {@code d.c.b.a.in-addr.arpa}, IPv6
   * literals the 32 reversed nibbles under {@code ip6.arpa}; any other value is returned trimmed.
   */
  public static String toQueryName(String text) {
    String value = text == null ? "" : text.trim();
    InetAddress address = parseLiteral(value);
    if (address == null) {
      return value;
    }
    return toArpa(address);
  }

  /** PTR name of an address: {@code d.c.b.a.in-addr.arpa} or the nibbles under {@code ip6.arpa}. */
  public static String toArpa(InetAddress address) {
    byte[] bytes = address.getAddress();
    StringBuilder name = new StringBuilder(bytes.length * 4 + 16);
    if (bytes.length == 4) {
      for (int index = bytes.length - 1; index >= 0; index--) {
        name.append(bytes[index] & 0xff).append('.');
      }
      return name.append("in-addr.arpa").toString();
    }
    for (int index = bytes.length - 1; index >= 0; index--) {
      int value = bytes[index] & 0xff;
      name.append(HEX[value & 0x0f]).append('.').append(HEX[(value >> 4) & 0x0f]).append('.');
    }
    return name.append("ip6.arpa").toString();
  }

  private static InetAddress parseLiteral(String text) {
    if (text == null) {
      return null;
    }
    String value = text.trim();
    if (value.startsWith("[") && value.endsWith("]") && value.length() > 2) {
      value = value.substring(1, value.length() - 1);
    }
    if (value.isEmpty()) {
      return null;
    }
    if (value.indexOf(':') >= 0) {
      // A value with a colon is never looked up in DNS: only valid IPv6 literals are accepted
      if (!IPV6_CHARS.matcher(value).matches()) {
        return null;
      }
      try {
        return InetAddress.getByName(value);
      } catch (UnknownHostException ex) {
        return null;
      }
    }
    if (!IPV4.matcher(value).matches()) {
      return null;
    }
    String[] parts = value.split("\\.");
    byte[] bytes = new byte[4];
    for (int index = 0; index < 4; index++) {
      int octet = Integer.parseInt(parts[index]);
      if (octet > 255) {
        return null;
      }
      bytes[index] = (byte) octet;
    }
    try {
      return InetAddress.getByAddress(bytes);
    } catch (UnknownHostException ex) {
      return null;
    }
  }
}
