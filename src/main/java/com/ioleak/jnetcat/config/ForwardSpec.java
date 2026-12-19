package com.ioleak.jnetcat.config;

import com.ioleak.jnetcat.util.HostPort;

/**
 * One TCP port-forward rule ({@code --jn-forward}): {@code <local>=<host>:<port>} where {@code
 * local} is a port (all interfaces) or {@code addr:port} (IPv6 {@code [addr]:port}). The {@code =}
 * separator is shell-safe on Windows and Unix (no {@code >} redirection).
 */
public record ForwardSpec(String bindHost, int bindPort, String targetHost, int targetPort) {

  public ForwardSpec {
    bindHost = bindHost == null || bindHost.isBlank() ? null : bindHost.trim();
    if (bindPort < 0 || bindPort > 65535) {
      throw new IllegalArgumentException(
          "Forward listen port must be between 0 and 65535 (got " + bindPort + ")");
    }
    if (targetHost == null || targetHost.isBlank()) {
      throw new IllegalArgumentException("Forward target host is required");
    }
    targetHost = targetHost.trim();
    if (targetPort < 1 || targetPort > 65535) {
      throw new IllegalArgumentException(
          "Forward target port must be between 1 and 65535 (got " + targetPort + ")");
    }
  }

  public static ForwardSpec parse(String text) {
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException(
          "Forward specification is required (<local>=<host>:<port>)");
    }
    String value = text.trim();
    int separator = value.indexOf('=');
    if (separator <= 0 || separator == value.length() - 1) {
      throw new IllegalArgumentException(
          "Invalid forward specification '"
              + text
              + "' (expected <local>=<host>:<port>, e.g. 8080=10.0.0.5:80)");
    }

    String local = value.substring(0, separator).trim();
    String remote = value.substring(separator + 1).trim();

    HostPort.Endpoint target;
    try {
      target = HostPort.parse(remote, "--jn-forward");
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(
          "Invalid forward target in '" + text + "': " + ex.getMessage());
    }

    String bindHost;
    int bindPort;
    if (local.matches("\\d{1,5}")) {
      bindHost = null;
      bindPort = HostPort.parsePort(local, "--jn-forward");
    } else {
      HostPort.Endpoint listener;
      try {
        listener = HostPort.parse(local, "--jn-forward");
      } catch (IllegalArgumentException ex) {
        throw new IllegalArgumentException(
            "Invalid forward listen address in '" + text + "': " + ex.getMessage());
      }
      bindHost = listener.host();
      bindPort = listener.port();
    }

    return new ForwardSpec(bindHost, bindPort, target.host(), target.port());
  }

  /** Human readable form used in logs: {@code [bind:]port -> host:port}. */
  public String describe() {
    String local = (bindHost == null ? "" : bracketed(bindHost) + ":") + bindPort;
    return local + " -> " + bracketed(targetHost) + ":" + targetPort;
  }

  private static String bracketed(String host) {
    return host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
  }
}
