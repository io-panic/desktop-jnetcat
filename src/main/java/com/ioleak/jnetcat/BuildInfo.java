package com.ioleak.jnetcat;

/**
 * Version injected by the {@code native} profile ({@code -Djnetcat.version=${project.version}}).
 * The class is initialized at native-image build time, so the value is baked into the executable.
 */
final class BuildInfo {

  static final String NATIVE_VERSION = System.getProperty("jnetcat.version", "");

  private BuildInfo() {}
}
