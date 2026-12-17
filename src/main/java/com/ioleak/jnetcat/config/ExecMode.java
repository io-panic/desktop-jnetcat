package com.ioleak.jnetcat.config;

public enum ExecMode {
  /** No command execution. */
  NONE,
  /** {@code -e / --exec}: run a program connected to the socket (no shell). */
  EXEC,
  /** {@code -c / --sh-exec}: run a shell command connected to the socket. */
  SH_EXEC
}
