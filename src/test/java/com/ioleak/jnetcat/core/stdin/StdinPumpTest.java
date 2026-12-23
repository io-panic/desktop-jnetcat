package com.ioleak.jnetcat.core.stdin;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.StdinMode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StdinPumpTest {

  private static RunConfig config(StdinMode mode, boolean crlf) {
    return RunConfig.builder()
        .mode(Mode.CLIENT)
        .host("example.com")
        .port(80)
        .stdinMode(mode)
        .crlf(crlf)
        .build();
  }

  private static List<byte[]> pump(byte[] stdin, StdinMode mode, boolean crlf) throws IOException {
    List<byte[]> chunks = new ArrayList<>();
    new StdinPump(new ByteArrayInputStream(stdin), config(mode, crlf))
        .pump(() -> false, chunk -> chunks.add(chunk));
    return chunks;
  }

  private static byte[] concat(List<byte[]> chunks) {
    int size = 0;
    for (byte[] chunk : chunks) {
      size += chunk.length;
    }
    byte[] result = new byte[size];
    int offset = 0;
    for (byte[] chunk : chunks) {
      System.arraycopy(chunk, 0, result, offset, chunk.length);
      offset += chunk.length;
    }
    return result;
  }

  @Test
  void resolve_autoWithNonTerminalStdin_isRaw() {
    assertEquals(
        StdinMode.RAW,
        StdinPump.resolve(StdinMode.AUTO, false, new ByteArrayInputStream(new byte[0])));
  }

  @Test
  void resolve_crlfForcesLines() {
    assertEquals(
        StdinMode.LINES,
        StdinPump.resolve(StdinMode.RAW, true, new ByteArrayInputStream(new byte[0])));
    assertEquals(
        StdinMode.LINES,
        StdinPump.resolve(StdinMode.AUTO, true, new ByteArrayInputStream(new byte[0])));
  }

  @Test
  void resolve_explicitModesAreKept() {
    assertEquals(
        StdinMode.LINES,
        StdinPump.resolve(StdinMode.LINES, false, new ByteArrayInputStream(new byte[0])));
    assertEquals(
        StdinMode.RAW,
        StdinPump.resolve(StdinMode.RAW, false, new ByteArrayInputStream(new byte[0])));
  }

  @Test
  void pump_raw_keepsBinaryBytesAndAddsNothing() throws IOException {
    byte[] payload = {0x00, 0x01, (byte) 0xFF, '\r', '\n', 'a', 0x7F};

    List<byte[]> chunks = pump(payload, StdinMode.RAW, false);

    assertArrayEquals(payload, concat(chunks));
  }

  @Test
  void pump_lines_appendsLfAndSplitsLines() throws IOException {
    List<byte[]> chunks =
        pump("hello\nworld".getBytes(StandardCharsets.UTF_8), StdinMode.LINES, false);

    assertEquals(2, chunks.size());
    assertEquals("hello\n", new String(chunks.get(0), StandardCharsets.UTF_8));
    assertEquals("world\n", new String(chunks.get(1), StandardCharsets.UTF_8));
  }

  @Test
  void pump_linesWithCrlf_sendsCrlf() throws IOException {
    List<byte[]> chunks = pump("hello\n".getBytes(StandardCharsets.UTF_8), StdinMode.LINES, true);

    assertEquals("hello\r\n", new String(concat(chunks), StandardCharsets.UTF_8));
  }

  @Test
  void pump_autoWithByteArrayInputStream_isBinarySafe() throws IOException {
    byte[] payload = {(byte) 0xC3, 0x28, '\r', 0x00};

    List<byte[]> chunks = pump(payload, StdinMode.AUTO, false);

    assertArrayEquals(payload, concat(chunks));
  }

  @Test
  void pump_stopsWhenClosed() throws IOException {
    byte[] payload = new byte[StdinPump.RAW_BUFFER_SIZE * 3];
    List<byte[]> chunks = new ArrayList<>();
    StdinPump pump = new StdinPump(new ByteArrayInputStream(payload), config(StdinMode.RAW, false));

    pump.pump(() -> !chunks.isEmpty(), chunks::add);

    assertEquals(1, chunks.size());
  }
}
