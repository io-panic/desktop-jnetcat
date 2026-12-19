package com.ioleak.jnetcat.util;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ncat time syntax: values are seconds by default; a {@code ms}, {@code s}, {@code m} or {@code h}
 * suffix may be appended (e.g. {@code 5}, {@code 500ms}, {@code 2m}).
 */
public final class DurationParser {

  private static final Pattern PATTERN = Pattern.compile("^(\\d+(?:\\.\\d+)?)(ms|s|m|h)?$");

  private DurationParser() {}

  public static Duration parse(String value, String optionName) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Option " + optionName + " requires a time value");
    }

    Matcher matcher = PATTERN.matcher(value.trim().toLowerCase(Locale.ROOT));
    if (!matcher.matches()) {
      throw new IllegalArgumentException(
          "Invalid time value for "
              + optionName
              + ": '"
              + value
              + "' (expected seconds, or a number with ms, s, m or h suffix)");
    }

    double number = Double.parseDouble(matcher.group(1));
    String unit = matcher.group(2) == null ? "s" : matcher.group(2);
    double millis =
        switch (unit) {
          case "ms" -> number;
          case "s" -> number * 1_000d;
          case "m" -> number * 60_000d;
          case "h" -> number * 3_600_000d;
          default -> throw new IllegalStateException("Unreachable time unit " + unit);
        };

    return Duration.ofMillis(Math.round(millis));
  }
}
