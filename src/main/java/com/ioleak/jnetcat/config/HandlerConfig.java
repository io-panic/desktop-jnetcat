package com.ioleak.jnetcat.config;

import java.nio.file.Path;

public record HandlerConfig(
    ServerKind kind,
    ExecMode execMode,
    String execCommand,
    Path quotesFile,
    Path httpRoot,
    boolean pty) {

  public HandlerConfig(
      ServerKind kind, ExecMode execMode, String execCommand, Path quotesFile, Path httpRoot) {
    this(kind, execMode, execCommand, quotesFile, httpRoot, false);
  }

  public HandlerConfig {
    kind = kind == null ? ServerKind.BASIC : kind;
    execMode = execMode == null ? ExecMode.NONE : execMode;
  }

  public boolean hasExec() {
    return execMode != ExecMode.NONE;
  }
}
