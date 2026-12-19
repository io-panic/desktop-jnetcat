package com.ioleak.jnetcat.core.ping.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.core.ping.PingResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PingReportsTest {

  private static final Instant GENERATED_AT = Instant.parse("2026-01-02T03:04:05Z");

  private static PingResult up(String host, long... nanos) {
    return PingResult.of(host, "10.0.0.1", null, 443, nanos.length, nanos);
  }

  private static PingResult down(String host) {
    return PingResult.of(host, "10.0.0.9", null, 443, 2, new long[0]);
  }

  @Test
  void of_computesStatsFromSamples() {
    PingResult result =
        PingResult.of(
            "h", "10.0.0.1", null, 443, 4, new long[] {5_000_000L, 1_000_000L, 3_000_000L});

    assertEquals(4, result.attempts());
    assertEquals(3, result.succeeded());
    assertEquals(1.0, result.minMs());
    assertEquals(3.0, result.avgMs());
    assertEquals(3.0, result.medianMs());
    assertEquals(5.0, result.maxMs());
    assertEquals(25, result.lossPct());
    assertTrue(result.up());
  }

  @Test
  void of_evenSamples_medianIsAverageOfMiddlePair() {
    PingResult result =
        PingResult.of("h", "10.0.0.1", null, 443, 2, new long[] {1_000_000L, 5_000_000L});

    assertEquals(3.0, result.medianMs());
  }

  @Test
  void ranked_ordersByAverageThenUnreachable() {
    List<PingResult> ranked =
        PingResult.ranked(List.of(up("slow", 5_000_000L), down("gone"), up("fast", 1_000_000L)));

    assertEquals(List.of("fast", "slow", "gone"), ranked.stream().map(PingResult::host).toList());
    assertEquals("10.0.0.9", ranked.get(2).address());
  }

  @Test
  void textReport_rendersRankingAndUnreachable() {
    String text =
        PingTextReport.render(
            List.of(up("slow", 5_000_000L), down("gone"), up("fast", 1_000_000L)), null);

    assertTrue(text.startsWith("RANK"), text);
    assertTrue(text.contains("fast"), text);
    assertTrue(text.contains("1.0ms"), text);
    assertTrue(text.contains("5.0ms"), text);
    assertTrue(text.indexOf("fast") < text.indexOf("slow"), text);
    assertTrue(text.contains("Unreachable targets:"), text);
    assertTrue(text.contains("gone (10.0.0.9)  0/2 (100% loss)"), text);
    assertFalse(text.contains("more reachable"), text);
  }

  @Test
  void textReport_withTop_hidesRemainingTargets() {
    String text =
        PingTextReport.render(
            List.of(up("slow", 5_000_000L), down("gone"), up("fast", 1_000_000L)), 1);

    assertTrue(text.contains("fast"), text);
    assertFalse(text.contains("slow"), text);
    assertTrue(text.contains("1 more reachable target(s)"), text);
    assertTrue(text.contains("Unreachable: 1 target(s)"), text);
    assertFalse(text.contains("gone"), text);
  }

  @Test
  void jsonReport_emitsRankStatsAndSummary() {
    String json =
        PingJsonReport.render(
            List.of(up("slow", 5_000_000L), down("gone"), up("fast", 1_000_000L)),
            443,
            2,
            "tcp",
            "2.3.2",
            GENERATED_AT);

    assertTrue(json.contains("\"generatedAt\": \"2026-01-02T03:04:05Z\""), json);
    assertTrue(json.contains("\"protocol\": \"tcp\","), json);
    assertTrue(json.contains("\"port\": 443,"), json);
    assertTrue(json.contains("\"count\": 2,"), json);
    assertTrue(json.contains("\"hosts\": 3,"), json);
    assertTrue(json.contains("\"reachable\": 2"), json);
    assertEquals(2, json.split("\"rank\":", -1).length - 1, json);

    String fastBlock = json.substring(json.indexOf("\"host\": \"fast"));
    assertTrue(json.contains("\"rank\": 1,\n      \"host\": \"fast\""), json);
    assertTrue(json.contains("\"rank\": 2,\n      \"host\": \"slow\""), json);
    assertTrue(fastBlock.contains("\"minMs\": 1.000,"), fastBlock);
    assertTrue(fastBlock.contains("\"avgMs\": 1.000,"), fastBlock);
    String goneBlock = json.substring(json.indexOf("\"host\": \"gone"));
    assertTrue(goneBlock.contains("\"lossPct\": 100"), goneBlock);
    assertFalse(goneBlock.contains("avgMs"), goneBlock);
  }

  @Test
  void jsonReport_escapesHostAndIncludesPtr() {
    PingResult result =
        new PingResult("bad\"host", "10.0.0.1", "ptr.example", 443, 1, 1, 1.0, 1.0, 1.0, 1.0, null);
    String json = PingJsonReport.render(List.of(result), 443, 1, "tcp", "v", GENERATED_AT);

    assertTrue(json.contains("\"host\": \"bad\\\"host\""), json);
    assertTrue(json.contains("\"ptr\": \"ptr.example\""), json);
  }

  @Test
  void csvReport_rendersRankedRowsAndQuotes() {
    PingResult quoted =
        new PingResult("a,b", "10.0.0.2", "ptr", 443, 2, 2, 1.0, 1.5, 1.5, 2.0, null);
    String csv = PingCsvReport.render(List.of(up("fast", 1_000_000L), down("gone"), quoted));

    String[] lines = csv.split("\n");
    assertEquals(
        "rank,host,address,port,attempts,succeeded,lossPct,minMs,avgMs,medianMs,maxMs,ptr,ttl",
        lines[0]);
    assertEquals("1,fast,10.0.0.1,443,1,1,0,1.000,1.000,1.000,1.000,,", lines[1]);
    assertEquals("2,\"a,b\",10.0.0.2,443,2,2,0,1.000,1.500,1.500,2.000,ptr,", lines[2]);
    assertEquals(",gone,10.0.0.9,443,2,0,100,,,,,,", lines[3]);
  }

  @Test
  void icmpReports_showDashPortTtlAndProtocol() {
    PingResult icmpUp =
        PingResult.of(
            "vpn.example", "203.0.113.7", "ptr.example", 0, 2, new long[] {1_000_000L}, 54);
    PingResult icmpDown = PingResult.of("10.0.0.9", "10.0.0.9", null, 0, 2, new long[0], 54);

    String text = PingTextReport.render(List.of(icmpUp, icmpDown), null);
    assertTrue(text.contains("TTL"), text);
    assertTrue(text.contains("  -  "), text);
    assertTrue(text.contains("54"), text);

    String json = PingJsonReport.render(List.of(icmpUp, icmpDown), 0, 2, "icmp", "v", GENERATED_AT);
    assertTrue(json.contains("\"protocol\": \"icmp\","), json);
    assertFalse(json.contains("\"port\""), json);
    assertTrue(json.contains("\"ttl\": 54,"), json);
    String downBlock = json.substring(json.indexOf("\"host\": \"10.0.0.9\""));
    assertFalse(downBlock.contains("ttl"), downBlock);

    String csv = PingCsvReport.render(List.of(icmpUp, icmpDown));
    String[] lines = csv.split("\n");
    assertEquals(
        "1,vpn.example,203.0.113.7,,2,1,50,1.000,1.000,1.000,1.000,ptr.example,54", lines[1]);
    assertEquals(",10.0.0.9,10.0.0.9,,2,0,100,,,,,,", lines[2]);
  }
}
