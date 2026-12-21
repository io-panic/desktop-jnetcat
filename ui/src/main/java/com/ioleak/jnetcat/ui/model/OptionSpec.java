package com.ioleak.jnetcat.ui.model;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Description of one CLI flag rendered in the UI form. The same record feeds the form controls and
 * the command line generator, so a flag exists in both places or in neither.
 *
 * @param id form key (usually the canonical flag)
 * @param flag CLI flag emitted by the command builder (descriptive for {@link
 *     OptionType#FLAG_CHOICE})
 * @param type control kind
 * @param label form label
 * @param help short documentation shown as a tooltip
 * @param placeholder input hint
 * @param choices values for {@link OptionType#CHOICE} and {@link OptionType#FLAG_CHOICE}
 * @param advanced true when the option belongs to the collapsible "advanced" part
 * @param section visual group
 * @param workflows workflows where this option is offered
 */
public record OptionSpec(
    String id,
    String flag,
    OptionType type,
    String label,
    String help,
    String placeholder,
    List<Choice> choices,
    boolean advanced,
    Section section,
    Set<Workflow> workflows) {

  public OptionSpec {
    choices = choices == null ? List.of() : List.copyOf(choices);
    workflows = workflows == null ? Set.of() : Set.copyOf(EnumSet.copyOf(workflows));
  }

  public boolean appliesTo(Workflow workflow) {
    return workflows.contains(workflow);
  }

  static Set<Workflow> set(Workflow... workflows) {
    return workflows.length == 0 ? Set.of() : Set.copyOf(EnumSet.copyOf(Arrays.asList(workflows)));
  }

  // --- factories -----------------------------------------------------------

  static OptionSpec toggle(
      String flag, String label, String help, Section section, boolean advanced, Workflow... wf) {
    return new OptionSpec(
        flag, flag, OptionType.TOGGLE, label, help, "", List.of(), advanced, section, set(wf));
  }

  static OptionSpec text(
      String flag,
      String label,
      String help,
      String placeholder,
      Section section,
      boolean advanced,
      Workflow... wf) {
    return new OptionSpec(
        flag,
        flag,
        OptionType.TEXT,
        label,
        help,
        placeholder,
        List.of(),
        advanced,
        section,
        set(wf));
  }

  static OptionSpec number(
      String flag,
      String label,
      String help,
      String placeholder,
      Section section,
      boolean advanced,
      Workflow... wf) {
    return new OptionSpec(
        flag,
        flag,
        OptionType.NUMBER,
        label,
        help,
        placeholder,
        List.of(),
        advanced,
        section,
        set(wf));
  }

  static OptionSpec file(
      String flag, String label, String help, Section section, boolean advanced, Workflow... wf) {
    return new OptionSpec(
        flag, flag, OptionType.FILE, label, help, "", List.of(), advanced, section, set(wf));
  }

  static OptionSpec dir(
      String flag, String label, String help, Section section, boolean advanced, Workflow... wf) {
    return new OptionSpec(
        flag, flag, OptionType.DIR, label, help, "", List.of(), advanced, section, set(wf));
  }

  static OptionSpec choice(
      String flag,
      String label,
      String help,
      List<Choice> choices,
      Section section,
      boolean advanced,
      Workflow... wf) {
    return new OptionSpec(
        flag, flag, OptionType.CHOICE, label, help, "", choices, advanced, section, set(wf));
  }

  static OptionSpec flagChoice(
      String id,
      String label,
      String help,
      List<Choice> choices,
      Section section,
      boolean advanced,
      Workflow... wf) {
    return new OptionSpec(
        id, id, OptionType.FLAG_CHOICE, label, help, "", choices, advanced, section, set(wf));
  }

  static OptionSpec lines(
      String flag,
      String label,
      String help,
      String placeholder,
      Section section,
      boolean advanced,
      Workflow... wf) {
    return new OptionSpec(
        flag,
        flag,
        OptionType.LINES,
        label,
        help,
        placeholder,
        List.of(),
        advanced,
        section,
        set(wf));
  }

  static OptionSpec count(
      String id, String flag, String label, String help, Section section, Workflow... wf) {
    return new OptionSpec(
        id, flag, OptionType.COUNT, label, help, "0", List.of(), true, section, set(wf));
  }
}
