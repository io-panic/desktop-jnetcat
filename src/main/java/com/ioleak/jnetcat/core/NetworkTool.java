package com.ioleak.jnetcat.core;

import java.io.IOException;

public interface NetworkTool extends AutoCloseable {

  /**
   * Blocking call. Returns when the tool has finished: the server was closed,
   * or the client connection ended (EOF, idle timeout or close).
   */
  void start() throws IOException;

  /**
   * Idempotent and thread safe. Unblocks {@link #start()} when called from another thread.
   */
  @Override
  void close();

  /**
   * Actual bound local port, or -1 when the socket is not bound (anymore).
   */
  int localPort();

  boolean isRunning();
}
