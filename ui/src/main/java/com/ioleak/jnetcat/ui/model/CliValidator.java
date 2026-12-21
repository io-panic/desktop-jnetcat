package com.ioleak.jnetcat.ui.model;

import com.ioleak.jnetcat.cli.CliException;
import com.ioleak.jnetcat.cli.CliRunner;
import com.ioleak.jnetcat.config.ProfileLoader;
import java.util.List;

/**
 * Validates a generated argument list with the CLI itself ({@link CliRunner#prepare}): the UI
 * accepts, rejects and reports exactly what {@code jnc} accepts, rejects and reports.
 */
public final class CliValidator {

  /** Result of a validation: valid, or the CLI error message. */
  public record Result(boolean valid, String message) {

    public static Result ok() {
      return new Result(true, "");
    }

    public static Result error(String message) {
      return new Result(false, message);
    }
  }

  private CliValidator() {}

  public static Result validate(List<String> args) {
    if (args == null || args.isEmpty()) {
      return Result.error("empty command");
    }
    try {
      CliRunner.prepare(args.toArray(String[]::new));
      return Result.ok();
    } catch (CliException | ProfileLoader.ProfileException | IllegalArgumentException ex) {
      String message = ex.getMessage();
      return Result.error(
          message == null || message.isBlank() ? ex.getClass().getSimpleName() : message);
    }
  }
}
