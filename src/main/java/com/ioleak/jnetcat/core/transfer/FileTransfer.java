package com.ioleak.jnetcat.core.transfer;

import com.ioleak.jnetcat.config.Compression;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;

/**
 * Streams a file over a TCP connection while computing its SHA-256 ({@code --jn-send} / {@code
 * --jn-receive}). With {@link Compression#GZIP} the sender compresses the stream and the receiver
 * decompresses it ({@code --jn-gzip}); the byte count and the SHA-256 always cover the bytes really
 * transferred on the wire.
 */
public final class FileTransfer {

  private static final Log LOG = Log.of(FileTransfer.class);
  private static final int BUFFER_SIZE = 8192;

  public record Result(long bytes, String sha256) {}

  private FileTransfer() {}

  public static Result send(OutputStream out, Path file) throws IOException {
    return send(out, file, Compression.NONE);
  }

  public static Result send(OutputStream out, Path file, Compression compression)
      throws IOException {
    if (file == null || !Files.isRegularFile(file)) {
      throw new IOException("Send file not found: " + file);
    }

    WireDigest.Output wire = new WireDigest.Output(out);
    try (InputStream in = Files.newInputStream(file)) {
      if (compression == Compression.GZIP) {
        compress(in, wire);
      } else {
        copy(in, wire);
      }
      wire.flush();
    }
    return new Result(wire.bytes(), wire.hexDigest());
  }

  public static Result receive(InputStream in, Path file) throws IOException {
    return receive(in, file, Compression.NONE);
  }

  public static Result receive(InputStream in, Path file, Compression compression)
      throws IOException {
    if (file == null) {
      throw new IOException("Receive file is not set");
    }

    WireDigest.Input wire = new WireDigest.Input(in);
    PushbackInputStream peeked = new PushbackInputStream(wire, 2);
    boolean gzipped = WireDigest.peekGzip(peeked);
    if (compression == Compression.GZIP && !gzipped) {
      throw new IOException(
          "Peer did not send a gzip stream (missing 1F 8B header); remove --jn-gzip if the sender"
              + " did not compress");
    }
    if (compression == Compression.NONE && gzipped) {
      LOG.warn(
          "Received data looks gzip-compressed but --jn-gzip is not set; writing the raw bytes to"
              + " {}",
          file);
    }

    try (OutputStream out = Io.openOutput(file, false)) {
      if (compression == Compression.GZIP) {
        decompress(peeked, out);
      } else {
        copy(peeked, out);
      }
    }
    return new Result(wire.bytes(), wire.hexDigest());
  }

  private static void compress(InputStream in, OutputStream wire) throws IOException {
    // The wrapper keeps the socket open when the gzip stream is closed (finish + flush only).
    try (GZIPOutputStream gzip =
        new GZIPOutputStream(new WireDigest.NonClosingOutput(wire), BUFFER_SIZE)) {
      copy(in, gzip);
    }
  }

  private static void decompress(InputStream in, OutputStream out) throws IOException {
    try (GZIPInputStream gzip = new GZIPInputStream(in, BUFFER_SIZE)) {
      copy(gzip, out);
    } catch (ZipException ex) {
      throw new IOException("Compressed stream is corrupt (" + ex.getMessage() + ")", ex);
    } catch (EOFException ex) {
      throw new IOException("Compressed stream is truncated", ex);
    }
  }

  static void copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[BUFFER_SIZE];
    int read;
    while ((read = in.read(buffer)) != -1) {
      out.write(buffer, 0, read);
    }
  }
}
