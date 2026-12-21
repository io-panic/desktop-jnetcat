package com.ioleak.jnetcat.core.dns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import com.ioleak.jnetcat.config.DnsOptions;
import com.ioleak.jnetcat.testsupport.DnsTestServer;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReverseLookupTest {

  private static InetAddress address(String literal) throws Exception {
    return InetAddress.getByName(literal);
  }

  private static ReverseLookup lookupFor(DnsTestServer dns) {
    return ReverseLookup.forConfig(
        new DnsOptions(List.of(), "127.0.0.1", dns.port(), List.of()),
        AddressFamily.ANY,
        true,
        500);
  }

  @Test
  void resolveAll_withConfiguredServer_usesPtrOverTheWireClient() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "5.0.0.10.in-addr.arpa",
          12,
          DnsTestServer.response(
              "5.0.0.10.in-addr.arpa",
              12,
              0,
              false,
              DnsTestServer.rrPointer(12, 600, DnsTestServer.name("host.corp.local"))));

      Map<InetAddress, String> result = lookupFor(dns).resolveAll(List.of(address("10.0.0.5")));

      assertEquals("host.corp.local", result.get(address("10.0.0.5")));
    }
  }

  @Test
  void resolveAll_unknownPtr_isMappedToNull() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      Map<InetAddress, String> result = lookupFor(dns).resolveAll(List.of(address("10.0.0.6")));

      assertTrue(result.containsKey(address("10.0.0.6")));
      assertNull(result.get(address("10.0.0.6")));
    }
  }

  @Test
  void resolveAll_emptyInput_returnsEmptyMapWithoutQuerying() {
    ReverseLookup lookup =
        ReverseLookup.forConfig(
            new DnsOptions(List.of(), "127.0.0.1", 1, List.of()), AddressFamily.ANY, true, 100);

    assertTrue(lookup.resolveAll(List.of()).isEmpty());
  }
}
