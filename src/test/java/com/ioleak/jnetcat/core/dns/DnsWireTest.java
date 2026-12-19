package com.ioleak.jnetcat.core.dns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.core.dns.DnsWire.Message;
import com.ioleak.jnetcat.core.dns.DnsWire.Record;
import com.ioleak.jnetcat.testsupport.DnsTestServer;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class DnsWireTest {

  @Test
  void encodeQuery_buildsKnownWireBytes() {
    byte[] query = DnsWire.encodeQuery(0x1234, "example.com", 1);

    assertEquals(
        "123401000001000000000000076578616d706c6503636f6d0000010001",
        HexFormat.of().formatHex(query));
  }

  @Test
  void encodeQuery_trailingDotAndRootAreHandled() {
    byte[] withDot = DnsWire.encodeQuery(1, "example.com.", 28);
    byte[] without = DnsWire.encodeQuery(1, "example.com", 28);
    assertEquals(HexFormat.of().formatHex(without), HexFormat.of().formatHex(withDot));

    byte[] root = DnsWire.encodeQuery(1, ".", 2);
    assertEquals(0, root[12]);
  }

  @Test
  void encodeQuery_rejectsInvalidNames() {
    assertThrows(IllegalArgumentException.class, () -> DnsWire.encodeQuery(1, "", 1));
    assertThrows(IllegalArgumentException.class, () -> DnsWire.encodeQuery(1, "a..b", 1));
    assertThrows(
        IllegalArgumentException.class, () -> DnsWire.encodeQuery(1, "x".repeat(64) + ".com", 1));
    assertThrows(
        IllegalArgumentException.class,
        () -> DnsWire.encodeQuery(1, ("abcdefghij.").repeat(30) + "com", 1));
  }

  @Test
  void decode_parsesCompressedNamesAndAllRecordTypes() throws Exception {
    byte[] a = DnsTestServer.rrPointer(1, 300, new byte[] {93, (byte) 184, (byte) 216, 34});
    byte[] aaaa =
        DnsTestServer.rrPointer(28, 60, InetAddress.getByName("2001:db8::1").getAddress());
    byte[] txt = DnsTestServer.rrPointer(16, 10, new byte[] {5, 'h', 'e', 'l', 'l', 'o'});
    byte[] mx =
        DnsTestServer.rrPointer(
            15, 120, new byte[] {0, 10, 4, 'm', 'a', 'i', 'l', 3, 'c', 'o', 'm', 0});
    byte[] ptr =
        DnsTestServer.rrPointer(12, 60, new byte[] {4, 'h', 'o', 's', 't', 3, 'c', 'o', 'm', 0});
    byte[] cname = DnsTestServer.rrPointer(5, 60, new byte[] {6, 't', 'a', 'r', 'g', 'e', 't', 0});
    byte[] soa =
        DnsTestServer.rrPointer(
            6,
            900,
            new byte[] {
              2, 'n', 's', 3, 'c', 'o', 'm', 0, 5, 'a', 'd', 'm', 'i', 'n', 3, 'c', 'o', 'm', 0, 0,
              0, 0, 7, 0, 0, 0, 8, 0, 0, 0, 9, 0, 0, 0, 10, 0, 0, 0, 11
            });
    byte[] message =
        DnsTestServer.response("example.com", 255, 0, false, a, aaaa, txt, mx, ptr, cname, soa);

    Message decoded = DnsWire.decode(message);

    assertEquals(0, decoded.rcode());
    assertFalse(decoded.truncated());
    assertEquals(7, decoded.answers().size());
    Record first = decoded.answers().get(0);
    assertEquals("example.com", first.name());
    assertEquals(300, first.ttl());
    assertEquals(1, first.recordClass());
    assertEquals("93.184.216.34", first.data());
    assertEquals("2001:db8:0:0:0:0:0:1", decoded.answers().get(1).data());
    assertEquals("\"hello\"", decoded.answers().get(2).data());
    assertEquals("10 mail.com", decoded.answers().get(3).data());
    assertEquals("host.com", decoded.answers().get(4).data());
    assertEquals("target", decoded.answers().get(5).data());
    assertEquals("ns.com admin.com 7 8 9 10 11", decoded.answers().get(6).data());
  }

  @Test
  void decode_readsRcodeAndTruncatedFlag() throws Exception {
    byte[] message = DnsTestServer.response("missing.example", 1, 3, true);

    Message decoded = DnsWire.decode(message);

    assertEquals(3, decoded.rcode());
    assertTrue(decoded.truncated());
    assertTrue(decoded.answers().isEmpty());
  }

  @Test
  void decode_rejectsTruncatedAndLoopingMessages() {
    assertThrows(IOException.class, () -> DnsWire.decode(new byte[5]));

    byte[] loop =
        new byte[] {
          0, 1, (byte) 0x81, (byte) 0x80, 0, 1, 0, 0, 0, 0, 0, 0, (byte) 0xc0, 0x0c, 0, 1, 0, 1
        };
    IOException error = assertThrows(IOException.class, () -> DnsWire.decode(loop));
    assertTrue(error.getMessage().contains("loop"), error.getMessage());
  }

  @Test
  void decode_unknownTypeIsShownAsHex() throws Exception {
    byte[] record = DnsTestServer.rrPointer(99, 30, new byte[] {1, 2, (byte) 0xff});
    Message decoded = DnsWire.decode(DnsTestServer.response("example.com", 99, 0, false, record));

    assertEquals("0102ff", decoded.answers().get(0).data());
    assertEquals("TYPE99", DnsWire.typeName(99));
  }

  @Test
  void txtWithEscapesAndMultipleStrings_isQuoted() throws Exception {
    byte[] rdata = new byte[] {3, 'a', '"', 'b', 2, 'c', '\\'};
    byte[] record = DnsTestServer.rrPointer(16, 5, rdata);
    Message decoded = DnsWire.decode(DnsTestServer.response("example.com", 16, 0, false, record));

    assertEquals("\"a\\\"b\" \"c\\\\\"", decoded.answers().get(0).data());
  }

  @Test
  void mnemonicsAndNameEncoding_coverCommonValues() {
    assertEquals("NOERROR", DnsWire.rcodeText(0));
    assertEquals("NXDOMAIN", DnsWire.rcodeText(3));
    assertEquals("RCODE11", DnsWire.rcodeText(11));
    assertEquals("A", DnsWire.typeName(1));
    assertEquals("AAAA", DnsWire.typeName(28));
    assertEquals("IN", DnsWire.className(1));
    assertEquals("CLASS7", DnsWire.className(7));

    byte[] encoded = DnsTestServer.name("example.com");
    assertEquals(7, encoded[0] & 0xff);
    assertEquals("example", new String(encoded, 1, 7, StandardCharsets.US_ASCII));
    assertEquals(3, encoded[8] & 0xff);
    assertEquals(0, encoded[encoded.length - 1]);
  }
}
