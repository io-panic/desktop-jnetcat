package com.ioleak.jnetcat.core.handler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ExecHandlerTest {

  private static byte[] send(ExecHandler handler, String text) {
    byte[] data = text.getBytes(StandardCharsets.UTF_8);
    return handler.onData(data, data.length);
  }

  private static String decode(byte[] reply) {
    return reply == null ? "" : new String(reply, StandardCharsets.UTF_8);
  }

  @Test
  void onData_splitAcrossChunks_executesOnlyCompleteLine() {
    ExecHandler handler = new ExecHandler();

    assertNull(send(handler, "echo jnet"));

    String reply = decode(send(handler, "cat-fragmented\n"));

    assertTrue(reply.contains("jnetcat-fragmented"), "reply was: " + reply);
  }

  @Test
  void onData_severalLinesInOneChunk_executesEachLine() {
    ExecHandler handler = new ExecHandler();

    String reply = decode(send(handler, "echo first\necho second\n"));

    assertTrue(reply.contains("first"), "reply was: " + reply);
    assertTrue(reply.contains("second"), "reply was: " + reply);
  }

  @Test
  void onEndOfStream_executesTrailingLineWithoutNewline() {
    ExecHandler handler = new ExecHandler();

    assertNull(send(handler, "echo trailing"));

    String reply = decode(handler.onEndOfStream());

    assertTrue(reply.contains("trailing"), "reply was: " + reply);
    assertNull(handler.onEndOfStream());
  }

  @Test
  void onEndOfStream_withoutPendingLine_returnsNull() {
    ExecHandler handler = new ExecHandler();

    assertTrue(decode(send(handler, "echo complete\n")).contains("complete"));
    assertNull(handler.onEndOfStream());
  }

  @Test
  void onData_lineTooLong_reportsErrorAndSkipsUntilNewline() {
    ExecHandler handler = new ExecHandler();
    byte[] tooLong = "echo ".concat("a".repeat(9000)).getBytes(StandardCharsets.UTF_8);

    String error = decode(handler.onData(tooLong, tooLong.length));

    assertTrue(error.contains("exceeds"), "reply was: " + error);

    String next = decode(send(handler, "\necho after\n"));
    assertTrue(next.contains("after"), "reply was: " + next);
    assertFalse(next.contains("exceeds"), "reply was: " + next);
  }
}
