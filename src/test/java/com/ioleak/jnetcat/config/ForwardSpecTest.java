package com.ioleak.jnetcat.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForwardSpecTest {

  @Test
  void parse_bareLocalPort_bindsAllInterfaces() {
    ForwardSpec spec = ForwardSpec.parse("8080=10.0.0.5:80");

    assertNull(spec.bindHost());
    assertEquals(8080, spec.bindPort());
    assertEquals("10.0.0.5", spec.targetHost());
    assertEquals(80, spec.targetPort());
    assertEquals("8080 -> 10.0.0.5:80", spec.describe());
  }

  @Test
  void parse_localAddressAndIpv6() {
    ForwardSpec bind = ForwardSpec.parse("127.0.0.1:8080=example.com:443");
    assertEquals("127.0.0.1", bind.bindHost());
    assertEquals(8080, bind.bindPort());
    assertEquals("example.com", bind.targetHost());
    assertEquals(443, bind.targetPort());
    assertEquals("127.0.0.1:8080 -> example.com:443", bind.describe());

    ForwardSpec ipv6 = ForwardSpec.parse("[::1]:8443=[::1]:443");
    assertEquals("::1", ipv6.bindHost());
    assertEquals(8443, ipv6.bindPort());
    assertEquals("::1", ipv6.targetHost());
    assertEquals(443, ipv6.targetPort());
  }

  @Test
  void parse_invalidSpecs_throw() {
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("8080"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("8080="));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("0=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("70000=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("8080=host"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("8080=host:0"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("8080=:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("1:2:3=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("[::1]=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse("abc=host:80"));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse(null));
    assertThrows(IllegalArgumentException.class, () -> ForwardSpec.parse(" "));
  }

  @Test
  void describe_includesBindHostWhenPresent() {
    assertEquals("[::1]:8080 -> host:80",
            new ForwardSpec("::1", 8080, "host", 80).describe());
  }
}
