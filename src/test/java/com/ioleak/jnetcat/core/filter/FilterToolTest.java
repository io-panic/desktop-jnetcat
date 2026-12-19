package com.ioleak.jnetcat.core.filter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.RunConfig;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FilterToolTest {

  private static final String SHA256_HELLO =
      "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824";
  private static final String MD5_HELLO = "5d41402abc4b2a76b9719d911017c592";
  private static final String NL = System.lineSeparator();

  @TempDir Path tempDir;

  private record Outcome(int code, byte[] out, String err) {

    String text() {
      return new String(out, StandardCharsets.UTF_8);
    }
  }

  private static Outcome run(RunConfig config, byte[] stdin) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    ByteArrayOutputStream err = new ByteArrayOutputStream();
    int code;
    try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
      code = new FilterTool(config, new ByteArrayInputStream(stdin)).execute(outStream, errStream);
    }
    return new Outcome(code, out.toByteArray(), err.toString(StandardCharsets.UTF_8));
  }

  private static RunConfig hashConfig(HashAlgorithm algorithm, String expected, String... inputs) {
    return RunConfig.builder()
        .mode(Mode.FILTER)
        .hashAlgorithm(algorithm)
        .hashCheck(expected)
        .filterInputs(List.of(inputs))
        .build();
  }

  private static RunConfig encodeConfig(CodecFormat format, String... inputs) {
    return RunConfig.builder()
        .mode(Mode.FILTER)
        .encodeFormat(format)
        .filterInputs(List.of(inputs))
        .build();
  }

  private static RunConfig decodeConfig(CodecFormat format, String... inputs) {
    return RunConfig.builder()
        .mode(Mode.FILTER)
        .decodeFormat(format)
        .filterInputs(List.of(inputs))
        .build();
  }

  private static RunConfig hexdumpConfig(String... inputs) {
    return RunConfig.builder()
        .mode(Mode.FILTER)
        .hexdump(true)
        .filterInputs(List.of(inputs))
        .build();
  }

  @Test
  void hash_stdin_printsSha256sumLine() throws IOException {
    Outcome outcome =
        run(hashConfig(HashAlgorithm.SHA256, null), "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(0, outcome.code());
    assertEquals(SHA256_HELLO + "  -\n", outcome.text());
    assertEquals("", outcome.err());
  }

  @Test
  void hash_filesAndEmptyFile_printOneLinePerInput() throws IOException {
    Path first = tempDir.resolve("a.txt");
    Path empty = tempDir.resolve("empty.bin");
    Files.writeString(first, "hello", StandardCharsets.UTF_8);
    Files.write(empty, new byte[0]);

    Outcome outcome =
        run(
            hashConfig(HashAlgorithm.SHA256, null, first.toString(), empty.toString()),
            new byte[0]);

    assertEquals(0, outcome.code());
    String[] lines = outcome.text().split("\n");
    assertEquals(2, lines.length);
    assertEquals(SHA256_HELLO + "  " + first, lines[0]);
    assertEquals(
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855  " + empty, lines[1]);
  }

  @Test
  void hash_md5_matchesKnownVector() throws IOException {
    Outcome outcome =
        run(hashConfig(HashAlgorithm.MD5, null), "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(MD5_HELLO + "  -\n", outcome.text());
  }

  @Test
  void hashCheck_match_printsOkAndReturnsZero() throws IOException {
    String colon =
        "2C:F2:4D:BA:5F:B0:A3:0E:26:E8:3B:2A:C5:B9:E2:9E:1B:16:1E:5C:1F:A7:42:5E:73:04:33:62:93:8B:98:24";
    Outcome outcome =
        run(
            hashConfig(HashAlgorithm.SHA256, "sha256:" + colon),
            "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(0, outcome.code());
    assertTrue(outcome.text().startsWith(SHA256_HELLO + "  -"), outcome.text());
    assertEquals("OK  - (sha256)", outcome.err().trim());
  }

  @Test
  void hashCheck_mismatch_returnsOne() throws IOException {
    Outcome outcome =
        run(
            hashConfig(HashAlgorithm.SHA256, "0".repeat(64)),
            "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(1, outcome.code());
    assertTrue(outcome.err().startsWith("MISMATCH  - (sha256): expected "), outcome.err());
    assertTrue(outcome.err().contains(SHA256_HELLO), outcome.err());
    assertTrue(outcome.text().startsWith(SHA256_HELLO), outcome.text());
  }

  @Test
  void hashCheck_multipleFiles_reportsEveryResult() throws IOException {
    Path file = tempDir.resolve("a.txt");
    Files.writeString(file, "hello", StandardCharsets.UTF_8);

    Outcome outcome =
        run(
            hashConfig(HashAlgorithm.SHA256, SHA256_HELLO, file.toString(), file.toString()),
            new byte[0]);

    assertEquals(0, outcome.code());
    assertEquals(2, outcome.err().split("\n").length);
    assertEquals(2, outcome.text().split("\n").length);
  }

  @Test
  void hash_missingFile_throws() {
    RunConfig config =
        hashConfig(HashAlgorithm.SHA256, null, tempDir.resolve("nope.bin").toString());

    IOException ex = assertThrows(IOException.class, () -> run(config, new byte[0]));
    assertTrue(ex.getMessage().contains("File not found"), ex.getMessage());
  }

  @Test
  void encode_base64_stdinHasNoNewline() throws IOException {
    Outcome outcome =
        run(encodeConfig(CodecFormat.BASE64), "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(0, outcome.code());
    assertEquals("aGVsbG8=", outcome.text());
    assertEquals("", outcome.err());
  }

  @Test
  void encode_base64urlAndDecode_roundTripsBinaryBytes() throws IOException {
    byte[] data = {(byte) 0xFB, (byte) 0xFF, (byte) 0xBF};

    Outcome standard = run(encodeConfig(CodecFormat.BASE64), data);
    assertEquals("+/+/", standard.text());

    Outcome url = run(encodeConfig(CodecFormat.BASE64URL), data);
    assertEquals("-_-_", url.text());

    Outcome decoded = run(decodeConfig(CodecFormat.BASE64URL), url.out());
    assertArrayEquals(data, decoded.out());

    Outcome decodedStandard = run(decodeConfig(CodecFormat.BASE64), standard.out());
    assertArrayEquals(data, decodedStandard.out());
  }

  @Test
  void encodeBase64_streaming_largePayloadRoundTrips() throws IOException {
    byte[] payload = new byte[20_000];
    for (int index = 0; index < payload.length; index++) {
      payload[index] = (byte) ((index * 31) & 0xFF);
    }

    Outcome encoded = run(encodeConfig(CodecFormat.BASE64), payload);
    assertEquals(0, encoded.code());
    assertTrue(encoded.out().length == ((payload.length + 2) / 3) * 4);

    Outcome decoded = run(decodeConfig(CodecFormat.BASE64), encoded.out());
    assertArrayEquals(payload, decoded.out());
  }

  @Test
  void decodeBase64_ignoresWhiteSpace() throws IOException {
    Outcome outcome =
        run(decodeConfig(CodecFormat.BASE64), "aGVs\n bG8=\r\n".getBytes(StandardCharsets.UTF_8));

    assertEquals("hello", outcome.text());
  }

  @Test
  void decodeBase64_invalidInput_throws() {
    RunConfig config = decodeConfig(CodecFormat.BASE64);

    IOException ex =
        assertThrows(IOException.class, () -> run(config, "!!!!".getBytes(StandardCharsets.UTF_8)));
    assertTrue(ex.getMessage().contains("Invalid base64 input"), ex.getMessage());
  }

  @Test
  void hex_encodeAndDecode_ignoreSeparators() throws IOException {
    Outcome encoded = run(encodeConfig(CodecFormat.HEX), "hello".getBytes(StandardCharsets.UTF_8));
    assertEquals("68656c6c6f", encoded.text());

    Outcome decoded =
        run(decodeConfig(CodecFormat.HEX), "68:65 6C\n6c 6F".getBytes(StandardCharsets.UTF_8));
    assertEquals("hello", decoded.text());
  }

  @Test
  void hexDecode_invalidInput_throws() {
    RunConfig config = decodeConfig(CodecFormat.HEX);

    IOException badCharacter =
        assertThrows(IOException.class, () -> run(config, "zz".getBytes(StandardCharsets.UTF_8)));
    assertTrue(
        badCharacter.getMessage().contains("Invalid hex input character"),
        badCharacter.getMessage());

    IOException odd =
        assertThrows(IOException.class, () -> run(config, "abc".getBytes(StandardCharsets.UTF_8)));
    assertTrue(odd.getMessage().contains("odd number"), odd.getMessage());
  }

  @Test
  void outputFile_receivesHashAndEncodedData() throws IOException {
    Path outFile = tempDir.resolve("nested/out.b64");
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .encodeFormat(CodecFormat.BASE64)
            .filterInputs(List.of())
            .outputFile(outFile)
            .build();

    Outcome first = run(config, "hi".getBytes(StandardCharsets.UTF_8));
    assertEquals(0, first.code());
    assertEquals("", first.text());
    assertEquals("aGk=", Files.readString(outFile, StandardCharsets.UTF_8));

    RunConfig append =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .encodeFormat(CodecFormat.BASE64)
            .outputFile(outFile)
            .appendOutput(true)
            .build();
    run(append, "!".getBytes(StandardCharsets.UTF_8));
    assertEquals("aGk=IQ==", Files.readString(outFile, StandardCharsets.UTF_8));
  }

  @Test
  void hash_outputFile_receivesLineAndMismatchExitCode() throws IOException {
    Path outFile = tempDir.resolve("hash.txt");
    RunConfig config =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .hashAlgorithm(HashAlgorithm.MD5)
            .hashCheck("00000000000000000000000000000000")
            .outputFile(outFile)
            .build();

    Outcome outcome = run(config, "hello".getBytes(StandardCharsets.UTF_8));

    assertEquals(1, outcome.code());
    assertEquals(MD5_HELLO + "  -\n", Files.readString(outFile, StandardCharsets.UTF_8));
    assertTrue(outcome.err().contains("MISMATCH"), outcome.err());
  }

  @Test
  void new_withNonFilterConfig_throws() {
    RunConfig client = RunConfig.builder().host("127.0.0.1").port(80).build();

    assertThrows(
        IllegalArgumentException.class,
        () -> new FilterTool(client, new ByteArrayInputStream(new byte[0])));
  }

  @Test
  void hexdump_file_printsAsciiLeftHexRight() throws IOException {
    Path file = tempDir.resolve("a.bin");
    Files.write(file, new byte[] {0x41, 0x42, 0x43});

    Outcome outcome = run(hexdumpConfig(file.toString()), new byte[0]);

    assertEquals(0, outcome.code());
    assertEquals("00000000  |ABC             |  41 42 43" + NL, outcome.text());
    assertEquals("", outcome.err());
  }

  @Test
  void hexdump_stdin_continuesOffsetsAcrossLines() throws IOException {
    byte[] data = new byte[20];
    for (int index = 0; index < data.length; index++) {
      data[index] = (byte) ('a' + index);
    }

    Outcome outcome = run(hexdumpConfig(), data);

    assertEquals(0, outcome.code());
    String[] lines = outcome.text().split("\\R");
    assertEquals(2, lines.length);
    assertEquals(
        "00000000  |abcdefghijklmnop|  61 62 63 64 65 66 67 68 69 6A 6B 6C 6D 6E 6F 70", lines[0]);
    assertEquals("00000010  |qrst            |  71 72 73 74", lines[1]);
  }

  @Test
  void hexdump_emptyInput_printsNothing() throws IOException {
    Outcome outcome = run(hexdumpConfig(), new byte[0]);

    assertEquals(0, outcome.code());
    assertEquals("", outcome.text());
    assertEquals("", outcome.err());
  }

  @Test
  void hexdump_outputFileWithAppend_writesOneDumpPerRun() throws IOException {
    Path input = tempDir.resolve("in.bin");
    Files.write(input, "hi".getBytes(StandardCharsets.US_ASCII));
    Path outFile = tempDir.resolve("nested/dump.txt");
    RunConfig first =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .hexdump(true)
            .filterInputs(List.of(input.toString()))
            .outputFile(outFile)
            .build();
    RunConfig append =
        RunConfig.builder()
            .mode(Mode.FILTER)
            .hexdump(true)
            .filterInputs(List.of(input.toString()))
            .outputFile(outFile)
            .appendOutput(true)
            .build();

    Outcome firstOutcome = run(first, new byte[0]);
    Outcome appendOutcome = run(append, new byte[0]);

    assertEquals(0, firstOutcome.code());
    assertEquals(0, appendOutcome.code());
    assertEquals("", firstOutcome.text());
    String expected = "00000000  |hi              |  68 69" + NL;
    assertEquals(expected + expected, Files.readString(outFile, StandardCharsets.UTF_8));
  }

  @Test
  void hexdump_missingFile_throws() {
    assertThrows(IOException.class, () -> run(hexdumpConfig("nope.bin"), new byte[0]));
  }
}
