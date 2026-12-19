package com.ioleak.jnetcat.util;

import com.ioleak.jnetcat.config.AddressFamily;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves destination and local addresses according to the {@code -4/-6} address family and the
 * {@code -n} (no DNS) flags.
 */
public final class AddressResolver {

  private static final Pattern IPV4_LITERAL =
      Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");

  private AddressResolver() {}

  /** Resolves a destination host (client / scan). */
  public static InetAddress resolveDestination(
      String host, AddressFamily family, boolean resolveDns) throws UnknownHostException {
    if (host == null || host.isBlank()) {
      throw new UnknownHostException("host is required");
    }
    return resolve(host.trim(), family, resolveDns);
  }

  /** Resolves a local bind address (source address, listen bind); {@code null} host = wildcard. */
  public static InetAddress resolveLocal(String host, AddressFamily family, boolean resolveDns)
      throws UnknownHostException {
    if (host == null || host.isBlank()) {
      return wildcard(family);
    }
    return resolve(host.trim(), family, resolveDns);
  }

  public static InetAddress wildcard(AddressFamily family) throws UnknownHostException {
    return switch (family) {
      case IPV6 -> InetAddress.getByAddress(new byte[16]);
      case ANY, IPV4 -> InetAddress.getByAddress(new byte[4]);
    };
  }

  public static boolean matches(InetAddress address, AddressFamily family) {
    return switch (family) {
      case ANY -> true;
      case IPV4 -> address instanceof Inet4Address;
      case IPV6 -> address instanceof Inet6Address;
    };
  }

  private static InetAddress resolve(String host, AddressFamily family, boolean resolveDns)
      throws UnknownHostException {
    if (!resolveDns) {
      InetAddress literal = parseLiteral(host);
      if (literal == null) {
        throw new UnknownHostException(
            "DNS resolution is disabled (-n) and '" + host + "' is not a numeric address");
      }
      requireFamily(literal, host, family);
      return literal;
    }

    for (InetAddress address : InetAddress.getAllByName(host)) {
      if (matches(address, family)) {
        return address;
      }
    }

    throw new UnknownHostException(
        "No " + family.name().toLowerCase() + " address found for " + host);
  }

  private static void requireFamily(InetAddress address, String host, AddressFamily family)
      throws UnknownHostException {
    if (!matches(address, family)) {
      throw new UnknownHostException(
          "Address '"
              + host
              + "' does not match the requested address family ("
              + family.name().toLowerCase()
              + ")");
    }
  }

  private static InetAddress parseLiteral(String host) {
    Matcher ipv4 = IPV4_LITERAL.matcher(host);
    if (ipv4.matches()) {
      for (int group = 1; group <= 4; group++) {
        if (Integer.parseInt(ipv4.group(group)) > 255) {
          return null;
        }
      }
      try {
        return InetAddress.getByName(host);
      } catch (UnknownHostException ex) {
        return null;
      }
    }

    if (host.contains(":")) {
      try {
        return InetAddress.getByName(host);
      } catch (UnknownHostException ex) {
        return null;
      }
    }

    return null;
  }
}
