package com.ioleak.jnetcat.config;

import java.util.List;

/** TCP port-forward rules of a {@code --jn-forward} run. */
public record ForwardConfig(List<ForwardSpec> specs) {

  public ForwardConfig {
    specs = specs == null ? List.of() : List.copyOf(specs);
  }

  public static ForwardConfig empty() {
    return new ForwardConfig(List.of());
  }

  public boolean isEmpty() {
    return specs.isEmpty();
  }
}
