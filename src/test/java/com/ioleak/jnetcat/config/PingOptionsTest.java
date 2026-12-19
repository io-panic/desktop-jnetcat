package com.ioleak.jnetcat.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.util.HostTemplate;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class PingOptionsTest {

  private static PingOptions options(
      int count,
      Duration interval,
      Integer top,
      boolean loop,
      boolean stopOnUp,
      Integer failStop,
      HostTemplate template) {
    return new PingOptions(count, interval, top, loop, stopOnUp, failStop, template, false, null);
  }

  private static PingOptions icmp(String binary) {
    return new PingOptions(5, Duration.ZERO, null, false, false, null, null, true, binary);
  }

  @Test
  void defaults_areFiveAttemptsNoLoop() {
    PingOptions options = PingOptions.defaults();

    assertEquals(5, options.count());
    assertEquals(Duration.ZERO, options.interval());
    assertFalse(options.loop());
    assertFalse(options.stopOnUp());
    assertFalse(options.icmp());
    assertFalse(options.hasOptions());
  }

  @Test
  void constructor_rejectsOutOfRangeCount() {
    assertThrows(
        IllegalArgumentException.class,
        () -> options(0, Duration.ZERO, null, false, false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> options(101, Duration.ZERO, null, false, false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> options(5, Duration.ofMillis(-1), null, false, false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> options(5, Duration.ZERO, 0, false, false, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> options(5, Duration.ZERO, null, true, false, 0, null));
  }

  @Test
  void constructor_rejectsLoopOnlyOptionsWithoutLoop() {
    IllegalArgumentException failStop =
        assertThrows(
            IllegalArgumentException.class,
            () -> options(5, Duration.ZERO, null, false, false, 2, null));
    assertTrue(failStop.getMessage().contains("--jn-ping-loop"), failStop.getMessage());

    IllegalArgumentException stopOnUp =
        assertThrows(
            IllegalArgumentException.class,
            () -> options(5, Duration.ZERO, null, false, true, null, null));
    assertTrue(stopOnUp.getMessage().contains("--jn-ping-loop"), stopOnUp.getMessage());
  }

  @Test
  void constructor_validatesIcmpBinary() {
    IllegalArgumentException noIcmp =
        assertThrows(
            IllegalArgumentException.class,
            () -> new PingOptions(5, Duration.ZERO, null, false, false, null, null, false, "ping"));
    assertTrue(noIcmp.getMessage().contains("--jn-ping-icmp"), noIcmp.getMessage());

    IllegalArgumentException blank =
        assertThrows(IllegalArgumentException.class, () -> icmp("   "));
    assertTrue(blank.getMessage().contains("--jn-ping-icmp-bin"), blank.getMessage());

    PingOptions icmp = icmp(" /bin/ping ");
    assertTrue(icmp.icmp());
    assertEquals("/bin/ping", icmp.icmpBinary());
  }

  @Test
  void loopIntervalMs_defaultsToFiveSeconds() {
    PingOptions loop = options(1, Duration.ZERO, null, true, false, null, null);
    assertEquals(5000, loop.loopIntervalMs());

    PingOptions custom = options(1, Duration.ofMillis(250), null, true, false, null, null);
    assertEquals(250, custom.loopIntervalMs());
    assertEquals(250, custom.intervalMs());

    PingOptions bench = options(3, Duration.ofMillis(40), null, false, false, null, null);
    assertEquals(40, bench.intervalMs());
  }

  @Test
  void hasOptions_detectsEveryField() {
    HostTemplate template = HostTemplate.parse("h%d.example.com", "1-2");

    assertTrue(options(6, Duration.ZERO, null, false, false, null, null).hasOptions());
    assertTrue(options(5, Duration.ofSeconds(1), null, false, false, null, null).hasOptions());
    assertTrue(options(5, Duration.ZERO, 3, false, false, null, null).hasOptions());
    assertTrue(options(5, Duration.ZERO, null, true, false, null, null).hasOptions());
    assertTrue(options(5, Duration.ZERO, null, true, true, null, null).hasOptions());
    assertTrue(options(5, Duration.ZERO, null, true, false, 2, null).hasOptions());
    assertTrue(options(5, Duration.ZERO, null, false, false, null, template).hasOptions());
    assertTrue(icmp(null).hasOptions());
  }
}
