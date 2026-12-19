package com.ioleak.jnetcat.util;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PortServicesTest {

  @Test
  void top_returnsRankedPorts() {
    List<Integer> top = PortServices.top(5);

    assertEquals(List.of(80, 443, 22, 21, 25), top);
    assertEquals(PortServices.size(), PortServices.top(PortServices.size()).size());
  }

  @Test
  void top_outOfRange_throws() {
    assertThrows(IllegalArgumentException.class, () -> PortServices.top(0));
    assertThrows(IllegalArgumentException.class, () -> PortServices.top(PortServices.size() + 1));
  }

  @Test
  void name_resolvesKnownPorts() {
    assertEquals("http", PortServices.name(80));
    assertEquals("ssh", PortServices.name(22));
    assertEquals("redis", PortServices.name(6379));
    assertNull(PortServices.name(65534));
  }

  @Test
  void portForName_returnsFirstRankedPort() {
    assertEquals(80, PortServices.portForName("http"));
    assertEquals(8443, PortServices.portForName("HTTPS-ALT"));
    assertEquals(22, PortServices.portForName(" ssh "));
    assertNull(PortServices.portForName("nope"));
    assertNull(PortServices.portForName(null));
  }
}
