package com.ioleak.jnetcat.ui.model;

/** How an option is edited in the form and turned into command line tokens. */
public enum OptionType {
  /** Boolean flag, emitted alone when checked. */
  TOGGLE,
  /** Free text value, emitted as {@code flag value}. */
  TEXT,
  /** Integer value (validated by the CLI), emitted as {@code flag value}. */
  NUMBER,
  /** File path (with a browse button). */
  FILE,
  /** Directory path (with a browse button). */
  DIR,
  /** Closed choice list, emitted as {@code flag value}. */
  CHOICE,
  /** Choice between literal flag tokens, the selected token is emitted alone. */
  FLAG_CHOICE,
  /** Multi-line text, each non-blank line emitted as {@code flag line}. */
  LINES,
  /** Repetition count: emits {@code flag} as many times as requested (e.g. -v -v). */
  COUNT
}
