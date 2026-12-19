package com.ioleak.jnetcat.core.filter;

import com.ioleak.jnetcat.config.CodecFormat;
import com.ioleak.jnetcat.config.FilterOptions;
import com.ioleak.jnetcat.config.HashAlgorithm;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.HexDump;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * Local stream filters for {@code --jn-hash}, {@code --jn-encode}/{@code --jn-decode} and {@code
 * --jn-hexdump}.
 *
 * <p>Hash: every input (positional files, {@code -} or none = stdin) is streamed through a {@code
 * MessageDigest} and printed as {@code <hex> <name>} (sha256sum format, lower case, no colons).
 * With {@code --jn-hash-check} the expected digest is compared (case-insensitive, {@code :}
 * separators and an optional {@code <algo>:} prefix accepted): {@code OK <name> (<algo>)} or {@code
 * MISMATCH <name> (<algo>)} on stderr and exit code 1 on any mismatch.
 *
 * <p>Codec: one input (file or stdin) is encoded or decoded to stdout or {@code -o <file>} ({@code
 * --append-output} appends). Base64 and Base64URL are streamed through the JDK encoders; decoding
 * ignores white space (wrapped base64 is accepted), hex decoding ignores white space and {@code :}
 * separators. Invalid input is reported as an error (exit code 1).
 *
 * <p>Hexdump: one input (file or stdin) is streamed by 16-byte lines formatted by {@link HexDump}
 * (offset, ASCII column on the left, hex bytes on the right) to stdout or {@code -o <file>} (ASCII
 * only, so the output is binary safe and line endings follow the platform).
 */
public final class FilterTool {

  private static final int BUFFER_SIZE = 8192;
  private static final int FLUSH_THRESHOLD = 64 * 1024;
  private static final Log LOG = Log.of(FilterTool.class);

  private final RunConfig config;
  private final InputStream stdin;

  public FilterTool(RunConfig config, InputStream stdin) {
    if (!config.isFilter()) {
      throw new IllegalArgumentException(
          "FilterTool requires a filter configuration (--jn-hash, --jn-encode, --jn-decode or"
              + " --jn-hexdump)");
    }
    this.config = config;
    this.stdin = stdin == null ? InputStream.nullInputStream() : stdin;
  }

  /** Runs the configured filter; returns the process exit code (0 ok, 1 mismatch). */
  public int execute(PrintStream out, PrintStream err) throws IOException {
    FilterOptions filter = config.filter();
    Path outputFile = config.output().outputFile();
    OutputStream target = openOutput(out, outputFile);
    try {
      int code;
      if (filter.isHash()) {
        code = hash(filter, target, err);
      } else if (filter.isHexdump()) {
        hexdump(filter, target);
        code = 0;
      } else {
        codec(filter, target);
        code = 0;
      }
      target.flush();
      return code;
    } finally {
      if (outputFile != null) {
        target.close();
      }
    }
  }

  private OutputStream openOutput(PrintStream out, Path file) throws IOException {
    return file == null ? out : Io.openOutput(file, config.output().append());
  }

  private int hash(FilterOptions filter, OutputStream out, PrintStream err) throws IOException {
    HashAlgorithm algorithm = filter.algorithm();
    List<String> inputs = filter.inputs();
    boolean allMatch = true;
    if (inputs.isEmpty()) {
      allMatch = hashOne(algorithm, null, filter.expectedHash(), out, err);
    } else {
      for (String input : inputs) {
        allMatch &= hashOne(algorithm, input, filter.expectedHash(), out, err);
      }
    }
    return allMatch ? 0 : 1;
  }

