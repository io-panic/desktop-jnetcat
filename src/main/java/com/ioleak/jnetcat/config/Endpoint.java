package com.ioleak.jnetcat.config;

import java.util.List;

/**
 * Network endpoint: destination host (client/scan) or bind address (listen, {@code null} =
 * wildcard), destination ports and name resolution policy.
 */
public record Endpoint(
    String host, List<PortRange> ports, AddressFamily family, boolean resolveDns) {

  public Endpoint {
    ports = ports == null ? List.of() : List.copyOf(ports);
    family = family == null ? AddressFamily.ANY : family;
  }
}
