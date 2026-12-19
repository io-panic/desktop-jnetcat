package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

class AddressResolverTest {

  @Test
  void resolveDestination_ipv4Literal() throws Exception {
    InetAddress address = AddressResolver.resolveDestination("127.0.0.1", AddressFamily.ANY, true);

    assertEquals("127.0.0.1", address.getHostAddress());
    assertInstanceOf(Inet4Address.class, address);
  }

  @Test
  void resolveDestination_ipv6Literal() throws Exception {
    InetAddress address = AddressResolver.resolveDestination("::1", AddressFamily.ANY, true);

    assertInstanceOf(Inet6Address.class, address);
    assertTrue(address.isLoopbackAddress());
  }

  @Test
  void resolveDestination_nodnsRefusesHostname() {
    UnknownHostException ex =
        assertThrows(
            UnknownHostException.class,
            () -> AddressResolver.resolveDestination("localhost", AddressFamily.ANY, false));

    assertTrue(ex.getMessage().contains("-n"), ex.getMessage());
  }

  @Test
  void resolveDestination_nodnsAcceptsLiteral() throws Exception {
    assertEquals(
        "127.0.0.1",
        AddressResolver.resolveDestination("127.0.0.1", AddressFamily.IPV4, false)
            .getHostAddress());
  }

  @Test
  void resolveDestination_familyMismatch_throws() {
    assertThrows(
        UnknownHostException.class,
        () -> AddressResolver.resolveDestination("127.0.0.1", AddressFamily.IPV6, false));
    assertThrows(
        UnknownHostException.class,
        () -> AddressResolver.resolveDestination("::1", AddressFamily.IPV4, false));
  }

  @Test
  void resolveDestination_blankHost_throws() {
    assertThrows(
        UnknownHostException.class,
        () -> AddressResolver.resolveDestination(" ", AddressFamily.ANY, true));
  }

  @Test
  void resolveLocal_nullHost_returnsWildcardOfFamily() throws Exception {
    InetAddress ipv4 = AddressResolver.resolveLocal(null, AddressFamily.IPV4, true);
    InetAddress ipv6 = AddressResolver.resolveLocal(null, AddressFamily.IPV6, true);
    InetAddress any = AddressResolver.resolveLocal("", AddressFamily.ANY, true);

    assertInstanceOf(Inet4Address.class, ipv4);
    assertTrue(ipv4.isAnyLocalAddress());
    assertInstanceOf(Inet6Address.class, ipv6);
    assertTrue(ipv6.isAnyLocalAddress());
    assertInstanceOf(Inet4Address.class, any);
    assertTrue(any.isAnyLocalAddress());
  }

  @Test
  void resolveLocal_literal_resolves() throws Exception {
    InetAddress address = AddressResolver.resolveLocal("127.0.0.1", AddressFamily.IPV4, false);

    assertEquals("127.0.0.1", address.getHostAddress());
  }

  @Test
  void matches_filtersByFamily() throws Exception {
    InetAddress ipv4 = InetAddress.getByName("127.0.0.1");
    InetAddress ipv6 = InetAddress.getByName("::1");

    assertTrue(AddressResolver.matches(ipv4, AddressFamily.ANY));
    assertTrue(AddressResolver.matches(ipv4, AddressFamily.IPV4));
    assertTrue(AddressResolver.matches(ipv6, AddressFamily.IPV6));
    assertTrue(!AddressResolver.matches(ipv4, AddressFamily.IPV6));
    assertTrue(!AddressResolver.matches(ipv6, AddressFamily.IPV4));
  }
}
