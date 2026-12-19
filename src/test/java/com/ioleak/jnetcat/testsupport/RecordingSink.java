package com.ioleak.jnetcat.testsupport;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.OutputSink;

/**
 * Test sink: records every chunk, keeping its direction, and can concatenate a direction.
 */
public final class RecordingSink implements OutputSink {

  public record Chunk(Direction direction, byte[] data) {
  }

  private final List<Chunk> chunks = new ArrayList<>();

  @Override
  public synchronized void onData(Direction direction, byte[] data, int offset, int length) {
    chunks.add(new Chunk(direction, Arrays.copyOfRange(data, offset, offset + length)));
  }

  public synchronized List<Chunk> chunks() {
    return List.copyOf(chunks);
  }

  public synchronized byte[] received() {
    return concat(Direction.IN);
  }

  public synchronized byte[] sent() {
    return concat(Direction.OUT);
  }

  public synchronized String receivedText() {
    return new String(received(), StandardCharsets.UTF_8);
  }

  public synchronized String sentText() {
    return new String(sent(), StandardCharsets.UTF_8);
  }

  private byte[] concat(Direction direction) {
    ByteArrayOutputStream result = new ByteArrayOutputStream();
    for (Chunk chunk : chunks) {
      if (chunk.direction() == direction) {
        result.write(chunk.data(), 0, chunk.data().length);
      }
    }
    return result.toByteArray();
  }

  @Override
  public void flush() {
    // Nothing to flush
  }
}
