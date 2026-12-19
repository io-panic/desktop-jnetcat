package com.ioleak.jnetcat.core.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.ExecMode;
import java.util.List;
import org.junit.jupiter.api.Test;

class PtyCommandTest {

  @Test
  void wrap_linuxUsesUtilLinuxScriptSyntax() {
    List<String> command = PtyCommand.wrap(ExecMode.SH_EXEC, "/bin/sh -i", "Linux");

    assertEquals(List.of("script", "-qec", "/bin/sh -i", "/dev/null"), command);
  }

  @Test
  void wrap_linuxExecQuotesArgumentsForTheShell() {
    List<String> command = PtyCommand.wrap(ExecMode.EXEC, "sh -c \"echo hi there\"", "Linux");

    assertEquals(List.of("script", "-qec", "sh -c 'echo hi there'", "/dev/null"), command);
  }

  @Test
  void wrap_macOsUsesBsdScriptSyntax() {
    List<String> command = PtyCommand.wrap(ExecMode.SH_EXEC, "id", "Mac OS X");

    assertEquals(List.of("script", "-q", "/dev/null", "/bin/sh", "-c", "id"), command);
  }

  @Test
  void wrap_windowsIsRejected() {
    IllegalArgumentException error =
        assertThrows(
            IllegalArgumentException.class,
            () -> PtyCommand.wrap(ExecMode.SH_EXEC, "cmd /c dir", "Windows 11"));

    assertTrue(error.getMessage().contains("--jn-pty"), error.getMessage());
    assertTrue(error.getMessage().contains("Unix"), error.getMessage());
  }

  @Test
  void supported_matchesTheCurrentOs() {
    boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
    assertEquals(!windows, PtyCommand.supported());
  }
}
