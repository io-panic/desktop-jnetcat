package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ioleak.jnetcat.cli.Help;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OptionCatalogTest {

  @Test
  void everyCatalogFlagIsDocumentedInCliHelp() {
    String help = Help.usage("test");
    for (String flag : OptionCatalog.flags()) {
      boolean present =
          help.contains(flag + " ")
              || help.contains(flag + ",")
              || help.contains(flag + "\n")
              || help.contains(flag + "[")
              || help.contains(flag + "=");
      assertTrue(present, "flag missing from Help.usage: " + flag);
    }
  }

  @Test
  void catalogEntriesAreCompleteAndUnique() {
    Set<String> ids = new HashSet<>();
    for (OptionSpec spec : OptionCatalog.all()) {
      assertTrue(ids.add(spec.id()), "duplicate option id: " + spec.id());
      assertFalse(spec.label().isBlank(), "empty label for " + spec.id());
      assertFalse(spec.help().isBlank(), "empty help for " + spec.id());
      assertFalse(spec.workflows().isEmpty(), "no workflow for " + spec.id());
      assertFalse(spec.flag().isBlank(), "empty flag for " + spec.id());
      if (spec.type() == OptionType.CHOICE || spec.type() == OptionType.FLAG_CHOICE) {
        assertFalse(spec.choices().isEmpty(), "no choices for " + spec.id());
      }
    }
  }

  @Test
  void everyWorkflowHasPositionalsOrOptions() {
    for (Workflow workflow : Workflow.values()) {
      List<PositionalSpec> positionals = OptionCatalog.positionals(workflow);
      List<OptionSpec> options = OptionCatalog.forWorkflow(workflow);
      assertFalse(positionals.isEmpty() && options.isEmpty(), "empty form for " + workflow);
      Set<String> ids = new HashSet<>();
      for (PositionalSpec positional : positionals) {
        assertTrue(ids.add(positional.id()), "duplicate positional " + positional.id());
        assertFalse(positional.label().isBlank());
        assertFalse(positional.help().isBlank());
      }
    }
  }

  @Test
  void workflowFlagsAreNonEmptyWhereExpected() {
    assertEquals(List.of("-l"), Workflow.LISTEN.baseFlags());
    assertEquals(List.of("-z"), Workflow.SCAN.baseFlags());
    assertEquals(List.of("--jn-ping"), Workflow.PING.baseFlags());
    assertEquals(List.of("--jn-dns"), Workflow.DNS.baseFlags());
    assertEquals(List.of("--jn-curl"), Workflow.HTTP_REQUEST.baseFlags());
  }
}
