package com.ioleak.jnetcat.util;

import com.ioleak.jnetcat.config.PortRange;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PortRanges {

  private static final Pattern SINGLE = Pattern.compile("^\\d{1,6}$");
  private static final Pattern RANGE = Pattern.compile("^(\\d{1,6})-(\\d{1,6})$");

  private PortRanges() {}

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

    throw new IllegalArgumentException(
        "Invalid port or range: '" + token + "' (expected a port or low-high)");
  }

  public static List<PortRange> parseAll(List<String> tokens) {
    List<PortRange> ranges = new ArrayList<>();
    for (String token : tokens) {
      ranges.add(parseItem(token));
    }
    return List.copyOf(ranges);
  }

  /**
   * Parses an Nmap-style port list ({@code --jn-ports}): comma separated items, each a port, an
   * inclusive {@code low-high} range or a service name from {@link PortServices} (e.g. {@code
   * ssh}).
   */
  public static List<PortRange> parseSpec(String spec) {
    if (spec == null || spec.isBlank()) {
      throw new IllegalArgumentException("Port list is required");
    }
    List<PortRange> ranges = new ArrayList<>();
    for (String item : spec.split(",", -1)) {
      String token = item.trim();
      if (token.isEmpty()) {
        throw new IllegalArgumentException("Port list contains an empty entry in '" + spec + "'");
      }
      ranges.add(parseItem(token));
    }
    return List.copyOf(ranges);
  }

  /** A port, an inclusive {@code low-high} range or a service name. */
  private static PortRange parseItem(String token) {
    String value = token == null ? "" : token.trim();
    if (SINGLE.matcher(value).matches() || RANGE.matcher(value).matches()) {
      return parse(value);
    }
    Integer port = PortServices.portForName(value);
    if (port != null) {
      return PortRange.of(port);
    }
    throw new IllegalArgumentException(
        "Invalid port or range: '"
            + token
            + "' (expected a port, low-high or a known service name)");
  }
}
