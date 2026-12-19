package com.ioleak.jnetcat.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HexOutputTest {

  private static final String NL = System.lineSeparator();

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final HexOutput hex = new HexOutput(out);

  private String output() {
    return out.toString(StandardCharsets.UTF_8);
  }

  @Test
  void onData_fullLine_formatsOffsetHexAndAscii() {
    byte[] data = new byte[16];
    for (int i = 0; i < data.length; i++) {
      data[i] = (byte) i;
    }

    hex.onData(Direction.IN, data, 0, data.length);

    assertEquals(
        "IN  00000000  00 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E 0F  ................" + NL,
        output());
  }

  @Test
  void onData_partialLine_padsHexAndAscii() {
    byte[] data = "ABC".getBytes(StandardCharsets.US_ASCII);

    hex.onData(Direction.IN, data, 0, data.length);

    // prefix(14) + hex block(48) + separator(1) + ascii(3) = 66 chars
    assertEquals("IN  00000000  41 42 43" + " ".repeat(41) + "ABC" + NL, output());
  }

  @Test
  void onData_offsetContinuesAcrossChunks() {
    hex.onData(Direction.IN, new byte[] {1, 2}, 0, 2);
    hex.onData(Direction.IN, new byte[] {3, 4}, 0, 2);

    assertTrue(output().contains("IN  00000000  01 02"), output());
    assertTrue(output().contains("IN  00000002  03 04"), output());
  }

  @Test
  void onData_outDirection_hasItsOwnLabelAndOffset() {
    hex.onData(Direction.OUT, new byte[] {0x41}, 0, 1);
    hex.onData(Direction.IN, new byte[] {0x42}, 0, 1);
    hex.onData(Direction.OUT, new byte[] {0x43}, 0, 1);

    assertTrue(output().contains("OUT 00000000  41"), output());
    assertTrue(output().contains("IN  00000000  42"), output());
    assertTrue(output().contains("OUT 00000001  43"), output());
  }

  @Test
  void onData_nonPrintableBytes_areRenderedAsDots() {
    byte[] data = {0x1F, 0x20, 0x7E, 0x7F, (byte) 0x80};

    hex.onData(Direction.IN, data, 0, data.length);

    assertTrue(output().endsWith(" . ~.." + NL), output());
  }

  @Test
  void onData_zeroLength_writesNothing() {
    hex.onData(Direction.IN, new byte[4], 0, 0);

    assertEquals("", output());
  }

  @Test
  void onData_respectsOffsetAndLength() {
    byte[] data = {'X', 'A', 'B', 'Y'};

    hex.onData(Direction.IN, data, 1, 2);

    assertTrue(output().contains("IN  00000000  41 42"), output());
    assertTrue(output().endsWith(" AB" + NL), output());
  }

  @Test
  void onData_withTimestamp_prefixesFirstChunkWithTimeAndZeroDelta() {
    ByteArrayOutputStream timedOut = new ByteArrayOutputStream();
    HexOutput timed = new HexOutput(timedOut, true);

    timed.onData(Direction.IN, "AB".getBytes(StandardCharsets.US_ASCII), 0, 2);

    String line = timedOut.toString(StandardCharsets.UTF_8);
    assertTrue(
        line.matches("\\[\\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\+0\\.000s\\] IN  00000000  41 42.*" + NL),
        line);
  }

  @Test
  void onData_withTimestamp_secondChunkHasNonNegativeDelta() {
    ByteArrayOutputStream timedOut = new ByteArrayOutputStream();
    HexOutput timed = new HexOutput(timedOut, true);

    timed.onData(Direction.IN, new byte[] {1}, 0, 1);
    timed.onData(Direction.OUT, new byte[] {2}, 0, 1);

    String[] lines = timedOut.toString(StandardCharsets.UTF_8).split("\\R");
    assertEquals(2, lines.length);
    assertTrue(
        lines[1].matches(
            "\\[\\d{2}:\\d{2}:\\d{2}\\.\\d{3} \\+\\d+\\.\\d{3}s\\] OUT 00000000  02.*"),
        lines[1]);
  }

  @Test
  void onData_withTimestamp_multiLineChunkIndentsContinuationLines() {
    ByteArrayOutputStream timedOut = new ByteArrayOutputStream();
    HexOutput timed = new HexOutput(timedOut, true);

    timed.onData(Direction.IN, new byte[20], 0, 20);

    String[] lines = timedOut.toString(StandardCharsets.UTF_8).split("\\R");
    assertEquals(2, lines.length);
    int prefixLength = lines[0].indexOf("IN ");
    assertEquals(23, prefixLength, lines[0]);
    assertEquals(
        " ".repeat(prefixLength) + "IN  00000010",
        lines[1].substring(0, prefixLength + "IN  00000010".length()));
  }
}
