package com.ioleak.jnetcat.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ScanProfileTest {

  @Test
  void parse_acceptsNumbersAndAliases() {
    assertEquals(ScanProfile.T0, ScanProfile.parse("T0"));
    assertEquals(ScanProfile.T4, ScanProfile.parse("t4"));
    assertEquals(ScanProfile.T2, ScanProfile.parse("polite"));
    assertEquals(ScanProfile.T5, ScanProfile.parse(" Insane "));
    assertEquals(ScanProfile.T3, ScanProfile.parse("normal"));
  }

  @Test
  void parse_invalid_throws() {
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> ScanProfile.parse("T9"));

    assertTrue(ex.getMessage().contains("T0-T5"), ex.getMessage());
    assertThrows(IllegalArgumentException.class, () -> ScanProfile.parse(null));
  }

  @Test
  void profiles_mapConcurrencyDelayAndReadTimeout() {
    assertEquals(1, ScanProfile.T0.concurrency());
    assertEquals(16, ScanProfile.T3.concurrency());
    assertEquals(256, ScanProfile.T5.concurrency());
    assertTrue(ScanProfile.T2.delayMs() > 0);
    assertEquals(0, ScanProfile.T3.delayMs());
    assertTrue(ScanProfile.T5.readTimeoutMs() < ScanProfile.T1.readTimeoutMs());
    assertEquals("paranoid", ScanProfile.T0.label());
  }
}
