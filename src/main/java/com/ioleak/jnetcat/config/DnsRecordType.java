package com.ioleak.jnetcat.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** DNS record types supported by {@code --jn-dns <type>} (wire type codes). */
public enum DnsRecordType {
  A(1),
  NS(2),
  CNAME(5),
  SOA(6),
  PTR(12),
  MX(15),
  TXT(16),
  AAAA(28),
  AXFR(252),
  ANY(255);

  private final int code;

  DnsRecordType(int code) {
    this.code = code;
  }

  /** DNS wire type code ({@code AXFR} and {@code ANY} use the query-only codes). */
  public int code() {
    return code;
  }

  /**
   * Parses a record type name (case-insensitive, surrounding spaces ignored).
   *
   * @throws IllegalArgumentException naming the accepted values
   */
  public static DnsRecordType parse(String value) {
    String candidate = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    try {
      return DnsRecordType.valueOf(candidate);
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException(
          "'" + value + "' (expected A, AAAA, MX, TXT, NS, PTR, SOA, CNAME, ANY or AXFR)");
    }
  }

  /**
   * Parses a comma separated list of record types ({@code A,AAAA,MX}), case-insensitive; duplicates
   * are removed while the given order is kept.
   *
   * @throws IllegalArgumentException when the value is blank, has an empty entry or an unknown type
   */
  public static List<DnsRecordType> parseList(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(
          "'' (expected A, AAAA, MX, TXT, NS, PTR, SOA, CNAME, ANY or AXFR)");
    }
    List<DnsRecordType> types = new ArrayList<>();
    for (String item : value.split(",", -1)) {
      String trimmed = item.trim();
      if (trimmed.isEmpty()) {
        throw new IllegalArgumentException("'" + value + "' (empty entry in the type list)");
      }
      DnsRecordType type = parse(trimmed);
      if (!types.contains(type)) {
        types.add(type);
      }
    }
    return List.copyOf(types);
  }
}
