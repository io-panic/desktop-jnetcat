package com.ioleak.jnetcat.config;

import java.util.List;

/**
 * Network endpoint: destination host (client/scan) or bind address (listen, {@code null} =
 * wildcard), destination ports and name resolution policy. With {@link #unix()} the host is a Unix
 * domain socket path instead of a host name or address ({@code -U/--unixsock}).
 */
public record Endpoint(
    String host, List<PortRange> ports, AddressFamily family, boolean resolveDns, boolean unix) {

  public Endpoint(String host, List<PortRange> ports, AddressFamily family, boolean resolveDns) {
    this(host, ports, family, resolveDns, false);
  }

  public Endpoint {
    ports = ports == null ? List.of() : List.copyOf(ports);
    family = family == null ? AddressFamily.ANY : family;
  }
}
