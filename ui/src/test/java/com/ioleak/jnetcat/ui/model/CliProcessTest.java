package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class CliProcessTest {

  @Test
  void streamsOutputAndReportsTheExitCode() throws Exception {
    Path java = javaBinary();
    CliProcess process = new CliProcess();
    CountDownLatch exit = new CountDownLatch(1);
    StringBuilder output = new StringBuilder();
    AtomicInteger code = new AtomicInteger(-1);
    AtomicReference<Throwable> failure = new AtomicReference<>();

    process.start(
        List.of(java.toString(), "-version"),
        new CliProcess.Listener() {
          @Override
          public void onOutput(String text) {
            synchronized (output) {
              output.append(text);
            }
          }

          @Override
          public void onExit(int exitCode) {
            code.set(exitCode);
            exit.countDown();
          }
        });

    assertTrue(exit.await(30, TimeUnit.SECONDS), "the process did not exit");
    assertEquals(0, code.get());
    assertFalse(process.isRunning());
    assertTrue(output.toString().contains("version"), "unexpected output: " + output);
    assertEquals(null, failure.get());
  }

  private static Path javaBinary() throws IOException {
    Path home = Path.of(System.getProperty("java.home"));
    Path windows = home.resolve("bin").resolve("java.exe");
    if (Files.isRegularFile(windows)) {
      return windows;
    }
    Path unix = home.resolve("bin").resolve("java");
    if (Files.isRegularFile(unix)) {
      return unix;
    }
    throw new IOException("No java binary found under " + home);
  }
}
