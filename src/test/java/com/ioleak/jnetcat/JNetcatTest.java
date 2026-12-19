package com.ioleak.jnetcat;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.ServerSocket;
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

  private static int freePort() throws Exception {
    try (ServerSocket probe = new ServerSocket(0)) {
      return probe.getLocalPort();
    }
  }

  @Test
  void run_help_printsUsageAndReturnsZero() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("Usage:"), result.out());
    assertTrue(result.out().contains("--jn-format"), result.out());
    assertEquals("", result.err());
  }

  @Test
  void run_version_printsVersionAndReturnsZero() {
    Result result = run("--version");

    assertEquals(0, result.code());
    assertTrue(result.out().startsWith("jnetcat "), result.out());
  }

  @Test
  void run_unknownOption_returnsUsageError() {
    Result result = run("--nope");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Unknown option: --nope"), result.err());
    assertTrue(result.err().contains("Usage:"), result.err());
  }

  @Test
  void run_unsupportedOption_returnsUsageError() {
    Result result = run("-t", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("not supported"), result.err());
  }

  @Test
  void run_noArgument_returnsConfigError() {
    Result result = run();

    assertEquals(1, result.code());
    assertTrue(result.err().contains("port is required"), result.err());
  }

  @Test
  void run_missingProfile_returnsConfigError() {
    Result result = run("-f", "does-not-exist.properties", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Profile file not found"), result.err());
  }

  @Test
  void run_quoteServerWithoutQuotesFile_returnsConfigError() {
    Result result = run("-l", "-u", "--jn-handler", "quote", "--jn-quotes", "nope/missing.txt", "9100");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Quotes file not found"), result.err());
  }

  @Test
  void run_quoteServerOverTcp_returnsConfigError() {
    Result result = run("-l", "--jn-handler", "quote", "9100");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("UDP"), result.err());
  }

  @Test
  void run_execOverUdp_returnsConfigError() {
    Result result = run("-l", "-u", "-c", "echo hi", "9100");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("TCP"), result.err());
  }

  @Test
  void run_unbindableAddress_returnsNetworkError() {
    Result result = run("-l", "--jn-bind", "203.0.113.1", "9100");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Cannot bind"), result.err());
  }

  @Test
  void run_scanClosedPort_returnsOneWithVerboseFailure() throws Exception {
    int closedPort = freePort();

    Result result = run("-zv", "127.0.0.1", String.valueOf(closedPort));

    assertEquals(1, result.code());
    assertTrue(result.out().contains("127.0.0.1 " + closedPort + " failed"), result.out());
  }

  @Test
  void run_scanOpenPort_returnsZeroWithSuccessLine() throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();

      Result result = run("-z", "127.0.0.1", String.valueOf(openPort));

      assertEquals(0, result.code());
      assertTrue(result.out().contains("127.0.0.1 " + openPort + " succeeded"), result.out());
    }
  }

  @Test
  void run_listenAndScan_returnsConfigError() {
    Result result = run("-l", "-z", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("mutually exclusive"), result.err());
  }

  @Test
  void run_keepOpenWithoutListen_returnsConfigError() {
    Result result = run("-k", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("listen mode"), result.err());
  }

  @Test
  void run_maxConnsWithoutKeepOpen_returnsConfigError() {
    Result result = run("-l", "-m", "5", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("-k"), result.err());
  }

  @Test
  void run_allowInClientMode_returnsConfigError() {
    Result result = run("--allow", "127.0.0.1", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("listen mode"), result.err());
  }

  @Test
  void run_broadcastOverTcp_returnsConfigError() {
    Result result = run("-b", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("UDP"), result.err());
  }

  @Test
  void run_sendFileMissing_returnsError() {
    Result result = run("--jn-send", "does-not-exist.bin", "127.0.0.1", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Send file not found"), result.err());
  }

  @Test
  void run_timestampWithoutHex_returnsConfigError() {
    Result result = run("--jn-timestamp", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-format hex"), result.err());
  }

  @Test
  void run_tlsInfoWithoutSsl_returnsConfigError() {
    Result result = run("--jn-tls-info", "127.0.0.1", "443");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("require --ssl"), result.err());
  }

  @Test
  void run_recvLimitOnServer_returnsConfigError() {
    Result result = run("-l", "-W", "5", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("TCP clients"), result.err());
  }

  @Test
  void run_helpMentionsHttpServer() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("--jn-http"), result.out());
    assertTrue(result.out().contains("--jn-root"), result.out());
  }

  @Test
  void run_httpMissingRoot_returnsConfigError() {
    Result result = run("--jn-http", "--jn-root", "does-not-exist", "8080");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Web root not found"), result.err());
  }

  @Test
  void run_httpRootIsFile_returnsConfigError() {
    Result result = run("--jn-http", "--jn-root", "pom.xml", "8080");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("not a directory"), result.err());
  }

  @Test
  void run_jnRootWithoutHttp_returnsConfigError() {
    Result result = run("-l", "--jn-root", "public", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-root"), result.err());
  }
}
