package com.ioleak.jnetcat.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HexDumpTest {

  private static final String NL = System.lineSeparator();

  private static String line(long offset, byte[] data, int start, int length) {
    StringBuilder text = new StringBuilder();
    HexDump.appendLine(text, offset, data, start, length);
    return text.toString();
  }

  @Test
  void appendLine_fullLine_formatsOffsetAsciiThenHex() {
    byte[] data = new byte[16];
    for (int index = 0; index < data.length; index++) {
      data[index] = (byte) index;
    }

    assertEquals(
        "00000000  |................|  00 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E 0F" + NL,
        line(0, data, 0, data.length));
  }

  @Test
  void appendLine_partialLine_padsAsciiColumnAndKeepsHexShort() {
    byte[] data = "ABC".getBytes(StandardCharsets.US_ASCII);

    assertEquals("00000000  |ABC             |  41 42 43" + NL, line(0, data, 0, 3));
  }

  @Test
  void appendLine_nonPrintableBytes_areDotsAndPrintableKeptAsIs() {
    byte[] data = {0x1F, 0x20, 0x7E, 0x7F, (byte) 0x80};

    assertEquals("00000010  |. ~..           |  1F 20 7E 7F 80" + NL, line(0x10, data, 0, 5));
  }

  @Test
  void appendLine_respectsOffsetAndLength() {
    byte[] data = {'X', 'A', 'B', 'Y'};

    assertEquals("00000020  |AB              |  41 42" + NL, line(0x20, data, 1, 2));
  }

  @Test
  void appendLine_largeOffset_keepsEightDigitMinimum() {
    assertEquals("00000100  |A               |  41" + NL, line(0x100, new byte[] {0x41}, 0, 1));
  }

  @Test
  void appendLine_invalidLength_throws() {
    assertThrows(IllegalArgumentException.class, () -> line(0, new byte[16], 0, 0));
    assertThrows(IllegalArgumentException.class, () -> line(0, new byte[16], 0, 17));
  }
}
