package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.AddressFamily;
import java.net.InetAddress;
import java.util.List;
import org.junit.jupiter.api.Test;

class TargetSpecsTest {

  private static List<String> labels(TargetSpecs.Expansion expansion) {
    return expansion.targets().stream().map(TargetSpecs.Target::label).toList();
  }

  @Test
  void expand_ipv4Literal_singleTarget() throws Exception {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("127.0.0.1"), List.of(), AddressFamily.ANY, false);

    assertEquals(List.of("127.0.0.1"), labels(expansion));
    assertTrue(expansion.errors().isEmpty());
    assertEquals(InetAddress.getByName("127.0.0.1"), expansion.targets().get(0).address());
  }

  @Test
  void expand_lastOctetRange_expandsInclusive() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("10.0.0.1-3"), List.of(), AddressFamily.ANY, false);

    assertEquals(List.of("10.0.0.1", "10.0.0.2", "10.0.0.3"), labels(expansion));
  }

  @Test
  void expand_cidr_expandsNetwork() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("192.168.1.0/30"), List.of(), AddressFamily.ANY, false);

    assertEquals(
        List.of("192.168.1.0", "192.168.1.1", "192.168.1.2", "192.168.1.3"), labels(expansion));
  }

  @Test
  void expand_cidrWithHostBits_masksToNetwork() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("192.168.1.5/30"), List.of(), AddressFamily.ANY, false);

    assertEquals(
        List.of("192.168.1.4", "192.168.1.5", "192.168.1.6", "192.168.1.7"), labels(expansion));
  }

  @Test
  void expand_commaListAndDuplicates_dedupesInOrder() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("10.0.0.2,10.0.0.1", "10.0.0.1"), List.of(), AddressFamily.ANY, false);

    assertEquals(List.of("10.0.0.2", "10.0.0.1"), labels(expansion));
  }

  @Test
  void expand_exclude_removesAddressesAndRanges() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("10.0.0.0/29"), List.of("10.0.0.1", "10.0.0.4-5"), AddressFamily.ANY, false);

    assertEquals(
        List.of("10.0.0.0", "10.0.0.2", "10.0.0.3", "10.0.0.6", "10.0.0.7"), labels(expansion));
  }

  @Test
  void expand_excludeCidr_isNeverExpanded() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("10.1.2.3", "192.168.1.1"), List.of("10.0.0.0/8"), AddressFamily.ANY, false);

    assertEquals(List.of("192.168.1.1"), labels(expansion));
  }

  @Test
  void expand_invalidSpecs_reportErrorsAndKeepValidTargets() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("999.1.1.1", "10.0.0.9-3", "10.0.0.0/33", "10.0.0.1"),
            List.of(),
            AddressFamily.ANY,
            false);

    assertEquals(List.of("10.0.0.1"), labels(expansion));
    assertEquals(3, expansion.errors().size());
    assertTrue(expansion.errors().get(0).contains("999.1.1.1"), expansion.errors().get(0));
    assertTrue(
        expansion.errors().get(1).contains("start is greater than end"), expansion.errors().get(1));
    assertTrue(expansion.errors().get(2).contains("/33"), expansion.errors().get(2));
  }

  @Test
  void expand_ipv6Literal_acceptedForAnyAndIpv6() throws Exception {
    TargetSpecs.Expansion ok =
        TargetSpecs.expand(List.of("::1"), List.of(), AddressFamily.IPV6, false);
    assertEquals(1, ok.targets().size());
    assertEquals(InetAddress.getByName("::1"), ok.targets().get(0).address());

    TargetSpecs.Expansion rejected =
        TargetSpecs.expand(List.of("::1"), List.of(), AddressFamily.IPV4, false);
    assertTrue(rejected.targets().isEmpty());
    assertEquals(1, rejected.errors().size());
  }

  @Test
  void expand_ipv4CidrWithIpv6Family_reportsError() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("10.0.0.0/24"), List.of(), AddressFamily.IPV6, false);

    assertTrue(expansion.targets().isEmpty());
    assertTrue(expansion.errors().get(0).contains("ipv6"), expansion.errors().get(0));
  }

  @Test
  void expand_unresolvedHost_isReportedAsError() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("no-such-host.invalid"), List.of(), AddressFamily.ANY, false);

    assertTrue(expansion.targets().isEmpty());
    assertEquals(1, expansion.errors().size());
    assertTrue(
        expansion.errors().get(0).startsWith("Cannot resolve host no-such-host.invalid"),
        expansion.errors().get(0));
  }

  @Test
  void expand_emptyEntry_throws() {
    assertThrows(
        IllegalArgumentException.class,
        () -> TargetSpecs.expand(List.of("10.0.0.1,"), List.of(), AddressFamily.ANY, false));
  }

  @Test
  void expand_tooManyTargets_throwsBeforeExpanding() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> TargetSpecs.expand(List.of("10.0.0.0/8"), List.of(), AddressFamily.ANY, false));

    assertTrue(ex.getMessage().contains("exceeds"), ex.getMessage());
  }

  @Test
  void expand_atCap_isAccepted() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(List.of("10.0.0.0/16"), List.of(), AddressFamily.ANY, false);

    assertEquals(TargetSpecs.MAX_TARGETS, expansion.targets().size());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            TargetSpecs.expand(
                List.of("10.0.0.0/16", "11.0.0.0/16"), List.of(), AddressFamily.ANY, false));
  }

  @Test
  void expand_multipleHostNames_resolvesInOrderWithDedupe() throws Exception {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("localhost", "10.0.0.2", "localhost"), List.of(), AddressFamily.ANY, true);

    assertEquals(2, expansion.targets().size());
    assertEquals("localhost", expansion.targets().get(0).label());
    assertEquals("10.0.0.2", expansion.targets().get(1).label());
    assertEquals(InetAddress.getByName("localhost"), expansion.targets().get(0).address());
    assertTrue(expansion.errors().isEmpty());
  }

  @Test
  void expand_multipleHostNamesWithoutDns_reportsEveryErrorInOrder() {
    TargetSpecs.Expansion expansion =
        TargetSpecs.expand(
            List.of("a.invalid", "10.0.0.1", "b.invalid"), List.of(), AddressFamily.ANY, false);

    assertEquals(List.of("10.0.0.1"), labels(expansion));
    assertEquals(2, expansion.errors().size());
    assertTrue(expansion.errors().get(0).contains("a.invalid"), expansion.errors().get(0));
    assertTrue(expansion.errors().get(1).contains("b.invalid"), expansion.errors().get(1));
  }
}
