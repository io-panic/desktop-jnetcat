package com.ioleak.jnetcat.util;

import java.io.PrintStream;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Minimal logger facade writing one-line messages to stderr ({@code java.base} only). Format:
 * {@code HH:mm:ss.SSS LEVEL SimpleClassName - message}. Verbosity is global: 0 = INFO (default), 1
 * = DEBUG, 2 or more = TRACE. Placeholders {@code {}} are replaced in order by the arguments (extra
 * arguments are appended at the end, missing arguments leave {@code {}} in place); a trailing
 * {@link Throwable} argument is printed with its stack trace. A literal {@code {}} cannot be
 * escaped: pass {@code "{}"} as an arg.
 */
public final class Log {

  public enum Level {
    ERROR,
    WARN,
    INFO,
    DEBUG,
    TRACE
  }

  private static final Object LOCK = new Object();
  private static final Object[] NO_ARGS = new Object[0];
  private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

  private static volatile Level threshold = Level.INFO;
  private static volatile PrintStream target = System.err;

  private final String name;

  private Log(String name) {
    this.name = name;
  }

  public static Log of(Class<?> type) {
    Objects.requireNonNull(type, "type");
    return new Log(type.getSimpleName());
  }

  /** 0 = INFO (default), 1 = DEBUG, 2 or more = TRACE. */
  public static void setVerbosity(int verbosity) {
    threshold = verbosity <= 0 ? Level.INFO : (verbosity == 1 ? Level.DEBUG : Level.TRACE);
  }

  /** Redirects the output (tests); {@code null} restores {@code System.err}. */
  public static void setTarget(PrintStream stream) {
    target = stream == null ? System.err : stream;
  }

  /** Resets level to INFO and target to {@code System.err} (tests). */
  public static void reset() {
    threshold = Level.INFO;
    target = System.err;
  }

  public void trace(String message) {
    write(Level.TRACE, message, NO_ARGS);
  }

  public void trace(String message, Object... args) {
    write(Level.TRACE, message, args);
  }

  public void trace(String message, Throwable thrown) {
    write(Level.TRACE, message, new Object[] {thrown});
  }

  public void debug(String message) {
    write(Level.DEBUG, message, NO_ARGS);
  }

  public void debug(String message, Object... args) {
    write(Level.DEBUG, message, args);
  }

  public void debug(String message, Throwable thrown) {
    write(Level.DEBUG, message, new Object[] {thrown});
  }

  public void info(String message) {
    write(Level.INFO, message, NO_ARGS);
  }

  public void info(String message, Object... args) {
    write(Level.INFO, message, args);
  }

  public void info(String message, Throwable thrown) {
    write(Level.INFO, message, new Object[] {thrown});
  }

  public void warn(String message) {
    write(Level.WARN, message, NO_ARGS);
  }

  public void warn(String message, Object... args) {
    write(Level.WARN, message, args);
  }

  public void warn(String message, Throwable thrown) {
    write(Level.WARN, message, new Object[] {thrown});
  }

  public void error(String message) {
    write(Level.ERROR, message, NO_ARGS);
  }

  public void error(String message, Object... args) {
    write(Level.ERROR, message, args);
  }

  public void error(String message, Throwable thrown) {
    write(Level.ERROR, message, new Object[] {thrown});
  }

  private void write(Level level, String message, Object[] args) {
    if (level.ordinal() > threshold.ordinal()) {
      return;
    }

    Throwable thrown = null;
    Object[] arguments = args == null ? NO_ARGS : args;
    if (arguments.length > 0 && arguments[arguments.length - 1] instanceof Throwable last) {
      thrown = last;
      arguments = java.util.Arrays.copyOf(arguments, arguments.length - 1);
    }

    String line =
        String.format(
            "%s %-5s %s - %s%n",
            LocalTime.now().format(TIME_FORMAT), level.name(), name, render(message, arguments));

    PrintStream out = target;
    synchronized (LOCK) {
      out.print(line);
      if (thrown != null) {
        thrown.printStackTrace(out);
      }
      out.flush();
    }
  }

  private static String render(String message, Object[] arguments) {
    String text = String.valueOf(message);
    if (arguments.length == 0) {
      return text;
    }

    StringBuilder result = new StringBuilder(text.length() + 32);
    int position = 0;
    int argumentIndex = 0;

    while (argumentIndex < arguments.length) {
      int placeholder = text.indexOf("{}", position);
      if (placeholder < 0) {
        break;
      }
      result.append(text, position, placeholder).append(String.valueOf(arguments[argumentIndex++]));
      position = placeholder + 2;
    }

    result.append(text, position, text.length());
    for (; argumentIndex < arguments.length; argumentIndex++) {
      result.append(' ').append(String.valueOf(arguments[argumentIndex]));
    }

    return result.toString();
  }
}
