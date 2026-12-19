package com.ioleak.jnetcat.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parameterized host name template ({@code --jn-ping-template} / {@code --jn-ping-range}): one
 * printf integer placeholder ({@code %d}, {@code %04d}, ...) is replaced by every value of an
 * inclusive range. Template {@code nordvpn%d.nordvpn.com} with range {@code 2000-4000} expands to
 * {@code nordvpn2000.nordvpn.com} ... {@code nordvpn4000.nordvpn.com}; an optional step ({@code
 * 2000-4000:10}) keeps every tenth value. Nothing is guessed from the host name format: the
 * template is given explicitly so any numbering scheme can be described.
 */
public final class HostTemplate {

  /** Upper bound of expanded host names (same cap as {@link TargetSpecs#MAX_TARGETS}). */
  public static final int MAX_VALUES = TargetSpecs.MAX_TARGETS;

  private static final Pattern PLACEHOLDER = Pattern.compile("%(?:0?\\d{1,3})?d");
  private static final Pattern RANGE = Pattern.compile("^(\\d{1,7})-(\\d{1,7})(?::(\\d{1,7}))?$");

  private final String template;
  private final int start;
  private final int end;
  private final int step;

  private HostTemplate(String template, int start, int end, int step) {
    this.template = template;
    this.start = start;
    this.end = end;
    this.step = step;
  }

  /**
   * Parses a template and a range into an expandable host list.
   *
   * @param template printf-like template with exactly one integer placeholder (e.g. {@code
   *     nordvpn%d.nordvpn.com}, {@code fr%02d.example.com}); {@code %%} is a literal percent
   * @param range {@code start-end} or {@code start-end:step} with {@code 0 <= start <= end}
   */
  public static HostTemplate parse(String template, String range) {
    String cleanedTemplate = template == null ? "" : template.trim();
    if (cleanedTemplate.isEmpty()) {
      throw new IllegalArgumentException(
          "Ping host template is required (e.g. --jn-ping-template nordvpn%d.nordvpn.com)");
    }
    validateTemplate(cleanedTemplate);

    String cleanedRange = range == null ? "" : range.trim();
    Matcher matcher = RANGE.matcher(cleanedRange);
    if (!matcher.matches()) {
      throw new IllegalArgumentException(
          "Invalid ping range '"
              + range
              + "' (expected start-end or start-end:step, e.g. 2000-4000)");
    }
    int first = Integer.parseInt(matcher.group(1));
    int last = Integer.parseInt(matcher.group(2));
    int increment = matcher.group(3) == null ? 1 : Integer.parseInt(matcher.group(3));
    if (increment < 1) {
      throw new IllegalArgumentException("Invalid ping range '" + range + "' (step must be >= 1)");
    }
    if (first > last) {
      throw new IllegalArgumentException(
          "Invalid ping range '" + range + "' (start is greater than end)");
    }
    long values = (long) (last - first) / increment + 1L;
    if (values > MAX_VALUES) {
      throw new IllegalArgumentException(
          "Ping host template expansion exceeds " + MAX_VALUES + " values (got " + values + ")");
    }
    return new HostTemplate(cleanedTemplate, first, last, increment);
  }

  private static void validateTemplate(String template) {
    int placeholders = 0;
    int index = 0;
    while (index < template.length()) {
      char character = template.charAt(index);
      if (character != '%') {
        if (Character.isWhitespace(character)) {
          throw new IllegalArgumentException(
              "Invalid ping host template '" + template + "' (whitespace is not allowed)");
        }
        index++;
        continue;
      }
      if (index + 1 < template.length() && template.charAt(index + 1) == '%') {
        index += 2;
        continue;
      }
      Matcher matcher = PLACEHOLDER.matcher(template);
      matcher.region(index, template.length());
      if (!matcher.lookingAt()) {
        throw new IllegalArgumentException(
            "Invalid ping host template '"
                + template
                + "' (only one integer placeholder such as %d or %04d and %% are allowed)");
      }
      placeholders++;
      index = matcher.end();
    }
    if (placeholders != 1) {
      throw new IllegalArgumentException(
          "Invalid ping host template '"
              + template
              + "' (expected exactly one integer placeholder such as %d or %04d)");
    }
  }

  public String template() {
    return template;
  }

  public int start() {
    return start;
  }

  public int end() {
    return end;
  }

  public int step() {
    return step;
  }

  /** Number of host names the range produces. */
  public int count() {
    return (end - start) / step + 1;
  }

  /** Expands the template with one value ({@code nordvpn%d.nordvpn.com} + 2000). */
  public String host(int value) {
    return String.format(Locale.ROOT, template, value);
  }

  /** Every host name of the range, in ascending order. */
  public List<String> expand() {
    List<String> hosts = new ArrayList<>(count());
    for (int value = start; value <= end; value += step) {
      hosts.add(host(value));
    }
    return hosts;
  }

  /** Compact description used in messages ({@code nordvpn%d.nordvpn.com 2000-4000}). */
  public String describe() {
    return template + " " + start + "-" + end + (step == 1 ? "" : ":" + step);
  }

  @Override
  public String toString() {
    return describe();
  }
}
