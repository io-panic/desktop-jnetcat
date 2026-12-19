package com.ioleak.jnetcat.core.scan.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.core.scan.ScanResult;
import com.ioleak.jnetcat.core.scan.ServiceInfo;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScanReportsTest {

  private static final Instant GENERATED = Instant.parse("2026-01-02T03:04:05Z");

  private static ScanResult open(
      String host, int port, String name, String product, String version, String banner) {
    return new ScanResult(
        host,
        port,
        ScanResult.Status.SUCCEEDED,
        2,
        new ServiceInfo(name, product, version, banner, null));
  }

  @Test
  void text_groupsHostsAlignsColumnsAndHidesClosedPortsByDefault() {
    List<ScanResult> results =
        List.of(
            open("127.0.0.1", 22, "ssh", "OpenSSH", "9.6", "SSH-2.0-OpenSSH_9.6"),
            new ScanResult("127.0.0.1", 80, ScanResult.Status.FAILED, 1),
            open("10.0.0.2", 8080, "http", "nginx", "1.25.3", "HTTP/1.1 200 OK"));

    String text = ScanTextReport.render(results, Protocol.TCP, 0);
    List<String> lines = text.lines().toList();

    assertTrue(lines.contains("Scan report for 127.0.0.1"), text);
    assertTrue(lines.contains("Scan report for 10.0.0.2"), text);
    assertTrue(lines.stream().anyMatch(line -> line.startsWith("Host is up (")), text);
    assertTrue(
        text.contains("PORT")
            && text.contains("STATE")
            && text.contains("SERVICE")
            && text.contains("VERSION"),
        text);
    assertTrue(
        lines.stream()
            .anyMatch(
                line ->
                    line.startsWith("22/tcp")
                        && line.contains("open")
                        && line.contains("ssh")
                        && line.contains("OpenSSH 9.6")),
        text);
    assertTrue(
        lines.stream()
            .anyMatch(
                line ->
                    line.startsWith("8080/tcp")
                        && line.contains("open")
                        && line.contains("http")
                        && line.contains("nginx 1.25.3")),
        text);
    assertFalse(lines.stream().anyMatch(line -> line.startsWith("80/tcp")), text);
    assertTrue(text.indexOf("127.0.0.1") < text.indexOf("10.0.0.2"), text);
  }

  @Test
  void text_verbose_showsClosedPortsAndDownHosts() {
    List<ScanResult> results =
        List.of(
            new ScanResult("h", 80, ScanResult.Status.FAILED, 1),
            new ScanResult("h", 81, ScanResult.Status.TIMED_OUT, 200));

    String text = ScanTextReport.render(results, Protocol.TCP, 1);
    List<String> lines = text.lines().toList();

    assertTrue(lines.contains("Host appears down (no open port responded)."), text);
    assertTrue(
        lines.stream().anyMatch(line -> line.startsWith("80/tcp") && line.contains("closed")),
        text);
    assertTrue(
        lines.stream().anyMatch(line -> line.startsWith("81/tcp") && line.contains("filtered")),
        text);
  }

  @Test
  void text_emptyResults_rendersNothing() {
    assertEquals("", ScanTextReport.render(List.of(), Protocol.TCP, 1));
  }

  @Test
  void json_containsHostsPortsServiceAndSummary() {
    List<ScanResult> results =
        List.of(
            open("127.0.0.1", 22, "ssh", "OpenSSH", "9.6", "SSH-2.0-OpenSSH_9.6"),
            new ScanResult("127.0.0.1", 80, ScanResult.Status.FAILED, 1));

    String json = ScanJsonReport.render(results, Protocol.TCP, "2.2.0", GENERATED);

    assertTrue(json.startsWith("{\n"), json);
    assertTrue(json.endsWith("\n}\n"), json);
    assertTrue(json.contains("\"tool\": \"jnetcat\""), json);
    assertTrue(json.contains("\"version\": \"2.2.0\""), json);
    assertTrue(json.contains("\"generatedAt\": \"2026-01-02T03:04:05Z\""), json);
    assertTrue(json.contains("\"protocol\": \"tcp\""), json);
    assertTrue(json.contains("\"host\": \"127.0.0.1\""), json);
    assertTrue(json.contains("\"port\": 22"), json);
    assertTrue(json.contains("\"state\": \"open\""), json);
    assertTrue(json.contains("\"state\": \"closed\""), json);
    assertTrue(json.contains("\"service\": \"ssh\""), json);
    assertTrue(json.contains("\"product\": \"OpenSSH\""), json);
    assertTrue(json.contains("\"version\": \"9.6\""), json);
    assertTrue(json.contains("\"banner\": \"SSH-2.0-OpenSSH_9.6\""), json);
    assertTrue(json.contains("\"hosts\": 1"), json);
    assertTrue(json.contains("\"portsScanned\": 2"), json);
    assertTrue(json.contains("\"portsOpen\": 1"), json);
  }

  @Test
  void json_escapesQuotesBackslashesAndControlCharacters() {
    ScanResult result = open("h", 80, "http", "prod\"uct\\x", "1\n2", "tab\there a\u0001b");

    String json = ScanJsonReport.render(List.of(result), Protocol.TCP, "2.2.0", GENERATED);

    assertTrue(json.contains("prod\\\"uct\\\\x"), json);
    assertTrue(json.contains("1\\n2"), json);
    assertTrue(json.contains("tab\\there a\\u0001b"), json);
  }

  @Test
  void csv_writesHeaderAndEveryState() {
    List<ScanResult> results =
        List.of(
            open("h", 22, "ssh", "OpenSSH", "9.6", "SSH-2.0-OpenSSH_9.6"),
            new ScanResult("h", 80, ScanResult.Status.FAILED, 1));

    String csv = ScanCsvReport.render(results, Protocol.UDP);
    String[] lines = csv.split("\n");

    assertEquals(
        "host,port,protocol,state,latencyMs,service,product,version,banner,tls,address,ptr",
        lines[0]);
    assertEquals(3, lines.length);
    assertEquals("h,22,udp,open,2,ssh,OpenSSH,9.6,SSH-2.0-OpenSSH_9.6,,,", lines[1]);
    assertEquals("h,80,udp,closed,1,,,,,,,", lines[2]);
  }

  @Test
  void text_usesPtrAndAddressInHostHeader() {
    ScanResult result =
        new ScanResult(
            "10.0.0.5",
            22,
            ScanResult.Status.SUCCEEDED,
            2,
            new ServiceInfo("ssh", "OpenSSH", "9.6", null, null),
            "10.0.0.5",
            "web01.corp.local");

    String text = ScanTextReport.render(List.of(result), Protocol.TCP, 0);

    assertTrue(text.contains("Scan report for web01.corp.local (10.0.0.5)\n"), text);
  }

  @Test
  void text_usesLabelAndAddressWhenNoPtr() {
    ScanResult result =
        new ScanResult("localhost", 22, ScanResult.Status.SUCCEEDED, 2, null, "127.0.0.1", null);

    String text = ScanTextReport.render(List.of(result), Protocol.TCP, 0);

    assertTrue(text.contains("Scan report for localhost (127.0.0.1)\n"), text);
  }

  @Test
  void json_emitsAddressAndHostnames() {
    ScanResult result =
        new ScanResult(
            "10.0.0.5",
            22,
            ScanResult.Status.SUCCEEDED,
            2,
            new ServiceInfo("ssh", "OpenSSH", "9.6", "SSH-2.0", null),
            "10.0.0.5",
            "web01.corp.local");

    String json = ScanJsonReport.render(List.of(result), Protocol.TCP, "2.3.0", GENERATED);

    assertTrue(json.contains("\"host\": \"10.0.0.5\""), json);
    assertTrue(json.contains("\"address\": \"10.0.0.5\""), json);
    assertTrue(json.contains("\"hostnames\": [\"web01.corp.local\"]"), json);
  }

  @Test
  void csv_appendsAddressAndPtrColumns() {
    ScanResult result =
        new ScanResult(
            "h", 22, ScanResult.Status.SUCCEEDED, 2, null, "10.0.0.5", "web01.corp.local");

    String csv = ScanCsvReport.render(List.of(result), Protocol.TCP);
    String[] lines = csv.split("\n");

    assertTrue(lines[1].endsWith(",10.0.0.5,web01.corp.local"), lines[1]);
  }

  @Test
  void csv_quotesCommasQuotesAndNewlines() {
    ScanResult result =
        new ScanResult(
            "h",
            8080,
            ScanResult.Status.SUCCEEDED,
            1,
            new ServiceInfo("http", "a,b", "1\"0", "line1\nline2", "tls,info"));

    String csv = ScanCsvReport.render(List.of(result), Protocol.TCP);

    assertTrue(csv.contains("\"a,b\""), csv);
    assertTrue(csv.contains("\"1\"\"0\""), csv);
    assertTrue(csv.contains("\"line1\nline2\""), csv);
    assertTrue(csv.contains("\"tls,info\""), csv);
  }
}
