package com.ioleak.jnetcat.config;

import java.util.Locale;

/**
 * Proxy protocols supported by JNetcat (outbound {@code --proxy} and inbound {@code
 * --jn-proxy-server}).
 */
public enum ProxyType {

  /** HTTP {@code CONNECT} tunnel. */
  HTTP,
  /** SOCKS5 ({@code CONNECT} command only). */
  SOCKS5;

  /**
   * Parses a proxy type name (case-insensitive, surrounding spaces ignored). SOCKS4 is explicitly
   * rejected.
   *
   * @throws IllegalArgumentException with a message naming the invalid value and the accepted ones
   */
  public static ProxyType parse(String value) {
    String candidate = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return switch (candidate) {
      case "http" -> HTTP;
      case "socks5" -> SOCKS5;
      case "socks4" ->
          throw new IllegalArgumentException(
              "SOCKS4 proxies are not supported by JNetcat (use http or socks5)");
      default -> throw new IllegalArgumentException("'" + value + "' (expected http or socks5)");
    };
  }
}
