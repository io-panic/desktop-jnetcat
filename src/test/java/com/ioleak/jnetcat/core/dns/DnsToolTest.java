package com.ioleak.jnetcat.core.dns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.JNetcat;
import com.ioleak.jnetcat.testsupport.DnsTestServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class DnsToolTest {

  private record Result(int code, String out, String err) {}

  private static Result run(String... args) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      int code = JNetcat.run(args, outStream, errStream, new ByteArrayInputStream(new byte[0]));
      return new Result(
          code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
  }

  private static String server(int port) {
    return "127.0.0.1:" + port;
  }

  @Test
  void aQuery_printsNameTtlClassTypeAndAddress() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));

      Result result = run("--jn-dns", "A", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals("example.com\t300\tIN\tA\t93.184.216.34\n", result.out());
      assertEquals("", result.err());
    }
  }

  @Test
  void txtAndMxQueries_useTheRequestedType() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          16,
          DnsTestServer.response(
              "example.com",
              16,
              0,
              false,
              DnsTestServer.rrPointer(16, 10, new byte[] {5, 'h', 'e', 'l', 'l', 'o'})));
      dns.answer(
          "example.com",
          15,
          DnsTestServer.response(
              "example.com",
              15,
              0,
              false,
              DnsTestServer.rrPointer(
                  15, 120, new byte[] {0, 10, 4, 'm', 'a', 'i', 'l', 3, 'c', 'o', 'm', 0})));

      Result txt = run("--jn-dns", "TXT", "--jn-dns-server", server(dns.port()), "example.com");
      Result mx = run("--jn-dns", "MX", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, txt.code(), txt.err());
      assertEquals("example.com\t10\tIN\tTXT\t\"hello\"\n", txt.out());
      assertEquals(0, mx.code(), mx.err());
      assertEquals("example.com\t120\tIN\tMX\t10 mail.com\n", mx.out());
    }
  }

  @Test
  void nxdomain_returnsExitCodeOneAndMessageOnStderr() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      Result result =
          run("--jn-dns", "A", "--jn-dns-server", server(dns.port()), "missing.example");

      assertEquals(1, result.code());
      assertEquals("", result.out());
      assertTrue(result.err().contains("NXDOMAIN"), result.err());
    }
  }

  @Test
  void truncatedUdpResponse_isRetriedOverTcp() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "big.example",
          1,
          DnsTestServer.response(
              "big.example", 1, 0, true, DnsTestServer.rrPointer(1, 1, new byte[] {1, 1, 1, 1})));
      dns.answerTcp(
          "big.example",
          1,
          DnsTestServer.response(
              "big.example",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));

      Result result = run("--jn-dns", "A", "--jn-dns-server", server(dns.port()), "big.example");

      assertEquals(0, result.code(), result.err());
      assertEquals("big.example\t300\tIN\tA\t93.184.216.34\n", result.out());
    }
  }

  @Test
  void axfr_printsRecordsFromEveryMessageUntilClosingSoa() throws Exception {
    byte[] soaRdata =
        new byte[] {
          2, 'n', 's', 7, 'e', 'x', 'a', 'm', 'p', 'l', 'e', 0, 5, 'a', 'd', 'm', 'i', 'n', 7, 'e',
          'x', 'a', 'm', 'p', 'l', 'e', 0, 0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3, 0, 0, 0, 4, 0, 0, 0,
          5
        };
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.transfer(
          "example.com",
          DnsTestServer.response(
              "example.com",
              252,
              0,
              false,
              DnsTestServer.rr("example.com", 6, 3600, soaRdata),
              DnsTestServer.rr("www.example.com", 1, 300, new byte[] {10, 0, 0, 5})),
          DnsTestServer.response(
              "example.com", 252, 0, false, DnsTestServer.rr("example.com", 6, 3600, soaRdata)));

      Result result = run("--jn-dns", "AXFR", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      List<String> lines = result.out().lines().toList();
      assertEquals(3, lines.size(), result.out());
      assertTrue(lines.get(0).startsWith("example.com\t3600\tIN\tSOA\tns.example admin.example"));
      assertEquals("www.example.com\t300\tIN\tA\t10.0.0.5", lines.get(1));
      assertTrue(lines.get(2).startsWith("example.com\t3600\tIN\tSOA\t"));
    }
  }

  @Test
  void unreachableServer_returnsExitCodeOneWithTimeout() throws Exception {
    int freePort;
    try (DatagramSocket probe = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
      freePort = probe.getLocalPort();
    }
    Result result =
        run(
            "--jn-dns",
            "A",
            "-w",
            "200ms",
            "--jn-dns-server",
            "127.0.0.1:" + freePort,
            "example.com");

    assertEquals(1, result.code());
    assertTrue(result.err().contains("timed out"), result.err());
  }

  @Test
  void outputFile_receivesTheRecordLines() throws Exception {
    java.nio.file.Path output = java.nio.file.Files.createTempFile("jnc-dns-out", ".txt");
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));

      Result result =
          run(
              "--jn-dns",
              "A",
              "-o",
              output.toString(),
              "--jn-dns-server",
              server(dns.port()),
              "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals("", result.out());
      assertEquals(
          "example.com\t300\tIN\tA\t93.184.216.34\n",
          java.nio.file.Files.readString(output, StandardCharsets.UTF_8));
    } finally {
      java.nio.file.Files.deleteIfExists(output);
    }
  }

  @Test
  void multipleNames_areQueriedInOrder() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "one.example",
          1,
          DnsTestServer.response(
              "one.example", 1, 0, false, DnsTestServer.rrPointer(1, 60, new byte[] {1, 1, 1, 1})));
      dns.answer(
          "two.example",
          1,
          DnsTestServer.response(
              "two.example", 1, 0, false, DnsTestServer.rrPointer(1, 60, new byte[] {2, 2, 2, 2})));

      Result result =
          run("--jn-dns", "A", "--jn-dns-server", server(dns.port()), "one.example", "two.example");

      assertEquals(0, result.code(), result.err());
      assertEquals(
          "one.example\t60\tIN\tA\t1.1.1.1\ntwo.example\t60\tIN\tA\t2.2.2.2\n", result.out());
    }
  }

  @Test
  void autoMode_queriesAAndAaaaAndReportsTheServer() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));
      dns.answer(
          "example.com",
          28,
          DnsTestServer.response(
              "example.com",
              28,
              0,
              false,
              DnsTestServer.rrPointer(28, 300, InetAddress.getByName("2001:db8::1").getAddress())));

      Result result = run("--jn-dns", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals(
          "example.com\t300\tIN\tA\t93.184.216.34\nexample.com\t300\tIN\tAAAA\t"
              + InetAddress.getByName("2001:db8::1").getHostAddress()
              + "\n",
          result.out());
      assertTrue(
          result.err().contains("dns: querying 127.0.0.1:" + dns.port() + " (--jn-dns-server)"),
          result.err());
    }
  }

  @Test
  void autoMode_ipv4Family_queriesOnlyA() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));

      Result result = run("--jn-dns", "-4", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals("example.com\t300\tIN\tA\t93.184.216.34\n", result.out());
    }
  }

  @Test
  void autoMode_noAaaaRecord_isNotAnError() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));
      dns.answer("example.com", 28, DnsTestServer.response("example.com", 28, 0, false));

      Result result = run("--jn-dns", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals("example.com\t300\tIN\tA\t93.184.216.34\n", result.out());
    }
  }

  @Test
  void autoMode_ipLiteral_queriesPtrWithArpaName() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "5.0.0.10.in-addr.arpa",
          12,
          DnsTestServer.response(
              "5.0.0.10.in-addr.arpa",
              12,
              0,
              false,
              DnsTestServer.rrPointer(12, 600, DnsTestServer.name("host.corp.local"))));

      Result result = run("--jn-dns", "--jn-dns-server", server(dns.port()), "10.0.0.5");

      assertEquals(0, result.code(), result.err());
      assertEquals("10.0.0.5\t600\tIN\tPTR\thost.corp.local\n", result.out());
    }
  }

  @Test
  void explicitPtrWithIpLiteral_alsoUsesArpaAndKeepsStderrSilent() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "5.0.0.10.in-addr.arpa",
          12,
          DnsTestServer.response(
              "5.0.0.10.in-addr.arpa",
              12,
              0,
              false,
              DnsTestServer.rrPointer(12, 600, DnsTestServer.name("host.corp.local"))));

      Result result = run("--jn-dns", "PTR", "--jn-dns-server", server(dns.port()), "10.0.0.5");

      assertEquals(0, result.code(), result.err());
      assertEquals("10.0.0.5\t600\tIN\tPTR\thost.corp.local\n", result.out());
      assertEquals("", result.err());
    }
  }

  @Test
  void autoMode_nxdomainOnFirstType_reportsOnceAndExitsOne() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      Result result = run("--jn-dns", "--jn-dns-server", server(dns.port()), "missing.example");

      assertEquals(1, result.code());
      assertEquals("", result.out());
      assertTrue(result.err().contains("DNS query A missing.example: NXDOMAIN"), result.err());
      assertEquals(1, result.err().lines().filter(line -> line.contains("error:")).count());
    }
  }

  @Test
  void multipleTypes_commaList_areQueriedInOrder() throws Exception {
    try (DnsTestServer dns = new DnsTestServer()) {
      dns.answer(
          "example.com",
          16,
          DnsTestServer.response(
              "example.com",
              16,
              0,
              false,
              DnsTestServer.rrPointer(16, 10, new byte[] {5, 'h', 'e', 'l', 'l', 'o'})));
      dns.answer(
          "example.com",
          1,
          DnsTestServer.response(
              "example.com",
              1,
              0,
              false,
              DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34})));

      Result result =
          run("--jn-dns", "A,TXT", "--jn-dns-server", server(dns.port()), "example.com");

      assertEquals(0, result.code(), result.err());
      assertEquals(
          "example.com\t300\tIN\tA\t93.184.216.34\nexample.com\t10\tIN\tTXT\t\"hello\"\n",
          result.out());
    }
  }
}
