package com.ioleak.jnetcat.config;

import java.util.ArrayList;
import java.util.List;

/**
 * Listen-mode peer filter: either an allow list or a deny list of patterns
 * ({@code *}, IP literal, CIDR or host name). Patterns are compiled when the server binds.
 */
public record AccessPolicy(List<String> allow, List<String> deny) {

  public AccessPolicy {
    allow = allow == null ? List.of() : List.copyOf(nonBlank(allow));
    deny = deny == null ? List.of() : List.copyOf(nonBlank(deny));
    if (!allow.isEmpty() && !deny.isEmpty()) {
      throw new IllegalArgumentException("--allow and --deny are mutually exclusive");
    }
  }

  private static List<String> nonBlank(List<String> values) {
    List<String> result = new ArrayList<>();
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        result.add(value.trim());
      }
    }
    return result;
  }

  public static AccessPolicy none() {
    return new AccessPolicy(List.of(), List.of());
  }

  public boolean isEmpty() {
    return allow.isEmpty() && deny.isEmpty();
  }
}
