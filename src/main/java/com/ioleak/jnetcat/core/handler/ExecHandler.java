package com.ioleak.jnetcat.core.handler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Executes the received text as an OS command and returns its output (stdout and stderr merged).
 * This handler runs remote commands: it is opt-in and must be used on trusted networks only.
 */
public final class ExecHandler implements SocketHandler, DatagramHandler {

  private static final Logger LOG = LogManager.getLogger(ExecHandler.class);
  private static final long COMMAND_TIMEOUT_MS = 10_000;
  private static final int MAX_OUTPUT_BYTES = 64 * 1024;

  @Override
  public byte[] onData(byte[] data, int length) {
    return execute(new String(data, 0, length, StandardCharsets.UTF_8));
  }

  @Override
  public byte[] onData(byte[] datagram) {
    return execute(new String(datagram, StandardCharsets.UTF_8));
  }

  private byte[] execute(String rawCommand) {
    String command = rawCommand.trim();
    if (command.isEmpty()) {
      return null;
    }

    boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    List<String> commandLine = windows
            ? List.of("cmd.exe", "/c", command)
            : List.of("sh", "-c", command);

    LOG.warn("Executing command: {}", command);

    Process process = null;
    AtomicReference<byte[]> output = new AtomicReference<>(new byte[0]);

    try {
      process = new ProcessBuilder(commandLine).redirectErrorStream(true).start();
      process.getOutputStream().close();

      InputStream processOutput = process.getInputStream();
      Thread reader = new Thread(() -> output.set(readCapped(processOutput)), "exec-output-reader");
      reader.setDaemon(true);
      reader.start();

      if (!process.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
        process.destroyForcibly();
        LOG.warn("Command timed out after {} ms: {}", COMMAND_TIMEOUT_MS, command);
      }

      reader.join(1_000);
    } catch (IOException ex) {
      LOG.warn("Cannot execute command '{}': {}", command, ex.getMessage());
      return null;
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      if (process != null) {
        process.destroyForcibly();
      }
      return null;
    }

    return output.get();
  }

  private static byte[] readCapped(InputStream inputStream) {
    ByteArrayOutputStream result = new ByteArrayOutputStream();

    try {
      byte[] buffer = new byte[4096];
      int read;
      while (result.size() < MAX_OUTPUT_BYTES && (read = inputStream.read(buffer)) != -1) {
        result.write(buffer, 0, Math.min(read, MAX_OUTPUT_BYTES - result.size()));
      }
    } catch (IOException ex) {
      LOG.debug("Command output read stopped: {}", ex.getMessage());
    }

    return result.toByteArray();
  }
}
