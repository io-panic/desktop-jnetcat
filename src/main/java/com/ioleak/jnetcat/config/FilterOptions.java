package com.ioleak.jnetcat.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Hash, encoding and hexdump options ({@code --jn-hash}, {@code --jn-hash-check}, {@code
 * --jn-encode}, {@code --jn-decode}, {@code --jn-hexdump}): one-shot local stream filters. Exactly
 * one of a hash algorithm, a codec format or a file hexdump is active; inputs are the positional
 * file names ({@code -} or none = stdin).
 */
public record FilterOptions(
    HashAlgorithm algorithm,
    String expectedHash,
    CodecFormat codec,
    boolean decode,
    boolean hexdump,
    List<String> inputs) {

  /** Convenience constructor for the hash/codec cases (no file hexdump). */
  public FilterOptions(
      HashAlgorithm algorithm,
      String expectedHash,
      CodecFormat codec,
      boolean decode,
      List<String> inputs) {
    this(algorithm, expectedHash, codec, decode, false, inputs);
  }

  public FilterOptions {
    inputs = inputs == null ? List.of() : List.copyOf(cleanInputs(inputs));
    if (algorithm != null && codec != null) {
      throw new IllegalArgumentException(
          "Options --jn-hash and --jn-encode/--jn-decode are mutually exclusive");
    }
    if (hexdump && (algorithm != null || codec != null || expectedHash != null)) {
      throw new IllegalArgumentException(
          "Option --jn-hexdump cannot be combined with --jn-hash, --jn-encode or --jn-decode");
    }
    if (expectedHash != null) {
      if (algorithm == null) {
        throw new IllegalArgumentException("--jn-hash-check requires --jn-hash <algorithm>");
      }
      expectedHash = normalizeHash(expectedHash, algorithm);
    }
    if (codec != null && inputs.size() > 1) {
      throw new IllegalArgumentException(
          "--jn-encode/--jn-decode accept a single input file (got " + inputs.size() + ")");
    }
    if (hexdump && inputs.size() > 1) {
      throw new IllegalArgumentException(
          "--jn-hexdump accepts a single input file (got " + inputs.size() + ")");
    }
  }

  public static FilterOptions defaults() {
    return new FilterOptions(null, null, null, false, false, List.of());
  }

  /** True when any filter option is set (used to reject them outside filter mode). */
  public boolean hasOptions() {
    return algorithm != null
        || expectedHash != null
        || codec != null
        || decode
        || hexdump
        || !inputs.isEmpty();
  }

  public boolean isHash() {
    return algorithm != null;
  }

  public boolean isCodec() {
    return codec != null;
  }

  public boolean isHexdump() {
    return hexdump;
  }

  private static List<String> cleanInputs(List<String> values) {
    List<String> cleaned = new ArrayList<>();
    for (String value : values) {
      if (value != null && !value.isBlank()) {
        cleaned.add(value.trim());
      }
    }
    return cleaned;
  }

  /**
   * Normalises an expected digest: lower case, optional {@code <algo>:} prefix, {@code :} and white
   * space separators removed (the format printed by {@code --jn-send/--jn-receive} and {@code
   * openssl} is accepted).
   */
  static String normalizeHash(String value, HashAlgorithm algorithm) {
    String candidate = value.trim().toLowerCase(Locale.ROOT);
    String prefix = algorithm.label() + ":";
    if (candidate.startsWith(prefix)) {
      candidate = candidate.substring(prefix.length());
    }
    candidate = candidate.replace(":", "").replaceAll("\\s", "");
    if (candidate.length() != algorithm.hexLength() || !candidate.matches("[0-9a-f]+")) {
      throw new IllegalArgumentException(
          "Invalid expected hash for "
              + algorithm.label()
              + " (expected "
              + algorithm.hexLength()
              + " hex characters)");
    }
    return candidate;
  }
}
