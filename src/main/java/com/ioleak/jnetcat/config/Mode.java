package com.ioleak.jnetcat.config;

public enum Mode {

  /** One outgoing connection (or proxy chain). */
  CLIENT,
  /** Listening tool: netcat listener, HTTP server or relay handler. */
  SERVER,
  /** Port scan ({@code -z} / nmap subset). */
  SCAN,
  /** TCP port forwarding ({@code --jn-forward}). */
  FORWARD,
  /** SOCKS5 / HTTP CONNECT proxy server ({@code --jn-proxy-server}). */
  PROXY,
  /** One-shot HTTP request ({@code --jn-curl <url>}), curl-like subset. */
  HTTP_CLIENT,
  /** Repeated TCP connect benchmark / watchdog ({@code --jn-ping}). */
  PING,
  /**
   * Local stream filter: hashing, encoding/decoding or file hexdump ({@code --jn-hash}, {@code
   * --jn-encode}, {@code --jn-decode}, {@code --jn-hexdump}).
   */
  FILTER,
  /** One-shot DNS queries ({@code --jn-dns <type> <name...>}). */
  DNS;

  /** True for the modes that bind a listening socket (server, forward, proxy). */
  public boolean isListener() {
    return this == SERVER || this == FORWARD || this == PROXY;
  }
}
