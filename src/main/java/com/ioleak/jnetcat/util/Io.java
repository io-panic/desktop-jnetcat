package com.ioleak.jnetcat.util;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

public final class Io {

  private Io() {}

  public static void closeQuietly(AutoCloseable closeable) {
    if (closeable == null) {
      return;
    }

    try {
      closeable.close();
    } catch (Exception ignored) {
      // Best effort close
    }
  }

  /**
   * Opens an output file for writing, creating the parent directories when needed. With {@code
   * append} the existing content is kept, otherwise the file is truncated.
   */
  public static OutputStream openOutput(Path path, boolean append) throws IOException {
    Path parent = path.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }

    OpenOption[] options =
        append
            ? new OpenOption[] {
              StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE
            }
            : new OpenOption[] {
              StandardOpenOption.CREATE,
              StandardOpenOption.TRUNCATE_EXISTING,
              StandardOpenOption.WRITE
            };
    return Files.newOutputStream(path, options);
  }
}
