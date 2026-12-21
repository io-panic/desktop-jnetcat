package com.ioleak.jnetcat.ui.model;

/** One selectable value with its display label. */
public record Choice(String value, String label) {

  public static Choice of(String value) {
    return new Choice(value, value);
  }

  @Override
  public String toString() {
    return label;
  }
}
