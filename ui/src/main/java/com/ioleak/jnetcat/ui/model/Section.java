package com.ioleak.jnetcat.ui.model;

/** Visual groups of the generated form. */
public enum Section {
  TARGET("Target"),
  ADDRESSING("Addressing and protocol"),
  LISTEN("Listen and handler"),
  TIMING("Timeouts and delays"),
  TLS("TLS / STARTTLS"),
  PROXY("Proxy"),
  IO("Input / output"),
  OUTPUT("Output and logging"),
  SCAN("Scan"),
  PING("Ping"),
  HTTP("HTTP request"),
  DNS("DNS"),
  FILTER("Filter"),
  MISC("Miscellaneous");

  private final String title;

  Section(String title) {
    this.title = title;
  }

  public String title() {
    return title;
  }
}
