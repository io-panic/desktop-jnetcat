package com.ioleak.jnetcat.core.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProcessBridgeTest {

  @Test
  void splitCommandLine_splitsOnWhitespace() {
    assertEquals(
        List.of("cmd.exe", "/c", "echo", "hi"),
        ProcessBridge.splitCommandLine("cmd.exe /c echo hi"));
  }

  @Test
  void splitCommandLine_honoursDoubleQuotes() {
    assertEquals(
        List.of("java", "-jar", "my app.jar", "-x"),
        ProcessBridge.splitCommandLine("java -jar \"my app.jar\" -x"));
  }

  @Test
  void splitCommandLine_emptyCommand_throws() {
    assertThrows(IllegalArgumentException.class, () -> ProcessBridge.splitCommandLine("   "));
  }
}
