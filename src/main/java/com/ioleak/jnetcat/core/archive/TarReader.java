package com.ioleak.jnetcat.core.archive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Streaming ustar archive reader used by the directory transfer ({@code --jn-receive-dir}): ustar
 * headers, PAX extended headers ({@code path}, {@code size}), GNU base-256 numbers and GNU long
 * names ({@code L}). Link entries (hard links, symlinks) and special files are refused: a directory
 * transfer never contains one.
 */
public final class TarReader {

  public enum Kind {
    FILE,
    DIRECTORY
  }

  /** One archive entry; {@code size} is the number of content bytes of a file entry. */
  public record Entry(String name, Kind kind, long size, long mtimeSeconds, int mode) {}

  private static final int BLOCK_SIZE = TarWriter.BLOCK_SIZE;
  private static final int MAX_METADATA_SIZE = 1_048_576;
  private static final int COPY_BUFFER = 8192;

  private final InputStream in;
  private Entry pending;
  private boolean finished;

  public TarReader(InputStream in) {
    this.in = in;
  }

  /**
   * Reads the next entry.
   *
   * @return the next entry, or {@code null} at the end of the archive
   */
  public Entry next() throws IOException {
    if (finished) {
      return null;
    }
    Map<String, String> pax = new LinkedHashMap<>();
    String longName = null;
    while (true) {
      byte[] block = readBlock();
      if (block == null || isZero(block)) {
        finished = true;
        return null;
      }
      String headerName = headerName(block);
      verifyChecksum(block, headerName);
      char type = (char) (block[156] & 0xFF);
      long size = parseNumber(block, 124, 12);
      long mtime = parseNumber(block, 136, 12);
      int mode = (int) parseNumber(block, 100, 8);
      switch (type) {
        case 'x', 'g' -> {
          byte[] data = readMetadata(size);
          if (type == 'x') {
            parsePax(data, pax);
          }
        }
        case 'L' -> longName = trimNul(new String(readMetadata(size), StandardCharsets.UTF_8));
        case 'K' -> readMetadata(size);
        case '0', '\0', '7' -> {
          String name = entryName(headerName, longName, pax);
          pending = new Entry(name, Kind.FILE, paxSize(pax, size), mtime, mode);
          return pending;
        }
        case '5' -> {
          if (size > 0) {
            skipData(size);
          }
          String name = entryName(headerName, longName, pax);
          pending = new Entry(name, Kind.DIRECTORY, 0, mtime, mode);
          return pending;
        }
        case '1', '2', '3', '4', '6' ->
            throw new IOException(
                "Archive contains a link or special entry (unsupported): " + headerName);
        default ->
            throw new IOException("Unsupported tar entry type '" + type + "' for " + headerName);
      }
    }
  }

  /** Streams the content of the current file entry into {@code destination}. */
  public void readFile(OutputStream destination) throws IOException {
    if (pending == null || pending.kind() != Kind.FILE) {
      throw new IllegalStateException("No file entry to read");
    }
    byte[] buffer = new byte[COPY_BUFFER];
    long remaining = pending.size();
    while (remaining > 0) {
      int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
      if (read == -1) {
        throw new IOException("Truncated tar entry: " + pending.name());
      }
      destination.write(buffer, 0, read);
      remaining -= read;
    }
    skipPadding(pending.size());
    pending = null;
  }

  /** Discards the content of the current entry. */
  public void skipFile() throws IOException {
    if (pending == null) {
      return;
    }
    skipData(pending.size());
    pending = null;
  }

  private byte[] readBlock() throws IOException {
    byte[] block = new byte[BLOCK_SIZE];
    int read = 0;
    while (read < BLOCK_SIZE) {
      int value = in.read(block, read, BLOCK_SIZE - read);
      if (value == -1) {
        if (read == 0) {
          return null;
        }
        throw new IOException("Truncated tar archive");
      }
      read += value;
    }
    return block;
  }

  private byte[] readMetadata(long size) throws IOException {
    if (size < 0 || size > MAX_METADATA_SIZE) {
      throw new IOException("Tar metadata block too large: " + size + " bytes");
    }
    byte[] data = new byte[(int) size];
    readFully(data, 0, data.length);
    skipPadding(size);
    return data;
  }

