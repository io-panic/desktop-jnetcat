package com.ioleak.jnetcat.config;

import java.util.Locale;

/**
 * Hash algorithms available to {@code --jn-hash}: JCA name and expected hex digest length. Parsing
 * accepts case-insensitive names with or without dashes ({@code sha256}, {@code SHA-256}).
 */
public enum HashAlgorithm {
  MD5("MD5", 32),
  SHA1("SHA-1", 40),
  SHA256("SHA-256", 64),
  SHA384("SHA-384", 96),
  SHA512("SHA-512", 128);

  private final String jcaName;
  private final int hexLength;

  HashAlgorithm(String jcaName, int hexLength) {
    this.jcaName = jcaName;
    this.hexLength = hexLength;
  }

  /** Name passed to {@code MessageDigest.getInstance}. */
  public String jcaName() {
    return jcaName;
  }

  /** Number of hex characters of a digest ({@code 2 * digest length}). */
  public int hexLength() {
    return hexLength;
  }

  /** Lower case label used on the command line and in reports ({@code sha256}, {@code md5}). */
  public String label() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static HashAlgorithm parse(String value) {
    String candidate =
        value == null
            ? ""
            : value.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    for (HashAlgorithm algorithm : values()) {
      if (algorithm.name().equalsIgnoreCase(candidate)) {
        return algorithm;
      }
    }
    throw new IllegalArgumentException(
        "Invalid hash algorithm '" + value + "' (expected md5, sha1, sha256, sha384 or sha512)");
  }
}
