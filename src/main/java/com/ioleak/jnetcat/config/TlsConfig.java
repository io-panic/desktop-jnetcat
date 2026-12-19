package com.ioleak.jnetcat.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * TLS options ({@code --ssl*}): certificate/key for the peer, trust file, verification, cipher
 * suites, SNI server name and ALPN protocols.
 */
public record TlsConfig(
    boolean enabled,
    Path certFile,
    Path keyFile,
    Path trustFile,
    boolean verify,
    List<String> ciphers,
    String serverName,
    List<String> alpn,
    boolean info) {

  public TlsConfig(
      boolean enabled,
      Path certFile,
      Path keyFile,
      Path trustFile,
      boolean verify,
      List<String> ciphers,
      String serverName,
      List<String> alpn) {
    this(enabled, certFile, keyFile, trustFile, verify, ciphers, serverName, alpn, false);
  }

  public TlsConfig {
    ciphers = List.copyOf(cleanList(ciphers));
    alpn = List.copyOf(cleanList(alpn));
    serverName = serverName == null || serverName.isBlank() ? null : serverName.trim();
  }

  private static List<String> cleanList(List<String> values) {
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

  public static TlsConfig disabled() {
    return new TlsConfig(false, null, null, null, true, List.of(), null, List.of(), false);
  }

  /** True when a TLS option is set while TLS itself is disabled. */
  public boolean hasOptionsWithoutTls() {
    return !enabled
        && (certFile != null
            || keyFile != null
            || trustFile != null
            || !verify
            || !ciphers.isEmpty()
            || serverName != null
            || !alpn.isEmpty()
            || info);
  }
}
