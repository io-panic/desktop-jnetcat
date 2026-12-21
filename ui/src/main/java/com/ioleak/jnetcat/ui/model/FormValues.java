package com.ioleak.jnetcat.ui.model;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Raw form values keyed by option or positional id. Shared across workflows so common fields keep
 * their value.
 */
public final class FormValues {

  private final Map<String, String> values = new LinkedHashMap<>();

  public String get(String id) {
    String value = values.get(id);
    return value == null ? "" : value;
  }

  public boolean isChecked(String id) {
    return "true".equals(values.get(id));
  }

  public void set(String id, String value) {
    if (value == null || value.isEmpty()) {
      values.remove(id);
    } else {
      values.put(id, value);
    }
  }

  public void setChecked(String id, boolean checked) {
    if (checked) {
      values.put(id, "true");
    } else {
      values.remove(id);
    }
  }

  public void clear() {
    values.clear();
  }

  public Map<String, String> asMap() {
    return Map.copyOf(values);
  }

  /** Restores values previously exported with {@link #asMap()}. */
  public void load(Map<String, String> saved) {
    values.clear();
    if (saved != null) {
      saved.forEach(this::set);
    }
  }
}
