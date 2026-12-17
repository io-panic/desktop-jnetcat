package com.ioleak.jnetcat;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.ioleak.jnetcat.config.ProfileLoader;
import com.ioleak.jnetcat.config.RunConfig;
import com.ioleak.jnetcat.format.Direction;
import com.ioleak.jnetcat.format.HexOutput;

/**
 * Build-time self-test run with the bundled {@code jlink} runtime (see pom.xml).
 * It exercises every third-party library path actually used at runtime: Log4j configuration,
 * Jackson profile parsing and the output formatters. Any missing JDK module or library fails here.
 */
public final class SelfTest {

  private static final Logger LOG = LogManager.getLogger(SelfTest.class);

  private SelfTest() {
  }

  public static void main(String[] args) {
    try {
      LOG.info("self-test: logging initialized");

      RunConfig.Builder builder = RunConfig.builder();
      ProfileLoader.apply(Path.of("conf", "options.json"), builder);
      RunConfig config = builder.build();

      ByteArrayOutputStream out = new ByteArrayOutputStream();
      HexOutput hex = new HexOutput(out);
      byte[] data = {0x41, 0x42};
      hex.onData(Direction.OUT, data, 0, data.length);
      hex.onData(Direction.IN, data, 0, data.length);

      if (out.size() == 0) {
        throw new IllegalStateException("self-test produced no output");
      }

      System.out.println("self-test: OK (" + config.mode() + " " + config.protocol()
              + " port " + config.port() + ")");
      System.exit(0);
    } catch (Throwable error) {
      error.printStackTrace();
      System.exit(1);
    }
  }
}
