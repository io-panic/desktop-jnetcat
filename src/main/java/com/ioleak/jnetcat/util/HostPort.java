package com.ioleak.jnetcat.util;

/**
 * Parses {@code host:port} and {@code [ipv6]:port} specifications. Host names and IPv4 literals use
 * {@code host:port}; IPv6 literals must be bracketed.
 */
public final class HostPort {

  public record Endpoint(String host, int port) {}

  private HostPort() {}

  /** Parses {@code host:port} or {@code [ipv6]:port}; the host is required and non-empty. */
  public static Endpoint parse(String text, String option) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException(option + " requires a host:port value");
    }
    String value = text.trim();

    String host;
    String portText;
    if (value.startsWith("[")) {
      int close = value.indexOf(']');
      if (close <= 1 || close + 2 > value.length() || value.charAt(close + 1) != ':') {
        throw new IllegalArgumentException(
            "Invalid " + option + " value '" + text + "' (expected [ipv6]:port)");
      }
      host = value.substring(1, close);
      portText = value.substring(close + 2);
    } else {
      int colon = value.lastIndexOf(':');
      if (colon <= 0) {
        throw new IllegalArgumentException(
            "Invalid " + option + " value '" + text + "' (expected host:port)");
      }
      host = value.substring(0, colon);
      portText = value.substring(colon + 1);
      if (host.indexOf(':') >= 0) {
        throw new IllegalArgumentException(
            "Invalid "
                + option
                + " value '"
                + text
                + "' (IPv6 addresses must be bracketed, e.g. [::1]:8080)");
      }
    }

    if (host.isBlank()) {
      throw new IllegalArgumentException(
          "Invalid " + option + " value '" + text + "' (empty host)");
    }
    return new Endpoint(host.trim(), parsePort(portText, option));
  }

  /** Parses a TCP/UDP port in the range 1-65535. */
  public static int parsePort(String text, String option) {
    if (text == null || !text.trim().matches("\\d{1,5}")) {
      throw new IllegalArgumentException(
          "Invalid port for "
              + option
              + ": '"
              + text
              + "' (expected a number between 1 and 65535)");
    }
    int port = Integer.parseInt(text.trim());
    if (port < 1 || port > 65535) {
      throw new IllegalArgumentException(
          "Invalid port for " + option + ": " + port + " (expected a number between 1 and 65535)");
    }
    return port;
  }
}
