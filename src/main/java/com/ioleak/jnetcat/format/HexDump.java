package com.ioleak.jnetcat.format;

import java.util.Locale;

/**
 * Human readable hexdump of a local file ({@code --jn-hexdump}): 16 bytes per line, an 8-digit
 * upper case offset, the ASCII column on the left between pipes and the hex bytes on the right.
 * Printable ASCII ({@code 0x20..0x7E}) is shown as is, every other byte as a dot; the ASCII column
 * is padded with spaces to 16 characters so the hex column stays aligned, and a partial last line
 * only prints the bytes that exist (no trailing padding).
 *
 * <pre>
 * 00000000  |hello           |  68 65 6C 6C 6F
 * </pre>
 */
public final class HexDump {

  public static final int BYTES_PER_LINE = 16;

  private HexDump() {}

  /**
   * Appends one line for {@code length} bytes ({@code 1..16}) starting at {@code start} in {@code
   * data}, with {@code offset} as the position of the first byte in the input.
   */
  public static void appendLine(
      StringBuilder text, long offset, byte[] data, int start, int length) {
    if (length <= 0 || length > BYTES_PER_LINE) {
      throw new IllegalArgumentException(
          "hexdump line length must be between 1 and " + BYTES_PER_LINE + " (got " + length + ")");
    }

    text.append(String.format(Locale.ROOT, "%08X", offset)).append("  |");
    for (int index = 0; index < length; index++) {
      int value = data[start + index] & 0xFF;
      text.append(value >= 0x20 && value <= 0x7E ? (char) value : '.');
    }
    if (length < BYTES_PER_LINE) {
      text.append(" ".repeat(BYTES_PER_LINE - length));
    }
    text.append("|  ");

    for (int index = 0; index < length; index++) {
      if (index > 0) {
        text.append(' ');
      }
      text.append(String.format(Locale.ROOT, "%02X", data[start + index] & 0xFF));
    }
    text.append(System.lineSeparator());
  }
}
