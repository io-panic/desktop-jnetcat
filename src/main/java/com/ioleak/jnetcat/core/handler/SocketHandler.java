package com.ioleak.jnetcat.core.handler;

public interface SocketHandler {

  /**
   * Called for every chunk read from a TCP connection.
   *
   * @return bytes to write back to the client, or {@code null} / empty when there is no reply
   */
  byte[] onData(byte[] data, int length);

  /**
   * Called once when the client half-closed the connection (EOF on the input stream).
   *
   * @return bytes to write back to the client, or {@code null} / empty when there is no reply
   */
  default byte[] onEndOfStream() {
    return null;
  }
}
