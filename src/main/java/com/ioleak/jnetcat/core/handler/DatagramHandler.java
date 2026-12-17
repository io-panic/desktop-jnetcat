package com.ioleak.jnetcat.core.handler;

public interface DatagramHandler {

  /**
   * Called for every received datagram.
   *
   * @return payload to send back to the sender, or {@code null} / empty when there is no reply
   */
  byte[] onData(byte[] datagram);
}
