package com.ioleak.jnetcat.format;

public enum Direction {
  IN("IN "),
  OUT("OUT");

  private final String label;

  Direction(String label) {
    this.label = label;
  }

  public String label() {
    return label;
  }
}
