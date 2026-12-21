package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ReverseNameTest {

  @Test
  void isIpLiteral_acceptsIpv4AndIpv6Only() {
    assertTrue(ReverseName.isIpLiteral("10.0.0.5"));
    assertTrue(ReverseName.isIpLiteral("127.0.0.1"));
    assertTrue(ReverseName.isIpLiteral(" 255.255.255.255 "));
    assertTrue(ReverseName.isIpLiteral("::1"));
    assertTrue(ReverseName.isIpLiteral("2001:db8::1"));
    assertTrue(ReverseName.isIpLiteral("[2001:db8::1]"));
    assertFalse(ReverseName.isIpLiteral("example.com"));
    assertFalse(ReverseName.isIpLiteral("10.0.0.256"));
    assertFalse(ReverseName.isIpLiteral("10.0.0"));
    assertFalse(ReverseName.isIpLiteral("localhost"));
    assertFalse(ReverseName.isIpLiteral("5.0.0.10.in-addr.arpa"));
    assertFalse(ReverseName.isIpLiteral("fe80::1%eth0"));
    assertFalse(ReverseName.isIpLiteral(""));
    assertFalse(ReverseName.isIpLiteral(null));
  }

  @Test
  void toQueryName_convertsIpv4ToInAddrArpa() {
    assertEquals("5.0.0.10.in-addr.arpa", ReverseName.toQueryName("10.0.0.5"));
    assertEquals("1.0.0.127.in-addr.arpa", ReverseName.toQueryName(" 127.0.0.1 "));
  }

  @Test
  void toQueryName_convertsIpv6ToNibblesUnderIp6Arpa() {
    assertEquals("1." + "0.".repeat(31) + "ip6.arpa", ReverseName.toQueryName("::1"));
    assertEquals(
        "1." + "0.".repeat(23) + "8.b.d.0.1.0.0.2.ip6.arpa",
        ReverseName.toQueryName("2001:db8::1"));
  }

  @Test
  void toQueryName_keepsHostNamesAndArpaNames() {
    assertEquals("example.com", ReverseName.toQueryName("example.com"));
    assertEquals("5.0.0.10.in-addr.arpa", ReverseName.toQueryName("5.0.0.10.in-addr.arpa"));
    assertEquals("5.0.0.10.IN-ADDR.ARPA", ReverseName.toQueryName(" 5.0.0.10.IN-ADDR.ARPA "));
  }
}
