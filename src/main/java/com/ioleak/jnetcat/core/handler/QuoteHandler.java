package com.ioleak.jnetcat.core.handler;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/** Answers every datagram with a random quote read from a text file (one quote per line). */
public final class QuoteHandler implements DatagramHandler {

  private final List<String> quotes;
  private final Random random = new Random();

  public QuoteHandler(Path quotesFile) {
    if (quotesFile == null || !Files.isRegularFile(quotesFile)) {
      throw new IllegalArgumentException("Quotes file not found: " + quotesFile);
    }

    try {
      quotes =
          Files.readAllLines(quotesFile, StandardCharsets.UTF_8).stream()
              .filter(line -> !line.isBlank())
              .toList();
    } catch (IOException ex) {
      throw new UncheckedIOException("Cannot read quotes file " + quotesFile, ex);
    }

    if (quotes.isEmpty()) {
      throw new IllegalArgumentException("Quotes file is empty: " + quotesFile);
    }
  }

  @Override
  public byte[] onData(byte[] datagram) {
    String quote = quotes.get(random.nextInt(quotes.size()));
    return quote.getBytes(StandardCharsets.UTF_8);
  }
}
