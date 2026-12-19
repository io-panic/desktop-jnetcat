package com.ioleak.jnetcat.core.ping;

import com.ioleak.jnetcat.core.NetworkTool;
import java.util.List;

/**
 * Common contract of the TCP connect ({@link TcpPinger}) and ICMP echo ({@link IcmpPinger}) pingers
 * used by {@code --jn-ping}.
 */
public interface Pinger extends NetworkTool {

  /** Results ranked by average latency (see {@link PingResult#ranked(List)}). */
  List<PingResult> results();

  /** Target resolution errors (unresolved hosts, invalid specifications). */
  List<String> errors();

  boolean anySucceeded();
}
