package com.ioleak.jnetcat.config;

import java.nio.file.Path;

/** File transfer mode ({@code --jn-send} / {@code --jn-receive}), TCP only. */
public record TransferConfig(Path sendFile, Path receiveFile) {

  public static TransferConfig none() {
    return new TransferConfig(null, null);
  }

  public boolean isSend() {
    return sendFile != null;
  }

  public boolean isReceive() {
    return receiveFile != null;
  }

  public boolean isActive() {
    return isSend() || isReceive();
  }
}
