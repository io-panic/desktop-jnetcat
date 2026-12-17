package com.ioleak.jnetcat.util;

public final class Io {

  private Io() {
  }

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
}
