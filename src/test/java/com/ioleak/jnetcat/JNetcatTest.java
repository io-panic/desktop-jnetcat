package com.ioleak.jnetcat;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JNetcatTest {

  private record Result(int code, String out, String err) {
  }

  private static Result run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();

    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
         PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, InputStream.nullInputStream());
      return new Result(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
  }

  @Test
  void run_help_printsUsageAndReturnsZero() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("Usage:"));
    assertEquals("", result.err());
  }

  @Test
  void run_version_printsVersionAndReturnsZero() {
    Result result = run("--version");

    assertEquals(0, result.code());
    assertTrue(result.out().startsWith("jnetcat "));
  }

  @Test
  void run_unknownOption_returnsUsageError() {
    Result result = run("--nope");

    assertEquals(2, result.code());
    assertTrue(result.err().contains("Unknown option: --nope"));
    assertTrue(result.err().contains("Usage:"));
  }

  @Test
  void run_noArgument_returnsConfigError() {
    Result result = run();

    assertEquals(2, result.code());
    assertTrue(result.err().contains("port is required"));
  }

  @Test
  void run_missingProfile_returnsConfigError() {
    Result result = run("-f", "does-not-exist.json", "8080");

    assertEquals(2, result.code());
    assertTrue(result.err().contains("Profile file not found"));
  }

  @Test
  void run_quoteServerWithoutQuotesFile_returnsConfigError() {
    Result result = run("-l", "-u", "--server", "quote", "--quotes", "nope/missing.txt", "9100");

    assertEquals(2, result.code());
    assertTrue(result.err().contains("Quotes file not found"));
  }

  @Test
  void run_quoteServerOverTcp_returnsConfigError() {
    Result result = run("-l", "--server", "quote", "9100");

    assertEquals(2, result.code());
    assertTrue(result.err().contains("UDP"));
  }

  @Test
  void run_unbindableAddress_returnsNetworkError() {
    Result result = run("-l", "--host", "203.0.113.1", "9100");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Cannot bind"), result.err());
  }
}
