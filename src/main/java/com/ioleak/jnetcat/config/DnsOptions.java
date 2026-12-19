package com.ioleak.jnetcat.config;

import java.util.ArrayList;
import java.util.List;

/**
 * DNS query options ({@code --jn-dns <type>}, {@code --jn-dns-server <host[:port]>}): one-shot
 * queries of the given names (positional arguments) against a DNS server. Without {@code
 * --jn-dns-server} the system resolver address is used ({@code /etc/resolv.conf} on Unix, the
 * Windows registry on Windows).
 */
public record DnsOptions(
    DnsRecordType type, String serverHost, Integer serverPort, List<String> names) {

  /** Parsed {@code --jn-dns-server} value: host and optional port (default 53). */
  public record Server(String host, Integer port) {}

  public DnsOptions {
    names = List.copyOf(cleanNames(names));
    if (serverHost != null) {
      serverHost = serverHost.trim();
      if (serverHost.isEmpty()) {
        serverHost = null;
      }
    }
    if (serverHost == null) {
      serverPort = null;
    }
    if (serverPort != null && (serverPort < 1 || serverPort > 65535)) {
      throw new IllegalArgumentException(
          "DNS server port must be between 1 and 65535 (got " + serverPort + ")");
    }
  }

  public static DnsOptions defaults() {
    return new DnsOptions(null, null, null, List.of());
  }

  /** True when any DNS-only option is set (used to reject them outside DNS mode). */
  public boolean hasOptions() {
    return type != null || serverHost != null || serverPort != null || !names.isEmpty();
  }

  private static List<String> cleanNames(List<String> values) {
    if (values == null) {
      return List.of();
    }
    List<String> result = new ArrayList<>();
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        result.add(value.trim());
      }
    }
    return List.copyOf(result);
  }

  /**
   * Parses a {@code --jn-dns-server} value: {@code host}, {@code host:port} or {@code [ipv6]:port}.
   * The port defaults to 53 when omitted.
   *
   * @throws IllegalArgumentException when the value is malformed
   */
  public static Server parseServer(String text) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("--jn-dns-server requires a host or host:port value");
    }
    String value = text.trim();
    if (value.startsWith("[")) {
      int close = value.indexOf(']');
      if (close <= 1 || close + 2 > value.length() || value.charAt(close + 1) != ':') {
        throw new IllegalArgumentException(
            "Invalid --jn-dns-server value '" + text + "' (expected [ipv6]:port)");
      }
      return new Server(
          value.substring(1, close).trim(), parsePort(value.substring(close + 2), text));
    }
    int firstColon = value.indexOf(':');
    int lastColon = value.lastIndexOf(':');
    if (firstColon < 0) {
      return new Server(value, null);
    }
    if (firstColon == lastColon) {
      String host = value.substring(0, firstColon).trim();
      if (host.isEmpty()) {
        throw new IllegalArgumentException(
            "Invalid --jn-dns-server value '" + text + "' (empty host)");
      }
      return new Server(host, parsePort(value.substring(firstColon + 1), text));
    }
    // Several colons: IPv6 literal without a port
    return new Server(value, null);
  }

  private static int parsePort(String portText, String text) {
    if (portText == null || !portText.trim().matches("\\d{1,5}")) {
      throw new IllegalArgumentException(
          "Invalid port in --jn-dns-server value '"
              + text
              + "' (expected a number between 1 and 65535)");
    }
    int port = Integer.parseInt(portText.trim());
    if (port < 1 || port > 65535) {
      throw new IllegalArgumentException(
          "Invalid port in --jn-dns-server value '"
              + text
              + "': "
              + port
              + " (expected a number between 1 and 65535)");
    }
    return port;
  }
}
