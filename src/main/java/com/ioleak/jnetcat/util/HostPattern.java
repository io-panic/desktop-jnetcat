package com.ioleak.jnetcat.util;

import com.ioleak.jnetcat.config.AddressFamily;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * Peer address pattern: {@code *}, an IP literal, a CIDR block ({@code 10.0.0.0/8}, {@code
 * fd00::/8}) or a host name resolved once when the pattern is created.
 */
public final class HostPattern {

  private final boolean any;
  private final byte[] network;
  private final int prefixBits;
  private final InetAddress[] resolved;

  private HostPattern(boolean any, byte[] network, int prefixBits, InetAddress[] resolved) {
    this.any = any;
    this.network = network;
    this.prefixBits = prefixBits;
    this.resolved = resolved;
  }

  public static HostPattern parse(String value, boolean resolveDns) throws UnknownHostException {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Empty address pattern");
    }

    String pattern = value.trim();
    if (pattern.equals("*")) {
      return new HostPattern(true, null, 0, null);
    }

    int slash = pattern.indexOf('/');
    if (slash >= 0) {
      String addressPart = pattern.substring(0, slash);
      String prefixPart = pattern.substring(slash + 1);

      InetAddress network;
      try {
        network = AddressResolver.resolveDestination(addressPart, AddressFamily.ANY, false);
      } catch (UnknownHostException ex) {
        throw new UnknownHostException("CIDR network address must be numeric in '" + pattern + "'");
      }

      int prefix;
      try {
        prefix = Integer.parseInt(prefixPart);
      } catch (NumberFormatException ex) {
        throw new IllegalArgumentException("Invalid CIDR prefix in '" + pattern + "'");
      }

      int maxBits = network.getAddress().length * 8;
      if (prefix < 0 || prefix > maxBits) {
        throw new IllegalArgumentException(
            "Invalid CIDR prefix in '" + pattern + "' (expected 0-" + maxBits + ")");
      }
      return new HostPattern(false, network.getAddress(), prefix, null);
    }

    InetAddress literal = literalOrNull(pattern);
    if (literal != null) {
      return new HostPattern(false, literal.getAddress(), literal.getAddress().length * 8, null);
    }

    if (!resolveDns) {
      throw new UnknownHostException(
          "Host name '" + pattern + "' cannot be resolved because DNS is disabled (-n)");
    }

    InetAddress[] addresses = InetAddress.getAllByName(pattern);
    if (addresses.length == 0) {
      throw new UnknownHostException("Cannot resolve '" + pattern + "'");
    }
    return new HostPattern(false, null, 0, addresses);
  }

  public boolean isAny() {
    return any;
  }

  public boolean matches(InetAddress address) {
    if (any) {
      return true;
    }
    if (address == null) {
      return false;
    }

    if (resolved != null) {
      for (InetAddress candidate : resolved) {
        if (Arrays.equals(candidate.getAddress(), address.getAddress())) {
          return true;
        }
      }
      return false;
    }

    byte[] bytes = address.getAddress();
    if (bytes.length != network.length) {
      return false;
    }

    int fullBytes = prefixBits / 8;
    int remainingBits = prefixBits % 8;
    for (int index = 0; index < fullBytes; index++) {
      if (bytes[index] != network[index]) {
        return false;
      }
    }
    if (remainingBits > 0) {
      int mask = 0xFF << (8 - remainingBits);
      if ((bytes[fullBytes] & mask) != (network[fullBytes] & mask)) {
        return false;
      }
    }
    return true;
  }

  private static InetAddress literalOrNull(String value) {
    try {
      return AddressResolver.resolveDestination(value, AddressFamily.ANY, false);
    } catch (UnknownHostException ex) {
      return null;
    }
  }
}
