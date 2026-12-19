package com.ioleak.jnetcat.core;

import com.ioleak.jnetcat.config.AccessPolicy;
import com.ioleak.jnetcat.util.HostPattern;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * Compiled form of an {@link AccessPolicy}: patterns are validated and host names resolved once,
 * when the server binds.
 */
public final class AccessPolicyMatcher {

  private final List<HostPattern> allow;
  private final List<HostPattern> deny;

  private AccessPolicyMatcher(List<HostPattern> allow, List<HostPattern> deny) {
    this.allow = allow;
    this.deny = deny;
  }

  public static AccessPolicyMatcher compile(AccessPolicy policy, boolean resolveDns)
      throws IOException {
    if (policy == null || policy.isEmpty()) {
      return new AccessPolicyMatcher(List.of(), List.of());
    }
    return new AccessPolicyMatcher(
        compileAll(policy.allow(), "allow", resolveDns),
        compileAll(policy.deny(), "deny", resolveDns));
  }

  public boolean allows(InetAddress address) {
    if (!deny.isEmpty()) {
      return deny.stream().noneMatch(pattern -> pattern.matches(address));
    }
    if (!allow.isEmpty()) {
      return allow.stream().anyMatch(pattern -> pattern.matches(address));
    }
    return true;
  }

  public boolean isRestricted() {
    return !allow.isEmpty() || !deny.isEmpty();
  }

  private static List<HostPattern> compileAll(
      List<String> patterns, String option, boolean resolveDns) throws IOException {
    List<HostPattern> compiled = new ArrayList<>();
    for (String pattern : patterns) {
      try {
        compiled.add(HostPattern.parse(pattern, resolveDns));
      } catch (UnknownHostException | IllegalArgumentException ex) {
        throw new IOException(
            "Invalid --" + option + " entry '" + pattern + "': " + ex.getMessage(), ex);
      }
    }
    return compiled;
  }
}
