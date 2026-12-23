package com.ioleak.jnetcat.core.stdin;

import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.StdinMode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Reads stdin for the socket tools. Line mode behaves like Ncat: UTF-8 lines with a trailing LF
 * ({@code \r\n} with {@code -C}). Raw mode copies the bytes as they are read (binary safe, one
 * socket write or UDP datagram per chunk, nothing added). {@code auto} uses raw mode when stdin is
 * not an interactive terminal and line mode when it is; {@code -C} always needs line mode.
 */
public final class StdinPump {

  /** Receives one chunk: a line with its ending, or a raw block of bytes. */
  @FunctionalInterface
  public interface Sender {
    void send(byte[] data) throws IOException;
  }

  /** Block size of the raw mode (same as the socket buffers). */
  public static final int RAW_BUFFER_SIZE = 8192;

  private final InputStream stdin;
  private final StdinMode mode;
  private final boolean crlf;

  public StdinPump(InputStream stdin, RunConfig config) {
    this.stdin = Objects.requireNonNull(stdin, "stdin");
    this.crlf = config.io().crlf();
    this.mode = resolve(config.io().stdinMode(), crlf, stdin);
  }

  /**
   * Effective mode: {@code lines} when {@code -C} is requested or stdin is an interactive terminal
   * ({@code System.in} with a console), the requested explicit mode otherwise.
   */
  public static StdinMode resolve(StdinMode requested, boolean crlf, InputStream stdin) {
    StdinMode mode = requested == null ? StdinMode.AUTO : requested;
    if (crlf) {
      return StdinMode.LINES;
    }
    if (mode != StdinMode.AUTO) {
      return mode;
    }
    return isTerminal(stdin) ? StdinMode.LINES : StdinMode.RAW;
  }

  private static boolean isTerminal(InputStream stdin) {
    return stdin == System.in && System.console() != null;
  }

  public StdinMode mode() {
    return mode;
  }

  /** Pumps stdin until EOF, an error, or until {@code closed} returns true. */
  public void pump(BooleanSupplier closed, Sender sender) throws IOException {
    if (mode == StdinMode.RAW) {
      pumpRaw(closed, sender);
    } else {
      pumpLines(closed, sender);
    }
  }

  private void pumpRaw(BooleanSupplier closed, Sender sender) throws IOException {
    byte[] buffer = new byte[RAW_BUFFER_SIZE];
    int read;
    while (!closed.getAsBoolean() && (read = stdin.read(buffer)) != -1) {
      byte[] chunk = new byte[read];
      System.arraycopy(buffer, 0, chunk, 0, read);
      sender.send(chunk);
    }
  }

  private void pumpLines(BooleanSupplier closed, Sender sender) throws IOException {
    BufferedReader reader =
        new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8));
    String ending = crlf ? "\r\n" : "\n";
    String line;
    while (!closed.getAsBoolean() && (line = reader.readLine()) != null) {
      sender.send((line + ending).getBytes(StandardCharsets.UTF_8));
    }
  }
}
