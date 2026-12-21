package com.ioleak.jnetcat.ui.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the {@code jnc} argument list from a workflow and the raw form values. Options come first
 * in catalog order, then the positional arguments; the CLI parser and validator are the only source
 * of truth for what the resulting command accepts.
 */
public final class CommandBuilder {

  private CommandBuilder() {}

  public static List<String> build(Workflow workflow, FormValues values) {
    List<String> args = new ArrayList<>();
    args.addAll(workflow.baseFlags());
    boolean unix = values.isChecked(OptionCatalog.ID_UNIX);
    for (OptionSpec spec : OptionCatalog.forWorkflow(workflow)) {
      appendOption(args, spec, values);
    }
    appendPositionals(args, workflow, values, unix);
    return List.copyOf(args);
  }

  private static void appendOption(List<String> args, OptionSpec spec, FormValues values) {
    String id = spec.id();
    switch (spec.type()) {
      case TOGGLE -> {
        if (values.isChecked(id)) {
          args.add(spec.flag());
        }
      }
      case FLAG_CHOICE -> {
        String value = values.get(id).trim();
        if (!value.isEmpty()) {
          args.add(value);
        }
      }
      case COUNT -> {
        String raw = values.get(id).trim();
        if (raw.isEmpty()) {
          return;
        }
        int count;
        try {
          count = Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
          // Push the raw token through so the CLI validation reports it
          args.add(spec.flag());
          args.add(raw);
          return;
        }
        for (int index = 0; index < Math.max(0, count); index++) {
          args.add(spec.flag());
        }
      }
      case LINES -> {
        for (String line : lines(values.get(id))) {
          args.add(spec.flag());
          args.add(line);
        }
      }
      case CHOICE, TEXT, NUMBER, FILE, DIR -> {
        String value = values.get(id).trim();
        if (!value.isEmpty()) {
          args.add(spec.flag());
          args.add(value);
        }
      }
    }
  }

  private static void appendPositionals(
      List<String> args, Workflow workflow, FormValues values, boolean unix) {
    switch (workflow) {
      case CLIENT -> {
        addToken(args, values.get("client.host"));
        if (!unix) {
          addToken(args, values.get("client.port"));
        }
      }
      case LISTEN -> addToken(args, unix ? values.get("listen.path") : values.get("listen.port"));
      case HTTP_SERVER -> addToken(args, values.get("http.port"));
      case SCAN -> {
        if (values.isChecked(OptionCatalog.ID_NMAP)) {
          List<String> targets = lines(values.get("scan.targets"));
          if (targets.isEmpty()) {
            addToken(args, values.get("scan.host"));
          } else {
            args.addAll(targets);
          }
        } else {
          addToken(args, values.get("scan.host"));
          args.addAll(words(values.get("scan.ports")));
        }
      }
      case PING -> args.addAll(lines(values.get("ping.targets")));
      case DNS -> {
        if (!values.isChecked(OptionCatalog.ID_DNS_SERVERS)) {
          addToken(args, values.get("dns.type"));
          args.addAll(lines(values.get("dns.names")));
        }
      }
      case HTTP_REQUEST -> addToken(args, values.get("http.url"));
      case FORWARD, PROXY -> {
        // No positional arguments
      }
      case HASH -> args.addAll(lines(values.get("hash.inputs")));
      case ENCODE, DECODE, HEXDUMP -> addToken(args, values.get("filter.input"));
    }
  }

  private static void addToken(List<String> args, String value) {
    String trimmed = value == null ? "" : value.trim();
    if (!trimmed.isEmpty()) {
      args.add(trimmed);
    }
  }

  private static List<String> lines(String raw) {
    List<String> result = new ArrayList<>();
    if (raw == null || raw.isBlank()) {
      return result;
    }
    for (String line : raw.split("\\R")) {
      String trimmed = line.trim();
      if (!trimmed.isEmpty()) {
        result.add(trimmed);
      }
    }
    return result;
  }

  private static List<String> words(String raw) {
    List<String> result = new ArrayList<>();
    if (raw == null || raw.isBlank()) {
      return result;
    }
    for (String word : raw.trim().split("\\s+")) {
      if (!word.isEmpty()) {
        result.add(word);
      }
    }
    return result;
  }
}
