package com.ioleak.jnetcat.core.transfer;

import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Stream wrappers that count the bytes and compute their SHA-256 on the wire (the outer layer, so
 * the digest always covers what was really transferred, compressed or not).
 */
final class WireDigest {

  private WireDigest() {}

  static MessageDigest sha256() throws IOException {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException ex) {
      throw new IOException("SHA-256 is not available", ex);
    }
  }

  /** {@code AA:BB:...} upper-case hex with colon separators (the {@code --jn-send} format). */
  static String hex(byte[] digest) {
    StringBuilder hex = new StringBuilder(digest.length * 3);
    for (int index = 0; index < digest.length; index++) {
      if (index > 0) {
        hex.append(':');
      }
      hex.append(String.format(Locale.ROOT, "%02X", digest[index]));
    }
    return hex.toString();
  }

  /**
   * Reads up to two bytes from the pushback stream and unreads them; returns true when they are the
   * gzip magic {@code 1F 8B}.
   */
  static boolean peekGzip(PushbackInputStream in) throws IOException {
    byte[] head = new byte[2];
    int read = 0;
    while (read < 2) {
      int value = in.read(head, read, 2 - read);
      if (value == -1) {
        break;
      }
      read += value;
    }
    if (read > 0) {
      in.unread(head, 0, read);
    }
    return read == 2 && (head[0] & 0xFF) == 0x1F && (head[1] & 0xFF) == 0x8B;
  }

  /** Counts and digests every byte written to the wrapped stream. */
  static final class Output extends FilterOutputStream {
    private final MessageDigest digest;
    private long count;

    Output(OutputStream out) throws IOException {
      super(out);
      this.digest = sha256();
    }

    @Override
    public void write(int value) throws IOException {
      out.write(value);
      digest.update((byte) value);
      count++;
    }

    @Override
    public void write(byte[] buffer, int offset, int length) throws IOException {
      out.write(buffer, offset, length);
      digest.update(buffer, offset, length);
      count += length;
    }

    long bytes() {
      return count;
    }

    String hexDigest() {
      return hex(digest.digest());
    }
  }

  /** Counts and digests every byte read from the wrapped stream. */
  static final class Input extends FilterInputStream {
    private final MessageDigest digest;
    private long count;

    Input(InputStream in) throws IOException {
      super(in);
      this.digest = sha256();
    }

    @Override
    public int read() throws IOException {
      int value = in.read();
      if (value != -1) {
        digest.update((byte) value);
        count++;
      }
      return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
      int read = in.read(buffer, offset, length);
      if (read > 0) {
        digest.update(buffer, offset, read);
        count += read;
      }
      return read;
    }

    long bytes() {
      return count;
    }

    String hexDigest() {
      return hex(digest.digest());
    }
  }

  /** Output stream whose {@code close()} only flushes (the socket stays open for the caller). */
  static final class NonClosingOutput extends FilterOutputStream {
    NonClosingOutput(OutputStream out) {
      super(out);
    }

    @Override
    public void close() throws IOException {
      out.flush();
    }
  }
}
