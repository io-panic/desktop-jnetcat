package com.ioleak.jnetcat.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HostPortTest {

  @Test
  void parse_hostAndPort() {
    HostPort.Endpoint endpoint = HostPort.parse("proxy.local:8080", "--proxy");

    assertEquals("proxy.local", endpoint.host());
    assertEquals(8080, endpoint.port());
  }

  @Test
  void parse_ipv6MustBeBracketed() {
    HostPort.Endpoint endpoint = HostPort.parse("[::1]:1080", "--proxy");

    assertEquals("::1", endpoint.host());
    assertEquals(1080, endpoint.port());
  }

  @Test
  void parse_invalidValues_throw() {
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("noport", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse(":8080", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("host:", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("host:0", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("host:70000", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("host:abc", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("a:b:c", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse("[::1]", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse(" ", "--proxy"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parse(null, "--proxy"));
  }

  @Test
  void parsePort_outOfRange_throws() {
    assertEquals(1, HostPort.parsePort("1", "--x"));
    assertEquals(65535, HostPort.parsePort("65535", "--x"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parsePort("0", "--x"));
    assertThrows(IllegalArgumentException.class, () -> HostPort.parsePort("abc", "--x"));
  }
}