  private boolean hashOne(
      HashAlgorithm algorithm, String input, String expected, OutputStream out, PrintStream err)
      throws IOException {
    MessageDigest digest = digest(algorithm);
    try (InputStream in = openInput(input)) {
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = in.read(buffer)) != -1) {
        digest.update(buffer, 0, read);
      }
    }
    String hex = HexFormat.of().formatHex(digest.digest());
    String label = label(input);
    out.write((hex + "  " + label + "\n").getBytes(StandardCharsets.UTF_8));
    out.flush();
    if (expected == null) {
      return true;
    }
    boolean match = expected.equals(hex);
    if (match) {
      err.println("OK  " + label + " (" + algorithm.label() + ")");
    } else {
      err.println(
          "MISMATCH  "
              + label
              + " ("
              + algorithm.label()
              + "): expected "
              + expected
              + ", got "
              + hex);
    }
    return match;
  }

  private static MessageDigest digest(HashAlgorithm algorithm) throws IOException {
    try {
      return MessageDigest.getInstance(algorithm.jcaName());
    } catch (NoSuchAlgorithmException ex) {
      throw new IOException(algorithm.label() + " is not available in this runtime", ex);
    }
  }

  private InputStream openInput(String input) throws IOException {
    if (input == null || "-".equals(input)) {
      return new UnclosableInputStream(stdin);
    }
    Path path = Path.of(input);
    if (!Files.isRegularFile(path)) {
      throw new IOException("File not found: " + input);
    }
    return Files.newInputStream(path);
  }

  private static String label(String input) {
    return input == null || "-".equals(input) ? "-" : input;
  }

  private void codec(FilterOptions filter, OutputStream out) throws IOException {
    String input = filter.inputs().isEmpty() ? null : filter.inputs().get(0);
    CodecFormat format = filter.codec();
    try (InputStream in = openInput(input)) {
      if (filter.decode()) {
        decode(format, in, out);
      } else {
        encode(format, in, out);
      }
    }
  }

  private void hexdump(FilterOptions filter, OutputStream out) throws IOException {
    String input = filter.inputs().isEmpty() ? null : filter.inputs().get(0);
    try (InputStream in = openInput(input)) {
      byte[] buffer = new byte[BUFFER_SIZE];
      byte[] line = new byte[HexDump.BYTES_PER_LINE];
      StringBuilder text = new StringBuilder();
      int filled = 0;
      long offset = 0;
      int read;
      while ((read = in.read(buffer)) != -1) {
        int position = 0;
        while (position < read) {
          int copy = Math.min(HexDump.BYTES_PER_LINE - filled, read - position);
          System.arraycopy(buffer, position, line, filled, copy);
          filled += copy;
          position += copy;
          if (filled == HexDump.BYTES_PER_LINE) {
            HexDump.appendLine(text, offset, line, 0, filled);
            offset += filled;
            filled = 0;
            if (text.length() >= FLUSH_THRESHOLD) {
              writeText(out, text);
            }
          }
        }
      }
      if (filled > 0) {
        HexDump.appendLine(text, offset, line, 0, filled);
      }
      if (text.length() > 0) {
        writeText(out, text);
      }
    }
  }

  private static void writeText(OutputStream out, StringBuilder text) throws IOException {
    out.write(text.toString().getBytes(StandardCharsets.US_ASCII));
    text.setLength(0);
  }

  private static void encode(CodecFormat format, InputStream in, OutputStream out)
      throws IOException {
    switch (format) {
      case BASE64 -> encodeBase64(Base64.getEncoder(), in, out);
      case BASE64URL -> encodeBase64(Base64.getUrlEncoder(), in, out);
      case HEX -> encodeHex(in, out);
    }
  }

  private static void encodeBase64(Base64.Encoder encoder, InputStream in, OutputStream out)
      throws IOException {
    OutputStream wrapped = encoder.wrap(new FlushOnlyOutputStream(out));
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    while ((read = in.read(buffer)) != -1) {
      wrapped.write(buffer, 0, read);
    }
    wrapped.close();
  }

  private static void encodeHex(InputStream in, OutputStream out) throws IOException {
    HexFormat format = HexFormat.of();
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    while ((read = in.read(buffer)) != -1) {
      out.write(format.formatHex(buffer, 0, read).getBytes(StandardCharsets.US_ASCII));
    }
  }

  private static void decode(CodecFormat format, InputStream in, OutputStream out)
      throws IOException {
    if (format == CodecFormat.HEX) {
      decodeHex(in, out);
      return;
    }
    Base64.Decoder decoder =
        format == CodecFormat.BASE64 ? Base64.getDecoder() : Base64.getUrlDecoder();
    InputStream decoded = decoder.wrap(new WhitespaceSkippingInputStream(in));
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    try {
      while ((read = decoded.read(buffer)) != -1) {
        out.write(buffer, 0, read);
      }
    } catch (IOException ex) {
      throw new IOException("Invalid " + format.label() + " input (" + ex.getMessage() + ")", ex);
    }
  }

  private static void decodeHex(InputStream in, OutputStream out) throws IOException {
    byte[] chunk = new byte[BUFFER_SIZE];
    byte[] bytes = new byte[BUFFER_SIZE];
    int count = 0;
    int pending = -1;
    int read;
    while ((read = in.read(chunk)) != -1) {
      for (int index = 0; index < read; index++) {
        int value = chunk[index] & 0xFF;
        if (value == ':' || isWhitespace(value)) {
          continue;
        }
        int nibble = hexDigit(value);
        if (nibble < 0) {
          throw new IOException("Invalid hex input character '" + (char) value + "'");
        }
        if (pending < 0) {
          pending = nibble;
        } else {
          bytes[count++] = (byte) ((pending << 4) | nibble);
          pending = -1;
          if (count == bytes.length) {
            out.write(bytes, 0, count);
            count = 0;
          }
        }
      }
    }
    if (pending >= 0) {
      throw new IOException("Invalid hex input: odd number of hex digits");
    }
    if (count > 0) {
      out.write(bytes, 0, count);
    }
  }

  private static int hexDigit(int value) {
    if (value >= '0' && value <= '9') {
      return value - '0';
    }
    if (value >= 'a' && value <= 'f') {
      return value - 'a' + 10;
    }
    if (value >= 'A' && value <= 'F') {
      return value - 'A' + 10;
    }
    return -1;
  }

  private static boolean isWhitespace(int value) {
    return value == ' ' || value == '\t' || value == '\r' || value == '\n' || value == '\f';
  }

  /** Read-only stdin wrapper: closing the filter stream never closes the process stdin. */
  private static final class UnclosableInputStream extends FilterInputStream {

    UnclosableInputStream(InputStream in) {
      super(in);
    }

    @Override
    public void close() {
      // keep stdin open
    }
  }

  /** Forwards writes but only flushes on close, so Base64 wrappers never close stdout. */
  private static final class FlushOnlyOutputStream extends FilterOutputStream {

    FlushOnlyOutputStream(OutputStream out) {
      super(out);
    }

    @Override
    public void close() throws IOException {
      flush();
    }
  }

  /** Skips white space so wrapped Base64 (MIME lines, line breaks, spaces) decodes cleanly. */
  private static final class WhitespaceSkippingInputStream extends InputStream {

    private final InputStream in;
    private final byte[] buffer = new byte[BUFFER_SIZE];
    private int position;
    private int limit;

    WhitespaceSkippingInputStream(InputStream in) {
      this.in = in;
    }

    @Override
    public int read() throws IOException {
      while (true) {
        if (position >= limit) {
          limit = in.read(buffer);
          position = 0;
          if (limit == -1) {
            return -1;
          }
        }
        int value = buffer[position++] & 0xFF;
        if (!isWhitespace(value)) {
          return value;
        }
      }
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
      if (length == 0) {
        return 0;
      }
      int count = 0;
      while (count < length) {
        int value = read();
        if (value == -1) {
          break;
        }
        target[offset + count++] = (byte) value;
      }
      return count == 0 ? -1 : count;
    }
  }
}
