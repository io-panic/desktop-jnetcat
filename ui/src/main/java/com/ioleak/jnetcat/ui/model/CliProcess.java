package com.ioleak.jnetcat.ui.model;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One CLI subprocess: stdout/stderr are streamed to a listener, stdin is writable, stop() kills it.
 */
public final class CliProcess {

  /** Callbacks invoked from background threads (the UI marshals them to the JavaFX thread). */
  public interface Listener {
    void onOutput(String text);

    void onExit(int exitCode);
  }

  private final AtomicReference<Process> current = new AtomicReference<>();
  private final AtomicBoolean running = new AtomicBoolean();

  public void start(List<String> command, Listener listener) throws IOException {
    ProcessBuilder builder = new ProcessBuilder(command);
    builder.redirectErrorStream(false);
    Process process = builder.start();
    current.set(process);
    running.set(true);

    Thread stderrPump = pump(process.getErrorStream(), listener, "jnetcat-ui-stderr");
    Thread stdoutPump = pump(process.getInputStream(), listener, "jnetcat-ui-stdout");
    Thread waiter =
        new Thread(
            () -> {
              int code;
              try {
                code = process.waitFor();
              } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
              }
              joinQuietly(stdoutPump);
              joinQuietly(stderrPump);
              running.set(false);
              listener.onExit(code);
            },
            "jnetcat-ui-process");
    waiter.setDaemon(true);
    waiter.start();
  }

  public boolean isRunning() {
    return running.get();
  }

  /** Writes text to the process stdin (UTF-8) and flushes it. */
  public void write(String text) throws IOException {
    Process process = current.get();
    if (process == null || !process.isAlive()) {
      throw new IOException("the command is not running");
    }
    OutputStream out = process.getOutputStream();
    out.write(text.getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  /** Closes stdin of the running process (EOF). */
  public void closeStdin() {
    Process process = current.get();
    if (process != null && process.isAlive()) {
      try {
        process.getOutputStream().close();
      } catch (IOException ignored) {
        // The process already exited
      }
    }
  }

  /**
   * Stops the running process: graceful destroy, then forced destroy after a short grace period.
   */
  public void stop() {
    Process process = current.get();
    if (process == null || !process.isAlive()) {
      return;
    }
    process.destroy();
    try {
      if (!process.waitFor(2, TimeUnit.SECONDS)) {
        process.destroyForcibly();
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      process.destroyForcibly();
    }
  }

  private static Thread pump(InputStream stream, Listener listener, String name) {
    Thread thread =
        new Thread(
            () -> {
              try (InputStreamReader reader =
                  new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                char[] buffer = new char[4096];
                int read;
                while ((read = reader.read(buffer)) != -1) {
                  listener.onOutput(new String(buffer, 0, read));
                }
              } catch (IOException ignored) {
                // Stream closed when the process ends
              }
            },
            name);
    thread.setDaemon(true);
    thread.start();
    return thread;
  }

  private static void joinQuietly(Thread thread) {
    try {
      thread.join(2000);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }
}
