package com.ioleak.jnetcat.core.ping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SystemPingTest {

  @Test
  void command_windows_buildsSingleEcho() {
    assertEquals(
        List.of("C:\\ping.exe", "-n", "1", "-w", "2000", "10.0.0.1"),
        SystemPing.command("C:\\ping.exe", SystemPing.Os.WINDOWS, 2000, "10.0.0.1"));
  }

  @Test
  void command_linux_roundsTimeoutUpToSeconds() {
    assertEquals(
        List.of("ping", "-c", "1", "-W", "2", "10.0.0.1"),
        SystemPing.command(null, SystemPing.Os.UNIX, 1500, "10.0.0.1"));
    assertEquals(
        List.of("/bin/ping", "-c", "1", "-W", "1", "::1"),
        SystemPing.command(" /bin/ping ", SystemPing.Os.UNIX, 40, "::1"));
  }

  @Test
  void command_mac_usesMilliseconds() {
    assertEquals(
        List.of("ping", "-c", "1", "-W", "1500", "10.0.0.1"),
        SystemPing.command(null, SystemPing.Os.MAC, 1500, "10.0.0.1"));
  }

  @Test
  void command_zeroTimeout_usesDefault() {
    assertTrue(
        SystemPing.command("ping", SystemPing.Os.WINDOWS, 0, "10.0.0.1")
            .containsAll(List.of("-w", String.valueOf(SystemPing.DEFAULT_TIMEOUT_MS))));
    assertTrue(
        SystemPing.command("ping", SystemPing.Os.UNIX, 0, "10.0.0.1").contains("10"),
        "10000 ms rounds up to 10 seconds");
  }

  @Test
  void processTimeoutMs_addsMargin() {
    assertEquals(2000 + SystemPing.PROCESS_MARGIN_MS, SystemPing.processTimeoutMs(2000));
    assertEquals(
        SystemPing.DEFAULT_TIMEOUT_MS + SystemPing.PROCESS_MARGIN_MS,
        SystemPing.processTimeoutMs(0));
  }

  @Test
  void defaultBinary_isNeverBlank() {
    assertTrue(!SystemPing.defaultBinary(SystemPing.Os.UNIX).isBlank());
    assertTrue(!SystemPing.defaultBinary(SystemPing.Os.WINDOWS).isBlank());
    assertTrue(!SystemPing.defaultBinary(SystemPing.Os.MAC).isBlank());
  }
}
