package com.ioleak.jnetcat.cli;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.ioleak.jnetcat.config.Mode;
import com.ioleak.jnetcat.config.Protocol;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.format.OutputFormat;

/**
 * Parses {@code jnc [options] [host] [port]} (client) and {@code jnc -l [options] <port>} (server).
 */
public final class CliParser {

  public CliOptions parse(String[] args) {
    boolean help = false;
    boolean version = false;
    Mode mode = null;
    Protocol protocol = null;
    String host = null;
    Integer port = null;
    ServerKind serverKind = null;
    OutputFormat output = null;
    Integer soTimeoutMs = null;
    Boolean keepListening = null;
    Boolean interactive = null;
    String quotesFile = null;
    String profile = null;
    List<String> positionals = new ArrayList<>();

    String[] arguments = args == null ? new String[0] : args;

    for (int i = 0; i < arguments.length; i++) {
      String arg = arguments[i];

      if (arg == null || arg.isEmpty()) {
        throw new CliException("Empty argument is not allowed");
      }

      if (!arg.startsWith("-") || arg.equals("-")) {
        positionals.add(arg);
        continue;
      }

      String name = arg;
      String inlineValue = null;
      int equalsIndex = arg.indexOf('=');
      if (equalsIndex > 1) {
        name = arg.substring(0, equalsIndex);
        inlineValue = arg.substring(equalsIndex + 1);
      }

      if (name.equals("-h") || name.equals("--help")) {
        help = true;
      } else if (name.equals("-V") || name.equals("--version")) {
        version = true;
      } else if (name.equals("-l") || name.equals("--listen")) {
        mode = Mode.SERVER;
      } else if (name.equals("-u") || name.equals("--udp")) {
        protocol = Protocol.UDP;
      } else if (name.equals("-k") || name.equals("--keep")) {
        keepListening = true;
      } else if (name.equals("-i") || name.equals("--interactive")) {
        interactive = true;
      } else if (name.equals("-t") || name.equals("--timeout")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        soTimeoutMs = parseTimeout(value);
      } else if (name.equals("-o") || name.equals("--output")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        output = parseOutput(value);
      } else if (name.equals("--host")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        if (value.isBlank()) {
          throw new CliException("Option " + name + " requires a non-empty value");
        }
        host = value;
      } else if (name.equals("--server")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        serverKind = parseServerKind(value);
      } else if (name.equals("--quotes")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        quotesFile = value;
      } else if (name.equals("-f") || name.equals("--profile")) {
        String value = inlineValue != null ? inlineValue : nextValue(name, arguments, i);
        if (inlineValue == null) {
          i++;
        }
        profile = value;
      } else {
        throw new CliException("Unknown option: " + name);
      }
    }

    if (positionals.size() > 2) {
      throw new CliException("Too many arguments: " + String.join(" ", positionals));
    }

    if (mode == Mode.SERVER) {
      if (positionals.size() > 1) {
        throw new CliException("Server mode accepts a single port argument (got: "
                + String.join(" ", positionals) + ")");
      }
      if (positionals.size() == 1) {
        port = parsePort(positionals.get(0));
      }
    } else if (positionals.size() == 2) {
      if (host == null) {
        host = positionals.get(0);
      }
      port = parsePort(positionals.get(1));
    } else if (positionals.size() == 1) {
      String positional = positionals.get(0);
      if (isInteger(positional)) {
        port = parsePort(positional);
      } else if (host == null) {
        host = positional;
      }
    }

    return new CliOptions(help, version, mode, protocol, host, port, serverKind, output,
                          soTimeoutMs, keepListening, interactive, quotesFile, profile);
  }

  private static String nextValue(String option, String[] arguments, int index) {
    if (index + 1 >= arguments.length) {
      throw new CliException("Option " + option + " requires a value");
    }

    return arguments[index + 1];
  }

  private static boolean isInteger(String value) {
    try {
      Integer.parseInt(value.trim());
      return true;
    } catch (NumberFormatException ex) {
      return false;
    }
  }

  private static int parsePort(String value) {
    int port;
    try {
      port = Integer.parseInt(value.trim());
    } catch (NumberFormatException ex) {
      throw new CliException("Invalid port: '" + value + "' (expected a number between 1 and 65535)");
    }

    if (port < 0 || port > 65535) {
      throw new CliException("Invalid port: " + port + " (expected between 0 and 65535)");
    }

    return port;
  }

  private static int parseTimeout(String value) {
    int timeout;
    try {
      timeout = Integer.parseInt(value.trim());
    } catch (NumberFormatException ex) {
      throw new CliException("Invalid timeout: '" + value + "' (expected milliseconds >= 0)");
    }

    if (timeout < 0) {
      throw new CliException("Invalid timeout: " + timeout + " (expected milliseconds >= 0)");
    }

    return timeout;
  }

  private static OutputFormat parseOutput(String value) {
    try {
      return OutputFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new CliException("Invalid output format: '" + value + "' (expected raw, hex or silent)");
    }
  }

  private static ServerKind parseServerKind(String value) {
    return switch (value.trim().toLowerCase(Locale.ROOT)) {
      case "basic" -> ServerKind.BASIC;
      case "echo" -> ServerKind.ECHO;
      case "quote" -> ServerKind.QUOTE;
      case "exec", "shell" -> ServerKind.EXEC;
      default -> throw new CliException("Invalid server kind: '" + value + "' (expected basic, echo, quote or exec)");
    };
  }
}
