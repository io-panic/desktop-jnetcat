package com.ioleak.jnetcat.config;

import java.util.Locale;

/** Text encodings available to {@code --jn-encode} / {@code --jn-decode}. */
public enum CodecFormat {
  /** Standard Base64 (RFC 4648 section 4, {@code +} and {@code /}, padded). */
  BASE64,
  /** URL and file name safe Base64 (RFC 4648 section 5, {@code -} and {@code _}, no padding). */
  BASE64URL,
  /** Lower case hexadecimal, two characters per byte. */
  HEX;

  public String label() {
    return name().toLowerCase(Locale.ROOT);
  }

  public static CodecFormat parse(String value) {
    String candidate =
        value == null
            ? ""
            : value.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
    return switch (candidate) {
      case "base64", "b64" -> BASE64;
      case "base64url", "b64url", "urlsafe" -> BASE64URL;
      case "hex" -> HEX;
      default ->
          throw new IllegalArgumentException(
              "Invalid codec format '" + value + "' (expected base64, base64url or hex)");
    };
  }
}
