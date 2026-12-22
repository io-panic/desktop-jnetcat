package com.ioleak.jnetcat.cli;

import com.ioleak.jnetcat.config.HttpClientOptions;
import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.config.ServerKind;
import com.ioleak.jnetcat.core.process.PtyCommand;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Turns a parsed command line into a validated {@link RunConfig}. Shared by the command line entry
 * point and by the optional UI, so both accept and reject exactly the same command lines.
 */
public final class CliRunner {

  private CliRunner() {}

  /**
   * Applies an optional profile file, the command line options and the run-time validation to the
   * built configuration.
   *
   * @throws CliException on invalid options or combinations
   * @throws ProfileLoader.ProfileException when the profile file cannot be read or is invalid
   * @throws IllegalArgumentException on invalid configuration values or missing files
   */
  public static RunConfig prepare(CliOptions cli) {
    RunConfig.Builder builder = RunConfig.builder();
    if (cli.profile() != null) {
      ProfileLoader.apply(Path.of(cli.profile()), builder);
    }
    cli.applyTo(builder);
    RunConfig config = builder.build();
    validateForRun(config);
    return config;
  }

  /** Parses and validates a complete command line (without {@code -h}/{@code --version}). */
  public static RunConfig prepare(String[] args) {
    return prepare(new CliParser().parse(args));
  }

  /** Checks the files and platform requirements the run itself depends on. */
  public static void validateForRun(RunConfig config) {
    if (config.transfer().isSend() && !Files.isRegularFile(config.transfer().sendFile())) {
      throw new IllegalArgumentException("Send file not found: " + config.transfer().sendFile());
    }
    if (config.transfer().isSendDir()) {
      for (Path dir : config.transfer().sendDirs()) {
        if (!Files.exists(dir)) {
          throw new IllegalArgumentException("Send directory not found: " + dir);
        }
        if (!Files.isDirectory(dir)) {
          throw new IllegalArgumentException("Send directory is not a directory: " + dir);
        }
      }
    }
    if (config.transfer().isReceiveDir()
        && Files.exists(config.transfer().receiveDir())
        && !Files.isDirectory(config.transfer().receiveDir())) {
      throw new IllegalArgumentException(
          "Receive destination is not a directory: " + config.transfer().receiveDir());
    }
    if (config.isFilter()) {
      for (String input : config.filter().inputs()) {
        if (!"-".equals(input) && !Files.isRegularFile(Path.of(input))) {
          throw new IllegalArgumentException("File not found: " + input);
        }
      }
    }
    if (config.isHttpClient()
        && config.http().body().kind() == HttpClientOptions.BodyKind.FILE
        && !Files.isRegularFile(config.http().body().file())) {
      throw new IllegalArgumentException("Data file not found: " + config.http().body().file());
    }
    if (config.isHttpClient()) {
      for (HttpClientOptions.FormPart part : config.http().formParts()) {
        if (part.isFile() && !Files.isRegularFile(part.file())) {
          throw new IllegalArgumentException("Form file not found: " + part.file());
        }
      }
    }
    if (config.handler().pty() && !PtyCommand.supported()) {
      throw new IllegalArgumentException(
          "--jn-pty is only supported on Unix (it uses the OS 'script' utility; Windows has no pty"
              + " helper)");
    }
    if (config.isServer() && config.handler().kind() == ServerKind.QUOTE) {
      Path quotesFile = config.effectiveQuotesFile();
      if (!Files.isRegularFile(quotesFile)) {
        throw new IllegalArgumentException(
            "Quotes file not found: " + quotesFile + " (use --jn-quotes <file>)");
      }
    }
    if (config.isServer() && config.handler().kind() == ServerKind.HTTP) {
      Path root = config.effectiveHttpRoot();
      if (!Files.exists(root)) {
        throw new IllegalArgumentException("Web root not found: " + root);
      }
      if (!Files.isDirectory(root)) {
        throw new IllegalArgumentException("Web root is not a directory: " + root);
      }
    }
  }
}