  private void readFully(byte[] target, int offset, int length) throws IOException {
    int read = 0;
    while (read < length) {
      int value = in.read(target, offset + read, length - offset - read);
      if (value == -1) {
        throw new IOException("Truncated tar archive");
      }
      read += value;
    }
  }

  private void skipData(long size) throws IOException {
    byte[] buffer = new byte[COPY_BUFFER];
    long remaining = size;
    while (remaining > 0) {
      int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
      if (read == -1) {
        throw new IOException("Truncated tar archive");
      }
      remaining -= read;
    }
    skipPadding(size);
  }

  private void skipPadding(long size) throws IOException {
    int padding = (int) ((BLOCK_SIZE - (size % BLOCK_SIZE)) % BLOCK_SIZE);
    if (padding > 0) {
      readFully(new byte[padding], 0, padding);
    }
  }

  private static boolean isZero(byte[] block) {
    for (byte value : block) {
      if (value != 0) {
        return false;
      }
    }
    return true;
  }

  private static void verifyChecksum(byte[] block, String name) throws IOException {
    long stored = parseNumber(block, 148, 8);
    long sum = 0;
    for (int index = 0; index < BLOCK_SIZE; index++) {
      sum += index >= 148 && index < 156 ? ' ' : block[index] & 0xFF;
    }
    if (stored != sum) {
      throw new IOException("Invalid tar header checksum for " + name);
    }
  }

  /** Parses an octal number field or a GNU base-256 binary field. */
  private static long parseNumber(byte[] block, int offset, int length) throws IOException {
    if ((block[offset] & 0x80) != 0) {
      long value = block[offset] & 0x7F;
      for (int index = 1; index < length; index++) {
        value = (value << 8) | (block[offset + index] & 0xFF);
      }
      return value;
    }
    long value = 0;
    boolean digits = false;
    for (int index = offset; index < offset + length; index++) {
      byte current = block[index];
      if (current == 0 || current == ' ') {
        if (digits) {
          break;
        }
        continue;
      }
      if (current < '0' || current > '7') {
        throw new IOException("Invalid number in tar header");
      }
      value = (value << 3) | (current - '0');
      digits = true;
    }
    return value;
  }

  private static String headerName(byte[] block) {
    String name = cString(block, 0, 100);
    String prefix = cString(block, 345, 155);
    return prefix.isEmpty() ? name : prefix + "/" + name;
  }

  private static String cString(byte[] data, int offset, int length) {
    int end = offset;
    while (end < data.length && end < offset + length && data[end] != 0) {
      end++;
    }
    return new String(data, offset, end - offset, StandardCharsets.UTF_8);
  }

  private static String entryName(String headerName, String longName, Map<String, String> pax) {
    if (longName != null) {
      return longName;
    }
    String path = pax.get("path");
    return path != null && !path.isEmpty() ? path : headerName;
  }

  private static long paxSize(Map<String, String> pax, long fallback) throws IOException {
    String size = pax.get("size");
    if (size == null) {
      return fallback;
    }
    try {
      return Long.parseLong(size.trim());
    } catch (NumberFormatException ex) {
      throw new IOException("Invalid PAX size record: " + size);
    }
  }

  private static String trimNul(String text) {
    int end = text.indexOf('\0');
    return end < 0 ? text : text.substring(0, end);
  }

  private static void parsePax(byte[] data, Map<String, String> into) throws IOException {
    int index = 0;
    while (index < data.length) {
      int space = index;
      while (space < data.length && data[space] != ' ') {
        space++;
      }
      if (space >= data.length) {
        throw new IOException("Invalid PAX record");
      }
      int length;
      try {
        length =
            Integer.parseInt(new String(data, index, space - index, StandardCharsets.US_ASCII));
      } catch (NumberFormatException ex) {
        throw new IOException("Invalid PAX record length", ex);
      }
      int recordEnd = index + length;
      if (length <= 0 || recordEnd > data.length || data[recordEnd - 1] != '\n') {
        throw new IOException("Invalid PAX record");
      }
      String record =
          new String(data, space + 1, recordEnd - 1 - (space + 1), StandardCharsets.UTF_8);
      int equals = record.indexOf('=');
      if (equals > 0) {
        into.put(record.substring(0, equals), record.substring(equals + 1));
      }
      index = recordEnd;
    }
  }
}
