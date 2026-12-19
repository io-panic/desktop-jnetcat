package com.ioleak.jnetcat.core.process;

import com.ioleak.jnetcat.config.ExecMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Optional pseudo-terminal mode for {@code -e/-c} ({@code --jn-pty}): on Unix the command is
 * wrapped in the OS {@code script} utility, which allocates a pty, so interactive programs see a
 * terminal (prompts, line editing, Ctrl+C). Linux uses util-linux {@code script -qec "<cmd>"
 * /dev/null}; macOS/BSD use {@code script -q /dev/null /bin/sh -c "<cmd>"}. Not available on
 * Windows (no built-in pty helper).
 */
public final class PtyCommand {

  private PtyCommand() {}

  public static boolean supported() {
    return !isWindows(System.getProperty("os.name", ""));
  }

  /** Wraps {@code command} for the current OS; throws when the current OS is not supported. */
  public static List<String> wrap(ExecMode mode, String command) {
    return wrap(mode, command, System.getProperty("os.name", ""));
  }

  /**
   * Wraps {@code command} for the given OS name ({@code os.name} value); {@code linux} selects the
   * util-linux {@code script} syntax, other Unix systems the BSD one.
   *
   * @throws IllegalArgumentException on Windows (no pty helper)
   */
  public static List<String> wrap(ExecMode mode, String command, String osName) {
    if (isWindows(osName)) {
      throw new IllegalArgumentException(
          "--jn-pty is only supported on Unix (it uses the OS 'script' utility; Windows has no pty"
              + " helper)");
    }
    String shellCommand = shellCommand(mode, command);
    String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
    if (os.contains("linux")) {
      return List.of("script", "-qec", shellCommand, "/dev/null");
    }
    List<String> result = new ArrayList<>();
    result.add("script");
    result.add("-q");
    result.add("/dev/null");
    result.add("/bin/sh");
    result.add("-c");
    result.add(shellCommand);
    return result;
  }

  private static boolean isWindows(String osName) {
    return osName != null && osName.toLowerCase(Locale.ROOT).contains("win");
  }

  private static String shellCommand(ExecMode mode, String command) {
    if (mode == ExecMode.SH_EXEC) {
      return command;
    }
    List<String> arguments = ProcessBridge.splitCommandLine(command);
    StringBuilder line = new StringBuilder();
    for (String argument : arguments) {
      if (line.length() > 0) {
        line.append(' ');
      }
      line.append(quote(argument));
    }
    return line.toString();
  }

  private static String quote(String argument) {
    if (!argument.isEmpty() && argument.matches("[A-Za-z0-9_@%+=:,./-]+")) {
      return argument;
    }
    return "'" + argument.replace("'", "'\\''") + "'";
  }
}
