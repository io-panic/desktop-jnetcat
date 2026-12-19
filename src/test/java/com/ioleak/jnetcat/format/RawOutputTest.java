package com.ioleak.jnetcat.format;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.OutputOptions;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RawOutputTest {

  @TempDir Path tempDir;

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final RawOutput raw = new RawOutput(out);

  @Test
  void onData_inDirection_writesBytesVerbatim() {
    byte[] payload = {0x00, 0x0A, (byte) 0xFF, 'A'};

    raw.onData(Direction.IN, payload, 0, payload.length);

    assertArrayEquals(payload, out.toByteArray());
  }

  @Test
  void onData_outDirection_isIgnoredByDefault() {
    raw.onData(Direction.OUT, new byte[] {1, 2}, 0, 2);

    assertEquals(0, out.size());
  }

  @Test
  void onData_withIncludeSent_writesBothDirections() {
    RawOutput both = new RawOutput(out, true);

    both.onData(Direction.OUT, new byte[] {'A'}, 0, 1);
    both.onData(Direction.IN, new byte[] {'B'}, 0, 1);

    assertArrayEquals(new byte[] {'A', 'B'}, out.toByteArray());
  }

  @Test
  void onData_withOffset_writesOnlySlice() {
    byte[] data = {'X', 'A', 'B', 'Y'};

    raw.onData(Direction.IN, data, 1, 2);

    assertArrayEquals(new byte[] {'A', 'B'}, out.toByteArray());
  }

  @Test
  void silentOutput_neverWrites() {
    ByteArrayOutputStream silentOut = new ByteArrayOutputStream();
    OutputSink sink = OutputSinks.create(OutputFormat.SILENT, silentOut);

    sink.onData(Direction.IN, new byte[] {1, 2, 3}, 0, 3);
    sink.flush();

    assertEquals(0, silentOut.size());
  }

  @Test
  void create_returnsSinkMatchingFormat() {
    OutputStream nullOut = OutputStream.nullOutputStream();

    assertInstanceOf(RawOutput.class, OutputSinks.create(OutputFormat.RAW, nullOut));
    assertInstanceOf(HexOutput.class, OutputSinks.create(OutputFormat.HEX, nullOut));
    assertInstanceOf(SilentOutput.class, OutputSinks.create(OutputFormat.SILENT, nullOut));
  }

  @Test
  void create_withDumpFiles_writesRawAndHexSessionFiles() throws Exception {
    Path outputFile = tempDir.resolve("nested/session.bin");
    Path hexDumpFile = tempDir.resolve("session.hex");
    OutputOptions options =
        new OutputOptions(OutputFormat.SILENT, outputFile, hexDumpFile, false, 0);
    ByteArrayOutputStream stdout = new ByteArrayOutputStream();

    OutputSink sink = OutputSinks.create(options, stdout);
    sink.onData(Direction.OUT, new byte[] {'A'}, 0, 1);
    sink.onData(Direction.IN, new byte[] {'B'}, 0, 1);
    sink.close();

    assertEquals("AB", Files.readString(outputFile, StandardCharsets.UTF_8));
    String hex = Files.readString(hexDumpFile, StandardCharsets.UTF_8);
    assertTrue(hex.contains("OUT 00000000  41"), hex);
    assertTrue(hex.contains("IN  00000000  42"), hex);
    assertEquals(0, stdout.size());
  }

  @Test
  void create_withAppendOutput_appendsToExistingFile() throws Exception {
    Path outputFile = tempDir.resolve("session.bin");
    Files.writeString(outputFile, "X", StandardCharsets.UTF_8);
    OutputOptions options = new OutputOptions(OutputFormat.SILENT, outputFile, null, true, 0);

    OutputSink sink = OutputSinks.create(options, new ByteArrayOutputStream());
    sink.onData(Direction.IN, new byte[] {'Y'}, 0, 1);
    sink.close();

    assertEquals("XY", Files.readString(outputFile, StandardCharsets.UTF_8));
  }
}
