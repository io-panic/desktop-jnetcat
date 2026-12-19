package com.ioleak.jnetcat.util;

import com.ioleak.jnetcat.config.AddressFamily;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands scan target specifications: host names, IPv4 literals, last-octet ranges ({@code
 * 192.168.1.1-20}), IPv4 CIDR ({@code 10.0.0.0/24}) and comma separated lists. IPv6 is accepted as
 * a literal address only (no CIDR, no ranges). Resolution errors are returned per target so an
 * nmap-style scan can continue with the other targets.
 */
public final class TargetSpecs {

  /** Upper bound of expanded targets, protecting against accidental /8-wide scans. */
  public static final int MAX_TARGETS = 65536;

  private static final Pattern IPV4 =
      Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
  private static final Pattern IPV4_RANGE =
      Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})-(\\d{1,3})$");
  private static final Pattern IPV4_CIDR =
      Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})/(\\d{1,2})$");

  public record Target(String label, InetAddress address) {}

  public record Expansion(List<Target> targets, List<String> errors) {

    public Expansion {
      targets = List.copyOf(targets);
      errors = List.copyOf(errors);
    }
  }

  private TargetSpecs() {}

  public static Expansion expand(
      List<String> specs, List<String> excludeSpecs, AddressFamily family, boolean resolveDns) {
    List<String> errors = new ArrayList<>();
    Excludes excludes = new Excludes(errors, resolveDns);
    for (String item : split(excludeSpecs, "exclude")) {
      excludes.add(item);
    }

    List<Target> targets = new ArrayList<>();
    Set<InetAddress> seen = new HashSet<>();
    for (String item : split(specs, "target")) {
      long count = estimate(item);
      if ((long) targets.size() + count > MAX_TARGETS) {
        throw new IllegalArgumentException(
            "Target expansion exceeds "
                + MAX_TARGETS
                + " addresses (split the scan or use --jn-exclude)");
      }
      expandTarget(item, family, resolveDns, excludes, targets, seen, errors);
    }
    return new Expansion(targets, errors);
  }

  private static void expandTarget(
      String item,
      AddressFamily family,
      boolean resolveDns,
      Excludes excludes,
      List<Target> targets,
      Set<InetAddress> seen,
      List<String> errors) {
    Matcher cidr = IPV4_CIDR.matcher(item);
    if (cidr.matches()) {
      int[] octets = octets(cidr.group(1), cidr.group(2), cidr.group(3), cidr.group(4));
      int prefix = Integer.parseInt(cidr.group(5));
      if (octets == null) {
        errors.add("Invalid IPv4 address in target '" + item + "'");
        return;
      }
      if (prefix > 32) {
        errors.add("Invalid CIDR prefix in target '" + item + "' (expected 0-32)");
        return;
      }
      if (family == AddressFamily.IPV6) {
        errors.add("IPv4 target '" + item + "' does not match the requested address family (ipv6)");
        return;
      }
      long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
      long network = ipv4ToLong(octets) & mask;
      long broadcast = network | (~mask & 0xFFFFFFFFL);
      for (long value = network; value <= broadcast; value++) {
        addTarget(targets, seen, excludes, fromLong(value), null);
      }
      return;
    }

    Matcher range = IPV4_RANGE.matcher(item);
    if (range.matches()) {
      int[] octets = octets(range.group(1), range.group(2), range.group(3), range.group(4));
      int last = Integer.parseInt(range.group(5));
      if (octets == null || last > 255) {
        errors.add("Invalid IPv4 address in target '" + item + "'");
        return;
      }
      if (octets[3] > last) {
        errors.add("Invalid IPv4 range in target '" + item + "' (start is greater than end)");
        return;
      }
      if (family == AddressFamily.IPV6) {
        errors.add("IPv4 target '" + item + "' does not match the requested address family (ipv6)");
        return;
      }
      long prefix = ipv4ToLong(new int[] {octets[0], octets[1], octets[2], 0});
      for (int lastOctet = octets[3]; lastOctet <= last; lastOctet++) {
        addTarget(targets, seen, excludes, fromLong(prefix | lastOctet), null);
      }
      return;
    }

    Matcher single = IPV4.matcher(item);
    if (single.matches()) {
      int[] octets = octets(single.group(1), single.group(2), single.group(3), single.group(4));
      if (octets == null) {
        errors.add("Invalid IPv4 address in target '" + item + "'");
        return;
      }
      if (family == AddressFamily.IPV6) {
        errors.add("IPv4 target '" + item + "' does not match the requested address family (ipv6)");
        return;
      }
      addTarget(targets, seen, excludes, fromLong(ipv4ToLong(octets)), item);
      return;
    }

    if (item.contains(":")) {
      if (family == AddressFamily.IPV4) {
        errors.add("IPv6 target '" + item + "' does not match the requested address family (ipv4)");
        return;
      }
      try {
        addTarget(targets, seen, excludes, InetAddress.getByName(item), item);
      } catch (UnknownHostException ex) {
        errors.add("Invalid IPv6 address in target '" + item + "'");
      }
      return;
    }

    try {
      InetAddress address = AddressResolver.resolveDestination(item, family, resolveDns);
      addTarget(targets, seen, excludes, address, item);
    } catch (UnknownHostException ex) {
      errors.add("Cannot resolve host " + item + " (" + ex.getMessage() + ")");
    }
  }

  private static void addTarget(
      List<Target> targets,
      Set<InetAddress> seen,
      Excludes excludes,
      InetAddress address,
      String label) {
    if (excludes.matches(address) || !seen.add(address)) {
      return;
    }
    targets.add(new Target(label != null ? label : address.getHostAddress(), address));
  }

  private static long estimate(String item) {
    Matcher cidr = IPV4_CIDR.matcher(item);
    if (cidr.matches()) {
      int prefix = Integer.parseInt(cidr.group(5));
      return prefix > 32 ? 1L : 1L << (32 - prefix);
    }
    Matcher range = IPV4_RANGE.matcher(item);
    if (range.matches()) {
      int low = Integer.parseInt(range.group(4));
      int high = Integer.parseInt(range.group(5));
      return high >= low && high <= 255 ? high - low + 1L : 1L;
    }
    return 1L;
  }

  private static List<String> split(List<String> specs, String what) {
    List<String> items = new ArrayList<>();
    if (specs == null) {
      return items;
    }
    for (String spec : specs) {
      if (spec == null || spec.isBlank()) {
        continue;
      }
      for (String part : spec.split(",", -1)) {
        String trimmed = part.trim();
        if (trimmed.isEmpty()) {
          throw new IllegalArgumentException("Empty " + what + " entry in '" + spec + "'");
        }
        items.add(trimmed);
      }
    }
    return items;
  }

  private static int[] octets(String first, String second, String third, String fourth) {
    int[] octets = new int[4];
    String[] groups = {first, second, third, fourth};
    for (int index = 0; index < 4; index++) {
      int value = Integer.parseInt(groups[index]);
      if (value > 255) {
        return null;
      }
      octets[index] = value;
    }
    return octets;
  }

  private static long ipv4ToLong(int[] octets) {
    return ((long) octets[0] << 24)
        | ((long) octets[1] << 16)
        | ((long) octets[2] << 8)
        | octets[3];
  }

  private static long ipv4ToLong(byte[] bytes) {
    return ((long) (bytes[0] & 0xFF) << 24)
        | ((long) (bytes[1] & 0xFF) << 16)
        | ((long) (bytes[2] & 0xFF) << 8)
        | (bytes[3] & 0xFF);
  }

  private static InetAddress fromLong(long value) {
    byte[] bytes = {
      (byte) ((value >>> 24) & 0xFF),
      (byte) ((value >>> 16) & 0xFF),
      (byte) ((value >>> 8) & 0xFF),
      (byte) (value & 0xFF)
    };
    try {
      return InetAddress.getByAddress(bytes);
    } catch (UnknownHostException ex) {
      throw new IllegalStateException("Cannot build IPv4 address from " + value, ex);
    }
  }

  /** Exclusion rules compiled into IPv4 ranges and IPv6 addresses (never expanded). */
  private static final class Excludes {

    private final List<long[]> ipv4Ranges = new ArrayList<>();
    private final Set<InetAddress> ipv6 = new HashSet<>();
    private final List<String> errors;
    private final boolean resolveDns;

    Excludes(List<String> errors, boolean resolveDns) {
      this.errors = errors;
      this.resolveDns = resolveDns;
    }

    void add(String item) {
      Matcher cidr = IPV4_CIDR.matcher(item);
      if (cidr.matches()) {
        int[] octets = octets(cidr.group(1), cidr.group(2), cidr.group(3), cidr.group(4));
        int prefix = Integer.parseInt(cidr.group(5));
        if (octets == null || prefix > 32) {
          errors.add("Invalid exclude specification '" + item + "'");
          return;
        }
        long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        long network = ipv4ToLong(octets) & mask;
        ipv4Ranges.add(new long[] {network, network | (~mask & 0xFFFFFFFFL)});
        return;
      }

      Matcher range = IPV4_RANGE.matcher(item);
      if (range.matches()) {
        int[] octets = octets(range.group(1), range.group(2), range.group(3), range.group(4));
        int last = Integer.parseInt(range.group(5));
        if (octets == null || last > 255 || octets[3] > last) {
          errors.add("Invalid exclude specification '" + item + "'");
          return;
        }
        long base = ipv4ToLong(new int[] {octets[0], octets[1], octets[2], 0});
        ipv4Ranges.add(new long[] {base | octets[3], base | last});
        return;
      }

      Matcher single = IPV4.matcher(item);
      if (single.matches()) {
        int[] octets = octets(single.group(1), single.group(2), single.group(3), single.group(4));
        if (octets == null) {
          errors.add("Invalid exclude specification '" + item + "'");
          return;
        }
        long value = ipv4ToLong(octets);
        ipv4Ranges.add(new long[] {value, value});
        return;
      }

      if (item.contains(":")) {
        try {
          ipv6.add(InetAddress.getByName(item));
        } catch (UnknownHostException ex) {
          errors.add("Invalid exclude specification '" + item + "'");
        }
        return;
      }

      try {
        addAddress(AddressResolver.resolveDestination(item, AddressFamily.ANY, resolveDns));
      } catch (UnknownHostException ex) {
        errors.add("Cannot resolve excluded host " + item + " (" + ex.getMessage() + ")");
      }
    }

    private void addAddress(InetAddress address) {
      if (address instanceof Inet4Address) {
        long value = ipv4ToLong(address.getAddress());
        ipv4Ranges.add(new long[] {value, value});
      } else {
        ipv6.add(address);
      }
    }

    boolean matches(InetAddress address) {
      if (address instanceof Inet4Address) {
        long value = ipv4ToLong(address.getAddress());
        for (long[] range : ipv4Ranges) {
          if (value >= range[0] && value <= range[1]) {
            return true;
          }
        }
        return false;
      }
      return ipv6.contains(address);
    }
  }
}
