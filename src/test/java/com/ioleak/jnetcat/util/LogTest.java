package com.ioleak.jnetcat.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LogTest {

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final Log log = Log.of(LogTest.class);

  @BeforeEach
  void setUp() {
    Log.reset();
    Log.setTarget(new PrintStream(out, true, StandardCharsets.UTF_8));
  }

  @AfterEach
  void tearDown() {
    Log.reset();
  }

  private String output() {
    return out.toString(StandardCharsets.UTF_8);
  }

  @Test
  void info_defaultLevel_writesSingleFormattedLine() {
    log.info("hello");

    assertTrue(
        output().matches("\\d{2}:\\d{2}:\\d{2}\\.\\d{3} INFO  LogTest - hello\\R"), output());
  }

  @Test
  void debug_defaultLevel_isNotEmitted() {
    log.debug("hidden");

    assertEquals("", output());
  }

  @Test
  void setVerbosity_debugAndTrace_controlEmission() {
    Log.setVerbosity(1);
    log.debug("visible-debug");
    log.trace("hidden-trace");

    String atDebug = output();
    assertTrue(atDebug.contains("DEBUG LogTest - visible-debug"), atDebug);
    assertFalse(atDebug.contains("hidden-trace"), atDebug);

    out.reset();
    Log.setVerbosity(2);
    log.trace("visible-trace");

    assertTrue(output().contains("TRACE LogTest - visible-trace"), output());

    out.reset();
    Log.setVerbosity(0);
    log.debug("hidden-again");

    assertEquals("", output());
  }

  @Test
  void warnAndError_areAlwaysEmitted() {
    Log.setVerbosity(-1);
    log.warn("careful");
    log.error("boom");

    assertTrue(output().contains("WARN  LogTest - careful"), output());
    assertTrue(output().contains("ERROR LogTest - boom"), output());
  }

  @Test
  void placeholders_replacedInOrder() {
    log.info("a={} b={} c={}", 1, "two", 3L);

    assertTrue(output().contains("INFO  LogTest - a=1 b=two c=3"), output());
  }

  @Test
  void placeholders_missingArguments_areKeptLiterally() {
    log.info("a={} b={}", "only");

    assertTrue(output().contains("INFO  LogTest - a=only b={}"), output());
  }

  @Test
  void placeholders_extraArguments_areAppended() {
    log.info("value {}", 42, "extra", 7);

    assertTrue(output().contains("INFO  LogTest - value 42 extra 7"), output());
  }

  @Test
  void placeholders_messageWithoutPlaceholder_appendsArguments() {
    log.info("plain", "arg");

    assertTrue(output().contains("INFO  LogTest - plain arg"), output());
  }

  @Test
  void throwableOverload_printsMessageThenStackTrace() {
    log.warn("careful", new IllegalStateException("bang"));

    String text = output();
    int messageIndex = text.indexOf("WARN  LogTest - careful");
    int stackIndex = text.indexOf("java.lang.IllegalStateException: bang");
    assertTrue(messageIndex >= 0, text);
    assertTrue(stackIndex > messageIndex, text);
    assertTrue(text.contains("\tat "), text);
  }

  @Test
  void throwableAsLastVararg_isPrintedAsStackTrace() {
    Log.setVerbosity(1);
    log.debug("value {}", 5, new IllegalArgumentException("bad"));

    String text = output();
    assertTrue(text.contains("DEBUG LogTest - value 5"), text);
    assertTrue(text.contains("java.lang.IllegalArgumentException: bad"), text);
  }

  @Test
  void concurrentWrites_produceCompleteLines() throws Exception {
    int threads = 4;
    int linesPerThread = 50;
    ExecutorService executor = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);

    try {
      List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
      for (int thread = 0; thread < threads; thread++) {
        int id = thread;
        futures.add(
            executor.submit(
                () -> {
                  start.await();
                  for (int line = 0; line < linesPerThread; line++) {
                    log.info("thread={} line={}", id, line);
                  }
                  return null;
                }));
      }
      start.countDown();
      for (java.util.concurrent.Future<?> future : futures) {
        future.get(5, TimeUnit.SECONDS);
      }
    } finally {
      executor.shutdownNow();
    }

    String[] lines = output().split("\\R");
    assertEquals(threads * linesPerThread, lines.length);
    for (String line : lines) {
      assertTrue(
          line.matches("\\d{2}:\\d{2}:\\d{2}\\.\\d{3} INFO  LogTest - thread=\\d+ line=\\d+"),
          line);
    }
  }
}
