package com.ioleak.jnetcat.core.handler;

/**
 * Listen-only handler: data is displayed by the output sink but no reply is ever sent.
 */
public final class BasicHandler implements SocketHandler, DatagramHandler {

  @Override
  public byte[] onData(byte[] data, int length) {
    return null;
  }

  @Override
  public byte[] onData(byte[] datagram) {
    return null;
  }
}
