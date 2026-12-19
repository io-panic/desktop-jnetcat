package com.ioleak.jnetcat.core.process;

import com.ioleak.jnetcat.config.ExecMode;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;
import com.ioleak.jnetcat.util.Io;
import com.ioleak.jnetcat.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Ncat-like {@code -e} / {@code -c}: runs a process connected to a socket. Process stdin receives
 * the socket input, socket output receives the process stdout (stderr is merged into stdout).
 * Returns when the process exits or the socket is closed.
 */
public final class ProcessBridge {

  private static final Log LOG = Log.of(ProcessBridge.class);
  private static final int BUFFER_SIZE = 8192;

  private ProcessBridge() {}

  public static void run(Socket socket, RunConfig config, OutputSink sink) {
    String command = config.handler().execCommand();
    List<String> commandLine;
    try {
      commandLine = commandLine(config.handler().execMode(), command, config.handler().pty());
    } catch (IllegalArgumentException ex) {
      LOG.warn("Cannot start command '{}': {}", command, ex.getMessage());
      return;
    }
    LOG.info("Executing command: {}", command);

    Process process;
    try {
      process = new ProcessBuilder(commandLine).redirectErrorStream(true).start();
    } catch (IOException ex) {
      LOG.warn("Cannot start command '{}': {}", command, ex.getMessage());
      return;
    }

    Thread outputPump =
        new Thread(() -> pumpToSocket(process, socket, sink), "exec-process-output");
    outputPump.setDaemon(true);
    outputPump.start();

    pumpToProcess(socket, process, sink);

    try {
      while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
        if (socket.isClosed()) {
          process.destroyForcibly();
          break;
        }
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
    } finally {
      Io.closeQuietly(socket);
    }
  }

  /** Splits a command line into arguments, honouring double quotes. */
  public static List<String> splitCommandLine(String command) {
    List<String> parts = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean inQuotes = false;

    for (int index = 0; index < command.length(); index++) {
      char character = command.charAt(index);
      if (character == '"') {
        inQuotes = !inQuotes;
      } else if (Character.isWhitespace(character) && !inQuotes) {
        if (current.length() > 0) {
          parts.add(current.toString());
          current.setLength(0);
        }
      } else {
        current.append(character);
      }
    }

    if (current.length() > 0) {
      parts.add(current.toString());
    }

    if (parts.isEmpty()) {
      throw new IllegalArgumentException("Empty command");
    }

    return parts;
  }

  static List<String> commandLine(ExecMode mode, String command, boolean pty) {
    if (pty) {
      return PtyCommand.wrap(mode, command);
    }
    if (mode == ExecMode.SH_EXEC) {
      boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
      return windows ? List.of("cmd.exe", "/c", command) : List.of("sh", "-c", command);
    }
    return splitCommandLine(command);
  }

  private static void pumpToSocket(Process process, Socket socket, OutputSink sink) {
    try {
      InputStream fromProcess = process.getInputStream();
      OutputStream toSocket = socket.getOutputStream();
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = fromProcess.read(buffer)) != -1) {
        toSocket.write(buffer, 0, read);
        toSocket.flush();
        sink.onData(Direction.OUT, buffer, 0, read);
      }
    } catch (IOException ex) {
      LOG.debug("Process output stopped: {}", ex.getMessage());
    } finally {
      Io.closeQuietly(socket);
    }
  }

  private static void pumpToProcess(Socket socket, Process process, OutputSink sink) {
    try {
      InputStream fromSocket = socket.getInputStream();
      OutputStream toProcess = process.getOutputStream();
      byte[] buffer = new byte[BUFFER_SIZE];
      int read;
      while ((read = fromSocket.read(buffer)) != -1) {
        toProcess.write(buffer, 0, read);
        toProcess.flush();
        sink.onData(Direction.IN, buffer, 0, read);
      }
    } catch (IOException ex) {
      LOG.debug("Socket input stopped: {}", ex.getMessage());
    } finally {
      Io.closeQuietly(process.getOutputStream());
    }
  }
}
