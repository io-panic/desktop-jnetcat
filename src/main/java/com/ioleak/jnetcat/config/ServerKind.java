package com.ioleak.jnetcat.config;

import java.util.Locale;

public enum ServerKind {
  BASIC,
  ECHO,
  QUOTE,
  /** Executes each received line as a command and returns its output (JNetcat extension). */
  SHELL,
  /** Static HTTP file server (JNetcat extension). */
  HTTP;

  /**
   * Parses a handler name (case-insensitive; {@code exec} is an alias of {@code shell} and {@code
   * web} an alias of {@code http}).
   *
   * @throws IllegalArgumentException with a message naming the invalid value and the accepted ones
   */
  public static ServerKind parse(String value) {
    String candidate = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return switch (candidate) {
      case "basic" -> BASIC;
      case "echo" -> ECHO;
      case "quote" -> QUOTE;
      case "shell", "exec" -> SHELL;
      case "http", "web" -> HTTP;
      default ->
          throw new IllegalArgumentException(
              "'" + value + "' (expected basic, echo, quote, shell or http)");
    };
  }
}
