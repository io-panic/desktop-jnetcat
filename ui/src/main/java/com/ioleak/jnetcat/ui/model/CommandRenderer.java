package com.ioleak.jnetcat.ui.model;

import java.util.List;
import java.util.Locale;

/** Renders an argument list as a copy/paste-ready command line for the current platform. */
public final class CommandRenderer {

  /** Default display name of the CLI executable. */
  public static final String LAUNCHER = "jnc";

  private static final String SAFE_CHARS =
      "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_@%+=:,./\\-";

  /** Command line quoting flavour. */
  public enum Platform {
    WINDOWS,
    POSIX
  }

  private CommandRenderer() {}

  public static String render(List<String> args) {
    return render(LAUNCHER, args, currentPlatform());
  }

  public static String render(String executable, List<String> args, Platform platform) {
    StringBuilder result = new StringBuilder(executable);
    for (String arg : args) {
      result.append(' ').append(quote(arg, platform));
    }
    return result.toString();
  }

  public static Platform currentPlatform() {
    String os = System.getProperty("os.name", "");
    return os.toLowerCase(Locale.ROOT).startsWith("windows") ? Platform.WINDOWS : Platform.POSIX;
  }

  public static String quote(String arg, Platform platform) {
    if (arg.isEmpty()) {
      return "\"\"";
    }
    if (isSafe(arg)) {
      return arg;
    }
    return platform == Platform.WINDOWS ? quoteWindows(arg) : quotePosix(arg);
  }

  private static boolean isSafe(String arg) {
    for (int index = 0; index < arg.length(); index++) {
      char value = arg.charAt(index);
      if (value < 0x21 || value > 0x7e || SAFE_CHARS.indexOf(value) < 0) {
        return false;
      }
    }
    return true;
  }

  private static String quotePosix(String arg) {
    return "'" + arg.replace("'", "'\\''") + "'";
  }

  private static String quoteWindows(String arg) {
    StringBuilder result = new StringBuilder("\"");
    int backslashes = 0;
    for (int index = 0; index < arg.length(); index++) {
      char value = arg.charAt(index);
      if (value == '\\') {
        backslashes++;
      } else if (value == '"') {
        result.append("\\".repeat(backslashes + 1)).append('"');
        backslashes = 0;
      } else {
        if (backslashes > 0) {
          result.append("\\".repeat(backslashes));
          backslashes = 0;
        }
        result.append(value);
      }
    }
    if (backslashes > 0) {
      result.append("\\".repeat(backslashes * 2));
    }
    return result.append('"').toString();
  }
}
