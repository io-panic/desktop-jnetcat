package com.ioleak.jnetcat.core.handler;

import com.ioleak.jnetcat.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Executes the received text as an OS command and returns its output (stdout and stderr merged).
 * Over TCP (line-oriented, like Ncat shells) bytes are buffered per connection until {@code '\n'}
 * and each complete line is one command; a trailing line without newline is executed at EOF. Over
 * UDP each datagram is one command. Commands run to completion: there is no timeout, so the
 * connection is busy until a long command exits. The output returned is capped at {@link
 * #MAX_OUTPUT_BYTES} bytes; extra output is drained and discarded so the command never blocks on a
 * full pipe. This handler runs remote commands: it is opt-in and must be used on trusted networks
 * only.
 */
public final class ExecHandler implements SocketHandler, DatagramHandler {

  private static final Log LOG = Log.of(ExecHandler.class);
  private static final int MAX_OUTPUT_BYTES = 64 * 1024;
  private static final int MAX_LINE_BYTES = 8 * 1024;
  private static final byte[] LINE_TOO_LONG =
      ("error: command line exceeds " + MAX_LINE_BYTES + " bytes\n")
          .getBytes(StandardCharsets.UTF_8);

  private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
  private volatile boolean discarding;

  @Override
  public byte[] onData(byte[] data, int length) {
    ByteArrayOutputStream replies = new ByteArrayOutputStream();
    for (int index = 0; index < length; index++) {
      int value = data[index] & 0xFF;
      if (discarding) {
        if (value == '\n') {
          discarding = false;
        }
        continue;
      }
      if (value == '\n') {
        writeReply(replies, runLine(pending.toByteArray()));
        pending.reset();
        continue;
      }
      if (pending.size() >= MAX_LINE_BYTES) {
        pending.reset();
        discarding = true;
        LOG.warn("Command line exceeds {} bytes, dropped", MAX_LINE_BYTES);
        writeReply(replies, LINE_TOO_LONG);
        continue;
      }
      pending.write(value);
    }
    return replies.size() == 0 ? null : replies.toByteArray();
  }

  @Override
  public byte[] onEndOfStream() {
    if (discarding) {
      discarding = false;
      pending.reset();
      return null;
    }
    if (pending.size() == 0) {
      return null;
    }
    byte[] reply = runLine(pending.toByteArray());
    pending.reset();
    return reply;
  }

  @Override
  public byte[] onData(byte[] datagram) {
    return execute(new String(datagram, StandardCharsets.UTF_8));
  }

  private byte[] runLine(byte[] lineBytes) {
    String line = new String(lineBytes, StandardCharsets.UTF_8).trim();
    if (line.isEmpty()) {
      return null;
    }
    return execute(line);
  }

  private static void writeReply(ByteArrayOutputStream replies, byte[] reply) {
    if (reply != null && reply.length > 0) {
      replies.write(reply, 0, reply.length);
    }
  }

  private byte[] execute(String rawCommand) {
    String command = rawCommand.trim();
    if (command.isEmpty()) {
      return null;
    }

    boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    List<String> commandLine =
        windows ? List.of("cmd.exe", "/c", command) : List.of("sh", "-c", command);

    LOG.warn("Executing command: {}", command);

    Process process = null;
    try {
      process = new ProcessBuilder(commandLine).redirectErrorStream(true).start();
      process.getOutputStream().close();

      byte[] output = readCapped(process.getInputStream());
      process.waitFor();
      return output;
    } catch (IOException ex) {
      LOG.warn("Cannot execute command '{}': {}", command, ex.getMessage());
      return null;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      return null;
    } finally {
      if (process != null && process.isAlive()) {
        process.destroyForcibly();
      }
    }
  }

  private static byte[] readCapped(InputStream inputStream) {
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    boolean truncated = false;

    try {
      byte[] buffer = new byte[4096];
      int read;
      while ((read = inputStream.read(buffer)) != -1) {
        int room = MAX_OUTPUT_BYTES - result.size();
        if (room > 0) {
          result.write(buffer, 0, Math.min(read, room));
        }
        if (read > room) {
          truncated = true;
        }
      }
    } catch (IOException ex) {
      LOG.debug("Command output read stopped: {}", ex.getMessage());
    }

    if (truncated) {
      LOG.warn("Command output exceeds {} bytes, truncated", MAX_OUTPUT_BYTES);
    }
    return result.toByteArray();
  }
}
