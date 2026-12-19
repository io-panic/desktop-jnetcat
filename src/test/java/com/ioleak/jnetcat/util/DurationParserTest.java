package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DurationParserTest {

  @Test
  void parse_plainNumber_isSeconds() {
    assertEquals(Duration.ofSeconds(5), DurationParser.parse("5", "-w"));
  }

  @Test
  void parse_withSuffix_supportsMsSecondsMinutesHours() {
    assertEquals(Duration.ofMillis(500), DurationParser.parse("500ms", "-w"));
    assertEquals(Duration.ofSeconds(2), DurationParser.parse("2s", "-w"));
    assertEquals(Duration.ofMinutes(2), DurationParser.parse("2m", "-w"));
    assertEquals(Duration.ofHours(1), DurationParser.parse("1h", "-w"));
  }

  @Test
  void parse_decimalValues_areAccepted() {
    assertEquals(Duration.ofMillis(500), DurationParser.parse("0.5", "-w"));
    assertEquals(Duration.ofMillis(1500), DurationParser.parse("1.5s", "-w"));
  }

  @Test
  void parse_zero_isZeroDuration() {
    assertEquals(Duration.ZERO, DurationParser.parse("0", "-w"));
    assertEquals(Duration.ZERO, DurationParser.parse("0ms", "-w"));
  }

  @Test
  void parse_suffixIsCaseInsensitive() {
    assertEquals(Duration.ofSeconds(1), DurationParser.parse("1S", "-w"));
    assertEquals(Duration.ofMillis(250), DurationParser.parse("250MS", "-w"));
  }

  @Test
  void parse_invalidValue_throws() {
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("abc", "-w"));
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("-1", "-w"));
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("5x", "-w"));
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("", "-w"));
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse("  ", "-w"));
    assertThrows(IllegalArgumentException.class, () -> DurationParser.parse(null, "-w"));
  }

  @Test
  void parse_invalidValue_mentionsOptionName() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class,
            () -> DurationParser.parse("oops", "-i/--idle-timeout"));

    assertTrue(ex.getMessage().contains("-i/--idle-timeout"), ex.getMessage());
  }
}
