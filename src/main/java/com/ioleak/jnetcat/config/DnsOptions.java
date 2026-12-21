package com.ioleak.jnetcat.config;

import java.util.ArrayList;
import java.util.List;

/**
 * DNS query options ({@code --jn-dns [type]}, {@code --jn-dns-server <host[:port]>}, {@code
 * --jn-dns-servers}): one-shot queries of the given names (positional arguments) against a DNS
 * server. An empty type list selects the automatic resolution: IP literals are looked up with
 * {@code PTR} ({@code in-addr.arpa}/{@code ip6.arpa}), host names with {@code A} and {@code AAAA}.
 * Without {@code --jn-dns-server} the system resolver address is used ({@code /etc/resolv.conf} on
 * Unix, the Windows registry on Windows).
 */
public record DnsOptions(
    List<DnsRecordType> types,
    String serverHost,
    Integer serverPort,
    List<String> names,
    boolean showServers) {

  /** Parsed {@code --jn-dns-server} value: host and optional port (default 53). */
  public record Server(String host, Integer port) {}

  /** Options without {@code --jn-dns-servers}. */
  public DnsOptions(
      List<DnsRecordType> types, String serverHost, Integer serverPort, List<String> names) {
    this(types, serverHost, serverPort, names, false);
  }

  public DnsOptions {
    types = types == null ? List.of() : List.copyOf(types);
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
    return new DnsOptions(List.of(), null, null, List.of());
  }

  /** True when no record type was given: IP literals resolve to PTR, host names to A + AAAA. */
  public boolean auto() {
    return types.isEmpty();
  }

  /** True when any DNS-only option is set (used to reject them outside DNS mode). */
  public boolean hasOptions() {
    return !types.isEmpty()
        || serverHost != null
        || serverPort != null
        || !names.isEmpty()
        || showServers;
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
