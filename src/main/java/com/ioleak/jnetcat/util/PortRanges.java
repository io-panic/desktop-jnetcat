package com.ioleak.jnetcat.util;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ioleak.jnetcat.config.PortRange;

public final class PortRanges {

  private static final Pattern SINGLE = Pattern.compile("^\\d{1,6}$");
  private static final Pattern RANGE = Pattern.compile("^(\\d{1,6})-(\\d{1,6})$");

  private PortRanges() {
  }

  public static PortRange parse(String token) {
    if (token == null || token.isBlank()) {
      throw new IllegalArgumentException("Port value is required");
    }

    String value = token.trim();

    if (SINGLE.matcher(value).matches()) {
      return PortRange.of(Integer.parseInt(value));
    }

    Matcher matcher = RANGE.matcher(value);
    if (matcher.matches()) {
      return new PortRange(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
    }

    throw new IllegalArgumentException("Invalid port or range: '" + token + "' (expected a port or low-high)");
  }

  public static List<PortRange> parseAll(List<String> tokens) {
    List<PortRange> ranges = new ArrayList<>();
    for (String token : tokens) {
      ranges.add(parse(token));
    }
    return List.copyOf(ranges);
  }
}
