package com.ioleak.jnetcat.core.archive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Streaming ustar archive writer used by the directory transfer ({@code --jn-send-dir}). Each entry
 * is one 512 byte header followed by the padded data; names longer than 100 bytes, non-ASCII names
 * and sizes above 8 GiB are carried by PAX extended headers ({@code path} / {@code size} records)
 * so the archive stays readable by GNU tar and bsdtar. Nothing is buffered apart from the current
 * header and its PAX records.
 */
public final class TarWriter {

  public static final int BLOCK_SIZE = 512;
  private static final int NAME_FIELD = 100;
  private static final long MAX_OCTAL_SIZE = 077777777777L;
  private static final int COPY_BUFFER = 8192;

  private final OutputStream out;
  private int paxSequence;

  public TarWriter(OutputStream out) {
    this.out = out;
  }

  /** Appends a directory entry; a missing trailing slash is added. */
  public void writeDirectory(String name, long mtimeSeconds, int mode) throws IOException {
    String directoryName = name.endsWith("/") ? name : name + "/";
    writeEntry(directoryName, '5', 0, mtimeSeconds, mode, null);
  }

  /** Appends a regular file entry and copies exactly {@code size} bytes from {@code content}. */
  public void writeFile(String name, long size, long mtimeSeconds, int mode, InputStream content)
      throws IOException {
    writeEntry(name, '0', size, mtimeSeconds, mode, content);
  }

  /** Writes the two zero blocks that end an archive and flushes the stream. */
  public void finish() throws IOException {
    out.write(new byte[BLOCK_SIZE * 2]);
    out.flush();
  }

  private void writeEntry(
      String name, char type, long size, long mtimeSeconds, int mode, InputStream content)
      throws IOException {
    byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
    boolean paxName = nameBytes.length > NAME_FIELD || !isAscii(nameBytes);
    boolean paxSize = size > MAX_OCTAL_SIZE;
    if (paxName || paxSize) {
      Map<String, String> records = new LinkedHashMap<>();
      if (paxName) {
        records.put("path", name);
      }
      if (paxSize) {
        records.put("size", Long.toString(size));
      }
      writePaxHeader(records);
    }

    byte[] header = new byte[BLOCK_SIZE];
    putString(header, 0, NAME_FIELD, paxName ? asciiPlaceholder(nameBytes) : nameBytes);
    putOctal(header, 100, 8, mode);
    putOctal(header, 108, 8, 0);
    putOctal(header, 116, 8, 0);
    putOctal(header, 124, 12, paxSize ? 0 : size);
    putOctal(header, 136, 12, Math.max(0, mtimeSeconds));
    Arrays.fill(header, 148, 156, (byte) ' ');
    header[156] = (byte) type;
    putString(header, 257, 6, "ustar\0".getBytes(StandardCharsets.US_ASCII));
    putString(header, 263, 2, "00".getBytes(StandardCharsets.US_ASCII));
    putOctal(header, 329, 8, 0);
    putOctal(header, 337, 8, 0);
    putChecksum(header);

    out.write(header);
    if (type == '0') {
      copyExact(content, size, name);
      writePadding(size);
    }
  }

  private void writePaxHeader(Map<String, String> records) throws IOException {
    StringBuilder body = new StringBuilder();
    for (Map.Entry<String, String> record : records.entrySet()) {
      body.append(paxRecord(record.getKey(), record.getValue()));
    }
    byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);

    byte[] header = new byte[BLOCK_SIZE];
    putString(
        header, 0, NAME_FIELD, ("PaxHeaders/" + paxSequence++).getBytes(StandardCharsets.US_ASCII));
    putOctal(header, 100, 8, 0644);
    putOctal(header, 108, 8, 0);
    putOctal(header, 116, 8, 0);
    putOctal(header, 124, 12, data.length);
    putOctal(header, 136, 12, 0);
    Arrays.fill(header, 148, 156, (byte) ' ');
    header[156] = (byte) 'x';
    putString(header, 257, 6, "ustar\0".getBytes(StandardCharsets.US_ASCII));
    putString(header, 263, 2, "00".getBytes(StandardCharsets.US_ASCII));
    putOctal(header, 329, 8, 0);
    putOctal(header, 337, 8, 0);
    putChecksum(header);

    out.write(header);
    out.write(data);
    writePadding(data.length);
  }

  /**
   * One PAX record ({@code "<length> <key>=<value>\n"}), where the decimal length counts itself,
   * the space, the key, the value and the newline.
   */
  static String paxRecord(String key, String value) {
    String payload = " " + key + "=" + value + "\n";
    int length = payload.getBytes(StandardCharsets.UTF_8).length + 1;
    while (true) {
      String candidate = length + payload;
      int actual = candidate.getBytes(StandardCharsets.UTF_8).length;
      if (actual == length) {
        return candidate;
      }
      length = actual;
    }
  }

  private void copyExact(InputStream content, long size, String name) throws IOException {
    byte[] buffer = new byte[COPY_BUFFER];
    long remaining = size;
    while (remaining > 0) {
      int read = content.read(buffer, 0, (int) Math.min(buffer.length, remaining));
      if (read == -1) {
        throw new IOException("File changed while sending " + name + " (truncated)");
      }
      out.write(buffer, 0, read);
      remaining -= read;
    }
  }

  private void writePadding(long size) throws IOException {
    int padding = (int) ((BLOCK_SIZE - (size % BLOCK_SIZE)) % BLOCK_SIZE);
    if (padding > 0) {
      out.write(new byte[padding]);
    }
  }

  private static void putChecksum(byte[] header) {
    long sum = 0;
    for (byte value : header) {
      sum += value & 0xFF;
    }
    String text = String.format(Locale.ROOT, "%06o", sum);
    putString(header, 148, 6, text.getBytes(StandardCharsets.US_ASCII));
    header[154] = 0;
    header[155] = ' ';
  }

  private static void putOctal(byte[] header, int offset, int length, long value) {
    String text = String.format(Locale.ROOT, "%0" + (length - 1) + "o", value);
    putString(header, offset, length - 1, text.getBytes(StandardCharsets.US_ASCII));
    header[offset + length - 1] = 0;
  }

  private static void putString(byte[] header, int offset, int length, byte[] value) {
    System.arraycopy(value, 0, header, offset, Math.min(length, value.length));
  }

  private static boolean isAscii(byte[] bytes) {
    for (byte value : bytes) {
      if (value < 0x20 || value >= 0x7F) {
        return false;
      }
    }
    return true;
  }

  /** Printable-ASCII fallback for the ustar name field (the PAX {@code path} record wins). */
  private static byte[] asciiPlaceholder(byte[] name) {
    int start = 0;
    for (int index = name.length - 1; index >= 0; index--) {
      if (name[index] == '/') {
        start = index + 1;
        break;
      }
    }
    int length = Math.min(NAME_FIELD, name.length - start);
    byte[] placeholder = new byte[Math.max(1, length)];
    for (int index = 0; index < length; index++) {
      byte value = name[start + index];
      placeholder[index] = value >= 0x20 && value < 0x7F && value != '\\' ? value : (byte) '_';
    }
    return placeholder;
  }
}
