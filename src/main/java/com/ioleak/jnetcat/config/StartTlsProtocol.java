package com.ioleak.jnetcat.config;

import java.util.Locale;

/**
 * Plaintext protocol upgraded to TLS by {@code --jn-starttls}: SMTP ({@code EHLO} + {@code
 * STARTTLS}), IMAP ({@code a001 STARTTLS}), POP3 ({@code STLS}) or LDAP (StartTLS extended request,
 * OID {@code 1.3.6.1.4.1.1466.20037}).
 */
public enum StartTlsProtocol {
  SMTP,
  IMAP,
  POP3,
  LDAP;

  /**
   * Parses a STARTTLS protocol name (case-insensitive, surrounding spaces ignored).
   *
   * @throws IllegalArgumentException with a message naming the invalid value and the accepted ones
   */
  public static StartTlsProtocol parse(String value) {
    String candidate = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    return switch (candidate) {
      case "smtp" -> SMTP;
      case "imap" -> IMAP;
      case "pop3" -> POP3;
      case "ldap" -> LDAP;
      default ->
          throw new IllegalArgumentException("'" + value + "' (expected smtp, imap, pop3 or ldap)");
    };
  }
}
