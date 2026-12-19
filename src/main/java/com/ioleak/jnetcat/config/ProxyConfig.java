package com.ioleak.jnetcat.config;

/**
 * Proxy settings: outbound proxy for client/scan modes ({@code --proxy}, {@code --proxy-type}) and
 * credentials shared with the inbound proxy server ({@code --proxy-auth}).
 */
public record ProxyConfig(
    ProxyType type, String host, Integer port, String username, String password) {

  public ProxyConfig {
    type = type == null ? ProxyType.HTTP : type;
    if (host != null) {
      host = host.trim();
      if (host.isEmpty()) {
        host = null;
      }
    }
    if (host == null) {
      port = null;
    } else if (port == null || port < 1 || port > 65535) {
      throw new IllegalArgumentException(
          "proxy port must be between 1 and 65535 (got " + port + ")");
    }
    if (username != null && username.isBlank()) {
      username = null;
    }
    if (username == null) {
      password = null;
    } else if (password == null) {
      password = "";
    }
  }

  public static ProxyConfig disabled() {
    return new ProxyConfig(ProxyType.HTTP, null, null, null, null);
  }

  /** True when an outbound proxy is configured. */
  public boolean enabled() {
    return host != null && port != null;
  }

  /** True when credentials are configured (outbound proxy or inbound proxy server). */
  public boolean hasAuth() {
    return username != null;
  }
}
