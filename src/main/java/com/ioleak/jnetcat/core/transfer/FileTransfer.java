package com.ioleak.jnetcat.core.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Streams a file over a TCP connection while computing its SHA-256 ({@code --jn-send} / {@code
 * --jn-receive}).
 */
public final class FileTransfer {

  private static final int BUFFER_SIZE = 8192;

  public record Result(long bytes, String sha256) {}

  private FileTransfer() {}

  public static Result send(OutputStream out, Path file) throws IOException {
    if (file == null || !Files.isRegularFile(file)) {
      throw new IOException("Send file not found: " + file);
    }

    MessageDigest digest = sha256();
    long total = 0;

    try (InputStream in = Files.newInputStream(file)) {
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        digest.update(buffer, 0, read);
        total += read;
      }
      out.flush();
    }

    return new Result(total, hex(digest.digest()));
  }

  public static Result receive(InputStream in, Path file) throws IOException {
    if (file == null) {
      throw new IOException("Receive file is not set");
    }

    Path parent = file.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }

    MessageDigest digest = sha256();
    long total = 0;

    try (OutputStream out =
        Files.newOutputStream(
            file,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE)) {
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = in.read(buffer)) != -1) {
        out.write(buffer, 0, read);
        digest.update(buffer, 0, read);
        total += read;
      }
    }

    return new Result(total, hex(digest.digest()));
  }

  private static MessageDigest sha256() throws IOException {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException ex) {
      throw new IOException("SHA-256 is not available", ex);
    }
  }

  private static String hex(byte[] digest) {
    StringBuilder hex = new StringBuilder(digest.length * 3);
    for (int index = 0; index < digest.length; index++) {
      if (index > 0) {
        hex.append(':');
      }
      hex.append(String.format(Locale.ROOT, "%02X", digest[index]));
    }
    return hex.toString();
  }
}
