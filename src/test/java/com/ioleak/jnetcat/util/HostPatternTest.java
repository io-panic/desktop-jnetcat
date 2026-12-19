package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

class HostPatternTest {

  private static InetAddress ip(String literal) throws UnknownHostException {
    return InetAddress.getByName(literal);
  }

  @Test
  void parse_wildcard_matchesEverything() throws Exception {
    HostPattern pattern = HostPattern.parse("*", false);

    assertTrue(pattern.isAny());
    assertTrue(pattern.matches(ip("127.0.0.1")));
    assertTrue(pattern.matches(ip("::1")));
  }

  @Test
  void parse_ipv4Literal_matchesOnlyThatAddress() throws Exception {
    HostPattern pattern = HostPattern.parse("10.0.0.1", false);

    assertTrue(pattern.matches(ip("10.0.0.1")));
    assertFalse(pattern.matches(ip("10.0.0.2")));
    assertFalse(pattern.matches(ip("::1")));
  }

  @Test
  void parse_ipv4Cidr_matchesSubnet() throws Exception {
    HostPattern pattern = HostPattern.parse("10.0.0.0/8", false);

    assertTrue(pattern.matches(ip("10.1.2.3")));
    assertTrue(pattern.matches(ip("10.255.255.255")));
    assertFalse(pattern.matches(ip("11.0.0.1")));
  }

  @Test
  void parse_ipv4Cidr_hostBitsAreIgnored() throws Exception {
    HostPattern pattern = HostPattern.parse("192.168.1.5/24", false);

    assertTrue(pattern.matches(ip("192.168.1.200")));
    assertFalse(pattern.matches(ip("192.168.2.1")));
  }

  @Test
  void parse_fullAndZeroPrefixes() throws Exception {
    HostPattern exact = HostPattern.parse("127.0.0.1/32", false);
    assertTrue(exact.matches(ip("127.0.0.1")));
    assertFalse(exact.matches(ip("127.0.0.2")));

    HostPattern all = HostPattern.parse("0.0.0.0/0", false);
    assertTrue(all.matches(ip("203.0.113.5")));
    assertFalse(all.matches(ip("::1")));
  }

  @Test
  void parse_ipv6Cidr_matchesPrefixOnly() throws Exception {
    HostPattern pattern = HostPattern.parse("fd00::/8", false);

    assertTrue(pattern.matches(ip("fd12:3456::1")));
    assertFalse(pattern.matches(ip("fe80::1")));
    assertFalse(pattern.matches(ip("10.0.0.1")));
  }

  @Test
  void parse_hostname_resolvedWhenDnsAllowed() throws Exception {
    HostPattern pattern = HostPattern.parse("localhost", true);

    assertTrue(pattern.matches(ip("127.0.0.1")) || pattern.matches(ip("::1")));
  }

  @Test
  void parse_hostname_rejectedWhenDnsDisabled() {
    UnknownHostException ex =
        assertThrows(UnknownHostException.class, () -> HostPattern.parse("localhost", false));

    assertTrue(ex.getMessage().contains("-n"), ex.getMessage());
  }

  @Test
  void parse_invalidPatterns_throw() {
    assertThrows(UnknownHostException.class, () -> HostPattern.parse("example.invalid/24", false));
    assertThrows(IllegalArgumentException.class, () -> HostPattern.parse("10.0.0.0/33", false));
    assertThrows(IllegalArgumentException.class, () -> HostPattern.parse("10.0.0.0/x", false));
    assertThrows(IllegalArgumentException.class, () -> HostPattern.parse(" ", false));
  }
}
