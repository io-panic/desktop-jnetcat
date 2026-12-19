package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class HostTemplateTest {

  @Test
  void parse_expandsInclusiveRange() {
    HostTemplate template = HostTemplate.parse("nordvpn%d.nordvpn.com", "2000-2002");

    assertEquals(
        List.of("nordvpn2000.nordvpn.com", "nordvpn2001.nordvpn.com", "nordvpn2002.nordvpn.com"),
        template.expand());
    assertEquals(3, template.count());
    assertEquals(2000, template.start());
    assertEquals(2002, template.end());
    assertEquals(1, template.step());
    assertEquals("nordvpn%d.nordvpn.com 2000-2002", template.describe());
  }

  @Test
  void parse_zeroPaddingAndStep_areApplied() {
    HostTemplate template = HostTemplate.parse("fr%03d.example.com", "098-104:2");

    assertEquals(
        List.of("fr098.example.com", "fr100.example.com", "fr102.example.com", "fr104.example.com"),
        template.expand());
    assertEquals("fr%03d.example.com 98-104:2", template.describe());
  }

  @Test
  void parse_singleValue_isAccepted() {
    HostTemplate template = HostTemplate.parse("host%d.example.com", "7-7");

    assertEquals(List.of("host7.example.com"), template.expand());
  }

  @Test
  void parse_literalPercent_isKept() {
    HostTemplate template = HostTemplate.parse("h%%%d.example.com", "1-2");

    assertEquals(List.of("h%1.example.com", "h%2.example.com"), template.expand());
  }

  @Test
  void parse_invalidRange_throws() {
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("h%d.example.com", "20-10"));
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("h%d.example.com", "1-5:0"));
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("h%d.example.com", "abc"));
    assertThrows(IllegalArgumentException.class, () -> HostTemplate.parse("h%d.example.com", ""));
    assertThrows(IllegalArgumentException.class, () -> HostTemplate.parse("h%d.example.com", null));
  }

  @Test
  void parse_invalidTemplate_throws() {
    assertThrows(IllegalArgumentException.class, () -> HostTemplate.parse("", "1-2"));
    assertThrows(IllegalArgumentException.class, () -> HostTemplate.parse(null, "1-2"));
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("host.example.com", "1-2"));
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("%d-%d.example.com", "1-2"));
    assertThrows(IllegalArgumentException.class, () -> HostTemplate.parse("%s.example.com", "1-2"));
    assertThrows(
        IllegalArgumentException.class, () -> HostTemplate.parse("h %d.example.com", "1-2"));
  }

  @Test
  void parse_tooManyValues_throws() {
    IllegalArgumentException ex =
        assertThrows(
            IllegalArgumentException.class, () -> HostTemplate.parse("h%d.invalid", "0-70000"));

    assertTrue(ex.getMessage().contains("exceeds"), ex.getMessage());
  }
}
