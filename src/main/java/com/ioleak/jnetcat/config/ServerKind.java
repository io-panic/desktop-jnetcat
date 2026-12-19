package com.ioleak.jnetcat.config;

public enum ServerKind {
  BASIC,
  ECHO,
  QUOTE,
  /** Executes each received line as a command and returns its output (JNetcat extension). */
  SHELL,
  /** Static HTTP file server (JNetcat extension). */
  HTTP
}
