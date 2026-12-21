package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class CommandRendererTest {

  @Test
  void plainArgumentsAreNotQuoted() {
    assertEquals(
        "jnc -l -k 8080",
        CommandRenderer.render("jnc", List.of("-l", "-k", "8080"), CommandRenderer.Platform.POSIX));
  }

  @Test
  void posixQuotingUsesSingleQuotes() {
    assertEquals(
        "'hello world'", CommandRenderer.quote("hello world", CommandRenderer.Platform.POSIX));
    assertEquals("'it'\\''s'", CommandRenderer.quote("it's", CommandRenderer.Platform.POSIX));
    assertEquals(
        "'header: a b'", CommandRenderer.quote("header: a b", CommandRenderer.Platform.POSIX));
  }

  @Test
  void windowsQuotingEscapesQuotesAndTrailingBackslashes() {
    assertEquals(
        "\"hello world\"", CommandRenderer.quote("hello world", CommandRenderer.Platform.WINDOWS));
    assertEquals("\"a\\\"b\"", CommandRenderer.quote("a\"b", CommandRenderer.Platform.WINDOWS));
    assertEquals(
        "\"C:\\Program Files\\\\\"",
        CommandRenderer.quote("C:\\Program Files\\", CommandRenderer.Platform.WINDOWS));
  }

  @Test
  void emptyArgumentIsQuoted() {
    assertEquals("\"\"", CommandRenderer.quote("", CommandRenderer.Platform.WINDOWS));
    assertEquals("\"\"", CommandRenderer.quote("", CommandRenderer.Platform.POSIX));
  }

  @Test
  void urlsWithQueryStringsAreQuoted() {
    assertEquals(
        "'https://example.com/a?b=c'",
        CommandRenderer.quote("https://example.com/a?b=c", CommandRenderer.Platform.POSIX));
    assertEquals(
        "\"https://example.com/a?b=c\"",
        CommandRenderer.quote("https://example.com/a?b=c", CommandRenderer.Platform.WINDOWS));
  }
}
