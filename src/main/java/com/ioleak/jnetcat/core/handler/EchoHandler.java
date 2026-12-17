package com.ioleak.jnetcat.core.handler;

import java.util.Arrays;

/**
 * Echo handler: sends back exactly the bytes that were received.
 */
public final class EchoHandler implements SocketHandler, DatagramHandler {

  @Override
  public byte[] onData(byte[] data, int length) {
    return Arrays.copyOf(data, length);
  }

  @Override
  public byte[] onData(byte[] datagram) {
    return datagram.clone();
  }
}
