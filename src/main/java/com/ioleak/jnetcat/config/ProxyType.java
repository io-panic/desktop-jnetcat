package com.ioleak.jnetcat.config;

/**
 * Proxy protocols supported by JNetcat (outbound {@code --proxy} and inbound {@code
 * --jn-proxy-server}).
 */
public enum ProxyType {

  /** HTTP {@code CONNECT} tunnel. */
  HTTP,
  /** SOCKS5 ({@code CONNECT} command only). */
  SOCKS5
}
