package com.ioleak.jnetcat.ui.model;

import java.util.List;

/** One free (positional) argument of a workflow. */
public record PositionalSpec(
    String id,
    String label,
    String help,
    String placeholder,
    OptionType type,
    boolean advanced,
    List<Choice> choices) {

  public PositionalSpec {
    choices = choices == null ? List.of() : List.copyOf(choices);
  }

  public static PositionalSpec text(String id, String label, String help, String placeholder) {
    return new PositionalSpec(id, label, help, placeholder, OptionType.TEXT, false, List.of());
  }

  public static PositionalSpec lines(String id, String label, String help, String placeholder) {
    return new PositionalSpec(id, label, help, placeholder, OptionType.LINES, false, List.of());
  }

  public static PositionalSpec choice(String id, String label, String help, List<Choice> choices) {
    return new PositionalSpec(id, label, help, "", OptionType.CHOICE, false, choices);
  }
}
