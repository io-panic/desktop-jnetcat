package com.ioleak.jnetcat.core.ping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class PingOutputParserTest {

  @Test
  void parse_windowsIpv4Reply_readsRttAndTtl() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            """
            Pinging example.com [93.184.216.34] with 32 bytes of data:
            Reply from 93.184.216.34: bytes=32 time=12ms TTL=54
            Ping statistics for 93.184.216.34:
                Packets: Sent = 1, Received = 1, Lost = 0 (0% loss),
            Approximate round trip times in milli-seconds:
                Minimum = 12ms, Maximum = 12ms, Average = 12ms
            """);

    assertTrue(reply.isPresent(), "reply expected");
    assertEquals(12.0, reply.get().rttMs());
    assertEquals(54, reply.get().ttl());
  }

  @Test
  void parse_windowsFrenchReply_readsRttAndTtl() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            """
            Envoi d'une requête 'ping' sur example.com [93.184.216.34] avec 32 octets de données :
            Réponse de 93.184.216.34 : octets=32 temps=15 ms TTL=54
            Statistiques Ping pour 93.184.216.34:
                Paquets : envoyés = 1, reçus = 1, perdus = 0 (perte 0%),
            Durée approximative des boucles en millisecondes :
                Minimum = 15ms, Maximum = 15ms, Moyenne = 15 ms
            """);

    assertEquals(15.0, reply.orElseThrow().rttMs());
    assertEquals(54, reply.get().ttl());
  }

  @Test
  void parse_windowsSubMillisecondReply_isUpperBoundOne() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse("Reply from 127.0.0.1: bytes=32 time<1ms TTL=128");

    assertEquals(1.0, reply.orElseThrow().rttMs());
    assertEquals(128, reply.get().ttl());
  }

  @Test
  void parse_windowsIpv6ReplyWithoutTtl_isStillRecognised() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            """
            Pinging ::1 with 32 bytes of data:
            Reply from ::1: time<1ms
            Ping statistics for ::1:
                Packets: Sent = 1, Received = 1, Lost = 0 (0% loss),
            Approximate round trip times in milli-seconds:
                Minimum = 0ms, Maximum = 0ms, Average = 0ms
            """);

    assertEquals(1.0, reply.orElseThrow().rttMs());
    assertNull(reply.get().ttl());
  }

  @Test
  void parse_linuxIputilsReply_readsRttAndTtlAndIgnoresSummary() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            """
            PING example.com (93.184.216.34) 56(84) bytes of data.
            64 bytes from 93.184.216.34: icmp_seq=1 ttl=54 time=12.3 ms

            --- example.com ping statistics ---
            1 packets transmitted, 1 received, 0% packet loss, time 0ms
            rtt min/avg/max/mdev = 12.300/12.300/12.300/0.000 ms
            """);

    assertEquals(12.3, reply.orElseThrow().rttMs());
    assertEquals(54, reply.get().ttl());
  }

  @Test
  void parse_linuxIpv6SubMillisecondReply_keepsMicroseconds() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            "64 bytes from ::1: icmp_seq=1 ttl=64 time=0.045 ms\n"
                + "rtt min/avg/max/mdev = 0.045/0.045/0.045/0.000 ms");

    assertEquals(0.045, reply.orElseThrow().rttMs());
    assertEquals(64, reply.get().ttl());
  }

  @Test
  void parse_busyboxReply_readsRttAndTtl() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse(
            """
            PING 10.0.0.1 (10.0.0.1): 56 data bytes
            64 bytes from 10.0.0.1: seq=0 ttl=64 time=0.123 ms

            --- 10.0.0.1 ping statistics ---
            1 packets transmitted, 1 packets received, 0% packet loss
            round-trip min/avg/max = 0.123/0.123/0.123 ms
            """);

    assertEquals(0.123, reply.orElseThrow().rttMs());
    assertEquals(64, reply.get().ttl());
  }

  @Test
  void parse_commaDecimal_isNormalised() {
    Optional<PingOutputParser.Reply> reply =
        PingOutputParser.parse("Reply from 10.0.0.1: bytes=32 temps=12,5 ms TTL=54");

    assertEquals(12.5, reply.orElseThrow().rttMs());
    assertEquals(54, reply.get().ttl());
  }

  @Test
  void parse_timeoutAndUnreachable_haveNoReply() {
    assertTrue(PingOutputParser.parse("Request timed out.").isEmpty());
    assertTrue(
        PingOutputParser.parse(
                "Délai d'attente dépassé.\n"
                    + "Statistiques Ping pour 10.0.0.1:\n"
                    + "    Paquets : envoyés = 1, reçus = 0, perdus = 1 (perte 100%),")
            .isEmpty());
    assertTrue(
        PingOutputParser.parse("Reply from 192.168.1.1: Destination host unreachable.").isEmpty());
    assertTrue(
        PingOutputParser.parse(
                """
                Pinging 10.0.0.9 with 32 bytes of data:
                Request timed out.
                Ping statistics for 10.0.0.9:
                    Packets: Sent = 1, Received = 0, Lost = 1 (100% loss),
                Approximate round trip times in milli-seconds:
                    Minimum = 0ms, Maximum = 0ms, Average = 0ms
                """)
            .isEmpty());
    assertTrue(
        PingOutputParser.parse(
                "1 packets transmitted, 0 received, 100% packet loss\n"
                    + "round-trip min/avg/max = 0.0/0.0/0.0 ms")
            .isEmpty());
  }

  @Test
  void parse_nullBlankOrGarbage_isEmpty() {
    assertTrue(PingOutputParser.parse(null).isEmpty());
    assertTrue(PingOutputParser.parse("").isEmpty());
    assertTrue(PingOutputParser.parse("ping: unknown host example.com").isEmpty());
  }
}
