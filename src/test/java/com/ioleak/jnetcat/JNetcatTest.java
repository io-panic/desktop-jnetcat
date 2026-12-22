package com.ioleak.jnetcat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JNetcatTest {

  private record Result(int code, String out, String err) {}

  private static Result run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();

    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, InputStream.nullInputStream());
      return new Result(
          code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
  }

  private static Result runWithStdin(String stdin, String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();

    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code =
          JNetcat.run(
              args,
              outStream,
              errStream,
              new ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)));
      return new Result(
          code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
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
    Result result =
        run("-l", "-u", "--jn-handler", "quote", "--jn-quotes", "nope/missing.txt", "9100");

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
  void run_sendDirMissing_returnsError() {
    Result result = run("--jn-send-dir", "does-not-exist-dir", "127.0.0.1", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Send directory not found"), result.err());
  }

  @Test
  void run_gzipWithoutTransferOption_returnsError() {
    Result result = run("--jn-gzip", "127.0.0.1", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-gzip requires"), result.err());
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

  @Test
  void run_helpMentionsNmapScan() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("--jn-nmap"), result.out());
    assertTrue(result.out().contains("--jn-service"), result.out());
    assertTrue(result.out().contains("--jn-report"), result.out());
  }

  @Test
  void run_nmapScan_listsOpenPortsOnlyAndReturnsZero() throws Exception {
    int closedPort = freePort();
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();

      Result result = run("--jn-nmap", "127.0.0.1", "--jn-ports", openPort + "," + closedPort);

      assertEquals(0, result.code());
      assertTrue(result.out().contains("Scan report for 127.0.0.1"), result.out());
      assertTrue(result.out().contains("Host is up ("), result.out());
      assertTrue(
          result
              .out()
              .lines()
              .anyMatch(line -> line.startsWith(openPort + "/tcp") && line.contains("open")),
          result.out());
      assertFalse(
          result.out().lines().anyMatch(line -> line.startsWith(closedPort + "/tcp")),
          result.out());
      assertEquals("", result.err());
    }
  }

  @Test
  void run_nmapScanClosedPortOnly_returnsOneWithNoOutput() throws Exception {
    int closedPort = freePort();

    Result result = run("--jn-nmap", "127.0.0.1", "--jn-ports", String.valueOf(closedPort));

    assertEquals(1, result.code());
    assertEquals("", result.out());
  }

  @Test
  void run_nmapScanWithReport_writesJsonFile(@TempDir Path dir) throws Exception {
    int closedPort = freePort();
    Path report = dir.resolve("scan.json");
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();

      Result result =
          run(
              "--jn-nmap",
              "--jn-ports",
              openPort + "," + closedPort,
              "--jn-report",
              report.toString(),
              "127.0.0.1");

      assertEquals(0, result.code());
      String json = Files.readString(report, StandardCharsets.UTF_8);
      assertTrue(json.contains("\"host\": \"127.0.0.1\""), json);
      assertTrue(json.contains("\"port\": " + openPort), json);
      assertTrue(json.contains("\"state\": \"open\""), json);
      assertTrue(json.contains("\"state\": \"closed\""), json);
    }
  }

  @Test
  void run_nmapServiceDetection_reportsBannerVersion() throws Exception {
    try (ServerSocket bannerServer = new ServerSocket(0)) {
      Thread thread =
          new Thread(
              () -> {
                try (Socket client = bannerServer.accept()) {
                  client
                      .getOutputStream()
                      .write("SSH-2.0-OpenSSH_9.6\r\n".getBytes(StandardCharsets.US_ASCII));
                  client.getOutputStream().flush();
                } catch (IOException ignored) {
                  // test helper
                }
              });
      thread.setDaemon(true);
      thread.start();

      Result result =
          run(
              "--jn-service",
              "--jn-ports",
              String.valueOf(bannerServer.getLocalPort()),
              "127.0.0.1");

      assertEquals(0, result.code());
      assertTrue(result.out().contains("ssh"), result.out());
      assertTrue(result.out().contains("OpenSSH 9.6"), result.out());
    }
  }

  @Test
  void run_nmapUnresolvedTarget_reportsErrorAndContinues() throws Exception {
    int closedPort = freePort();

    Result result =
        run(
            "-n",
            "--jn-nmap",
            "no-such-host.invalid",
            "127.0.0.1",
            "--jn-ports",
            String.valueOf(closedPort));

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Cannot resolve host no-such-host.invalid"), result.err());
  }

  @Test
  void run_nmapReportsWithClosedPorts_returnsConfigError() {
    Result result = run("--jn-nmap", "--jn-report-format", "csv", "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-report"), result.err());
  }

  @Test
  void run_helpMentionsPivotingOptions() {
    Result result = run("-h");

    assertEquals(0, result.code());
    assertTrue(result.out().contains("--jn-forward"), result.out());
    assertTrue(result.out().contains("--jn-proxy-server"), result.out());
    assertTrue(result.out().contains("--proxy <host:port>"), result.out());
    assertTrue(result.out().contains("--jn-reverse-dns"), result.out());
  }

  @Test
  void run_forwardInvalidSpec_returnsConfigError() {
    Result result = run("--jn-forward", "8080");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Invalid forward specification"), result.err());
  }

  @Test
  void run_listenAndForward_returnsConfigError() {
    Result result = run("-l", "--jn-forward", "8080=10.0.0.5:80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("mutually exclusive"), result.err());
  }

  @Test
  void run_reverseDnsWithoutNmap_returnsConfigError() {
    Result result = run("-z", "--jn-reverse-dns", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-nmap"), result.err());
  }

  @Test
  void run_proxyAuthWithoutProxy_returnsConfigError() {
    Result result = run("--proxy-auth", "user:pass", "127.0.0.1", "80");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--proxy"), result.err());
  }

  @Test
  void run_proxyInListenMode_returnsConfigError() {
    Result result = run("-l", "--proxy", "corp:8080", "9000");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--proxy is only valid"), result.err());
  }

  @Test
  void run_forwardMode_withSsl_returnsConfigError() {
    Result result = run("--jn-forward", "8080=10.0.0.5:80", "--ssl");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--ssl"), result.err());
  }

  @Test
  void run_pingOpenPort_printsRankingAndReturnsZero() throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();

      Result result =
          run(
              "--jn-ping",
              "--jn-ports",
              String.valueOf(openPort),
              "--jn-ping-count",
              "2",
              "127.0.0.1");

      assertEquals(0, result.code(), result.err());
      assertTrue(result.out().contains("RANK"), result.out());
      assertTrue(result.out().contains("127.0.0.1"), result.out());
      assertTrue(result.out().contains("2/2"), result.out());
      assertEquals("", result.err());
    }
  }

  @Test
  void run_pingClosedPort_writesCsvReportAndReturnsOne(@TempDir Path dir) throws Exception {
    int closedPort = freePort();
    Path report = dir.resolve("ping.csv");

    Result result =
        run(
            "--jn-ping",
            "--jn-ports",
            String.valueOf(closedPort),
            "--jn-ping-count",
            "1",
            "--jn-report",
            report.toString(),
            "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.out().contains("Unreachable targets:"), result.out());
    String csv = Files.readString(report);
    assertTrue(csv.startsWith("rank,host,address,port,attempts,succeeded"), csv);
    assertTrue(csv.contains(",127.0.0.1,127.0.0.1," + closedPort + ",1,0,100"), csv);
  }

  @Test
  void run_pingOpenPort_writesJsonReport(@TempDir Path dir) throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();
      Path report = dir.resolve("ping.json");

      Result result =
          run(
              "--jn-ping",
              "--jn-ports",
              String.valueOf(openPort),
              "--jn-ping-count",
              "1",
              "--jn-report",
              report.toString(),
              "127.0.0.1");

      assertEquals(0, result.code(), result.err());
      String json = Files.readString(report);
      assertTrue(json.contains("\"reachable\": 1"), json);
      assertTrue(json.contains("\"rank\": 1"), json);
    }
  }

  @Test
  void run_pingWithTemplateAndNoPositionals_usesTemplateTargets() throws Exception {
    try (ServerSocket openServer = new ServerSocket(0)) {
      int openPort = openServer.getLocalPort();

      Result result =
          run(
              "--jn-ping",
              "--jn-ports",
              String.valueOf(openPort),
              "--jn-ping-count",
              "1",
              "--jn-ping-template",
              "127.0.0.%d",
              "--jn-ping-range",
              "1-1");

      assertEquals(0, result.code(), result.err());
      assertTrue(result.out().contains("127.0.0.1"), result.out());
    }
  }

  @Test
  void run_pingWithUdp_returnsConfigError() {
    Result result = run("--jn-ping", "-u", "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("TCP"), result.err());
  }

  @Test
  void run_pingWithTemplateButNoRange_returnsUsageError() {
    Result result = run("--jn-ping", "--jn-ping-template", "h%d.example.com");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-ping-range"), result.err());
  }

  @Test
  void run_pingIcmpWithPorts_returnsUsageError() {
    Result result = run("--jn-ping", "--jn-ping-icmp", "--jn-ports", "443", "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-ports"), result.err());
    assertTrue(result.err().contains("--jn-ping-icmp"), result.err());
  }

  @Test
  void run_pingIcmpWithProxy_returnsConfigError() {
    Result result = run("--jn-ping", "--jn-ping-icmp", "--proxy", "corp:8080", "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--proxy"), result.err());
  }

  @Test
  void run_pingIcmpWithMissingBinary_returnsNetworkError(@TempDir Path dir) {
    Path report = dir.resolve("ping-icmp.json");

    Result result =
        run(
            "--jn-ping",
            "--jn-ping-icmp",
            "--jn-ping-icmp-bin",
            "jnetcat-no-such-ping-binary",
            "--jn-ping-count",
            "1",
            "--jn-report",
            report.toString(),
            "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Cannot run ping command"), result.err());
    assertTrue(result.err().contains("--jn-ping-icmp-bin"), result.err());
  }

  @Test
  void run_pingIcmpBinaryWithoutIcmpFlag_returnsConfigError() {
    Result result = run("--jn-ping", "--jn-ping-icmp-bin", "ping", "127.0.0.1");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("--jn-ping-icmp-bin requires --jn-ping-icmp"), result.err());
  }

  @Test
  void run_hashFile_printsSha256sumLine(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("report.bin");
    Files.writeString(file, "hello", StandardCharsets.UTF_8);

    Result result = run("--jn-hash", "sha256", file.toString());

    assertEquals(0, result.code(), result.err());
    assertEquals(
        "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824  " + file + "\n",
        result.out());
    assertEquals("", result.err());
  }

  @Test
  void run_hashStdinAndCheck_matches() {
    Result result =
        runWithStdin(
            "hello", "--jn-hash", "md5", "--jn-hash-check", "5D41402ABC4B2A76B9719D911017C592");

    assertEquals(0, result.code(), result.err());
    assertEquals("5d41402abc4b2a76b9719d911017c592  -\n", result.out());
    assertTrue(result.err().contains("OK  - (md5)"), result.err());
  }

  @Test
  void run_hashCheckMismatch_returnsOne(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("a.bin");
    Files.writeString(file, "hello", StandardCharsets.UTF_8);

    Result result = run("--jn-hash", "sha256", "--jn-hash-check", "0".repeat(64), file.toString());

    assertEquals(1, result.code());
    assertTrue(result.err().contains("MISMATCH"), result.err());
  }

  @Test
  void run_hashMissingFile_returnsConfigError() {
    Result result = run("--jn-hash", "sha256", "does-not-exist.bin");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("File not found"), result.err());
  }

  @Test
  void run_encodeAndDecodeBase64_roundTripThroughCli(@TempDir Path dir) throws Exception {
    Path encoded = dir.resolve("payload.b64");

    Result encode = runWithStdin("hello", "--jn-encode", "base64", "-o", encoded.toString());
    assertEquals(0, encode.code(), encode.err());
    assertEquals("", encode.out());
    assertEquals("aGVsbG8=", Files.readString(encoded, StandardCharsets.UTF_8));

    Result decode = run("--jn-decode", "base64", encoded.toString());
    assertEquals(0, decode.code(), decode.err());
    assertEquals("hello", decode.out());
  }

  @Test
  void run_encodeHexStdout_printsLowerHex() {
    Result result = runWithStdin("hi", "--jn-encode", "hex");

    assertEquals(0, result.code(), result.err());
    assertEquals("6869", result.out());
  }

  @Test
  void run_decodeInvalidBase64_returnsError() {
    Result result = runWithStdin("!!!!", "--jn-decode", "base64");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("Invalid base64 input"), result.err());
  }

  @Test
  void run_filterWithNetworkOption_returnsUsageError() {
    Result result = run("--jn-hash", "md5", "-s", "127.0.0.1", "a.bin");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("not supported"), result.err());
    assertTrue(result.err().contains("-s/--source"), result.err());
  }

  @Test
  void run_hexdumpFile_printsAsciiLeftHexRight(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("data.bin");
    Files.write(file, new byte[] {0x41, 0x42, 0x43});

    Result result = run("--jn-hexdump", file.toString());

    assertEquals(0, result.code(), result.err());
    assertEquals("00000000  |ABC             |  41 42 43" + System.lineSeparator(), result.out());
    assertEquals("", result.err());
  }

  @Test
  void run_hexdumpStdin_printsHexdump() {
    Result result = runWithStdin("hi", "--jn-hexdump");

    assertEquals(0, result.code(), result.err());
    assertEquals("00000000  |hi              |  68 69" + System.lineSeparator(), result.out());
  }

  @Test
  void run_hexdumpMissingFile_returnsConfigError() {
    Result result = run("--jn-hexdump", "does-not-exist.bin");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("File not found"), result.err());
  }

  @Test
  void run_hexdumpWithFormatOption_returnsUsageError() {
    Result result = run("--jn-hexdump", "--jn-format", "hex", "a.bin");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("not supported"), result.err());
    assertTrue(result.err().contains("--jn-format"), result.err());
  }
}
