package com.ioleak.jnetcat.core.dns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class DnsSystemConfigTest {

  @Test
  void parseResolvConf_readsNameserversSearchAndDomain() {
    List<String> lines =
        List.of(
            "# generated",
            "; comment",
            "search corp.local lan.local",
            "domain example.org",
            "nameserver 10.0.0.2",
            "nameserver 10.0.0.3 # secondary",
            "options edns0",
            "nameserver");

    DnsSystemConfig.ResolverConfig config =
        DnsSystemConfig.parseResolvConf(Path.of("/etc/resolv.conf"), lines);

    assertEquals(Path.of("/etc/resolv.conf").toString(), config.source());
    assertEquals(List.of("10.0.0.2", "10.0.0.3"), config.addresses());
    assertEquals(List.of("corp.local", "lan.local", "example.org"), config.searchDomains());
    assertEquals(2, config.servers().size());
    assertEquals(DnsSystemConfig.Origin.RESOLV_CONF, config.servers().get(0).origin());
    assertEquals(53, config.servers().get(0).port());
    assertNull(config.servers().get(0).adapter());
  }

  @Test
  void parseResolvConf_withoutNameserver_isEmpty() {
    DnsSystemConfig.ResolverConfig config =
        DnsSystemConfig.parseResolvConf(Path.of("/etc/resolv.conf"), List.of("options edns0"));

    assertTrue(config.isEmpty());
    assertEquals(Path.of("/etc/resolv.conf").toString(), config.source());
  }

  @Test
  void parseRegistryServers_groupsByInterfaceAndMapsAdapterNames() {
    String output =
        "\r\nHKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces\\{11111111-1111-1111-1111-111111111111}\r\n"
            + "    NameServer    REG_SZ    10.0.0.2,10.0.0.3\r\n"
            + "\r\nHKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces\\{22222222-2222-2222-2222-222222222222}\r\n"
            + "    NameServer    REG_SZ    10.0.0.9\r\n";

    List<DnsSystemConfig.Server> servers =
        DnsSystemConfig.parseRegistryServers(
            output,
            "NameServer",
            DnsSystemConfig.Origin.REGISTRY_STATIC,
            guid -> guid.startsWith("{1111") ? "Ethernet" : "Wi-Fi");

    assertEquals(3, servers.size());
    assertEquals("10.0.0.2", servers.get(0).address());
    assertEquals("Ethernet", servers.get(0).adapter());
    assertEquals(DnsSystemConfig.Origin.REGISTRY_STATIC, servers.get(0).origin());
    assertEquals("10.0.0.3", servers.get(1).address());
    assertEquals("Ethernet", servers.get(1).adapter());
    assertEquals("10.0.0.9", servers.get(2).address());
    assertEquals("Wi-Fi", servers.get(2).adapter());
  }

  @Test
  void parseRegistryServers_ignoresOtherValuesAndDeDuplicates() {
    String output =
        "HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Services\\Tcpip\\Parameters\\Interfaces\\{guid}\r\n"
            + "    DhcpNameServer    REG_SZ    192.168.1.1\r\n"
            + "    NameServer    REG_SZ    \r\n"
            + "    NameServer    REG_SZ    10.0.0.2\r\n"
            + "    NameServer    REG_SZ    10.0.0.2\r\n"
            + "    NameServer    REG_SZ    0.0.0.0\r\n";

    List<DnsSystemConfig.Server> servers =
        DnsSystemConfig.parseRegistryServers(
            output, "NameServer", DnsSystemConfig.Origin.REGISTRY_STATIC, guid -> null);

    assertEquals(1, servers.size());
    assertEquals("10.0.0.2", servers.get(0).address());
    assertNull(servers.get(0).adapter());
  }

  @Test
  void parseRegistryServers_emptyOutput_isEmpty() {
    assertTrue(
        DnsSystemConfig.parseRegistryServers(
                "", "NameServer", DnsSystemConfig.Origin.REGISTRY_DHCP, guid -> null)
            .isEmpty());
  }
}
