package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.PortRange;
import java.util.List;
import org.junit.jupiter.api.Test;

class PortRangesTest {

  @Test
  void parse_singlePort() {
    PortRange range = PortRanges.parse("80");

    assertEquals(80, range.low());
    assertEquals(80, range.high());
    assertFalse(range.isRange());
    assertEquals(1, range.count());
  }

  @Test
  void parse_inclusiveRange() {
    PortRange range = PortRanges.parse("20-30");

    assertEquals(20, range.low());
    assertEquals(30, range.high());
    assertTrue(range.isRange());
    assertEquals(11, range.count());
  }

  @Test
  void parse_zeroIsAcceptedByPortRange() {
    assertEquals(0, PortRanges.parse("0").low());
  }

  @Test
  void parseAll_mixedTokens() {
    List<PortRange> ranges = PortRanges.parseAll(List.of("80", "20-30", "443"));

    assertEquals(3, ranges.size());
    assertEquals(80, ranges.get(0).low());
    assertEquals(30, ranges.get(1).high());
    assertEquals(443, ranges.get(2).low());
  }

  @Test
  void parse_invalidTokens_throw() {
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("abc"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("1-"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("-5"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("65536"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("1-70000"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse(""));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parse(null));
  }

  @Test
  void parse_reversedRange_throws() {
    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> PortRanges.parse("90-80"));

    assertTrue(ex.getMessage().contains("start is greater than end"), ex.getMessage());
  }

  @Test
  void ports_streamsInclusiveRange() {
    assertEquals(List.of(10, 11, 12), PortRanges.parse("10-12").ports().boxed().toList());
  }

  @Test
  void parseSpec_commaListRangesAndServiceNames() {
    List<PortRange> ranges = PortRanges.parseSpec("22, 80-82, http, ssh");

    assertEquals(4, ranges.size());
    assertEquals(22, ranges.get(0).low());
    assertEquals(80, ranges.get(1).low());
    assertEquals(82, ranges.get(1).high());
    assertEquals(80, ranges.get(2).low());
    assertEquals(22, ranges.get(3).low());
  }

  @Test
  void parseSpec_invalidEntries_throw() {
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parseSpec("22,"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parseSpec("nope"));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parseSpec(" "));
    assertThrows(IllegalArgumentException.class, () -> PortRanges.parseSpec(null));
  }

  @Test
  void parseAll_acceptsServiceNames() {
    List<PortRange> ranges = PortRanges.parseAll(List.of("22", "https"));

    assertEquals(2, ranges.size());
    assertEquals(443, ranges.get(1).low());
  }
}
