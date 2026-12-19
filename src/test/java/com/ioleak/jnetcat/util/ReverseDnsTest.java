package com.ioleak.jnetcat.util;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReverseDnsTest {

  @Test
  void normalize_returnsNullForNumericAddressAndBlank() throws Exception {
    InetAddress address = InetAddress.getByName("127.0.0.1");

    assertNull(ReverseDns.normalize(address, "127.0.0.1"));
    assertNull(ReverseDns.normalize(address, " "));
    assertNull(ReverseDns.normalize(address, null));
    assertEquals("localhost.example", ReverseDns.normalize(address, " localhost.example "));
  }

  @Test
  void resolveAll_emptyInput_returnsEmptyMap() {
    assertTrue(ReverseDns.resolveAll(List.of(), 100).isEmpty());
    assertTrue(ReverseDns.resolveAll(null, 100).isEmpty());
  }

  @Test
  void resolveAll_returnsOneEntryPerAddressWithinTimeoutBudget() throws Exception {
    InetAddress address = InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
    long start = System.nanoTime();

    Map<InetAddress, String> result = ReverseDns.resolveAll(List.of(address), 100);
    long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

    assertEquals(1, result.size());
    assertTrue(result.containsKey(address));
    assertTrue(elapsedMs < 3000, "lookup must stay bounded, took " + elapsedMs + " ms");
    String ptr = result.get(address);
    assertTrue(ptr == null || !ptr.isBlank());
  }
}
