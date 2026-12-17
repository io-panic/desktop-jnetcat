package com.ioleak.jnetcat.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.ioleak.jnetcat.format.OutputFormat;

/**
 * Loads an optional, flat JSON profile. Every field is optional; missing fields
 * keep their default value, and the command line still has the last word.
 */
public final class ProfileLoader {

  private static final ObjectMapper MAPPER = JsonMapper.builder()
          .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
          .build();

  private ProfileLoader() {
  }

  public static final class ProfileException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProfileException(String message) {
      super(message);
    }
  }

  public record Profile(
          Mode mode,
          Protocol protocol,
          String host,
          Integer port,
          ServerKind serverKind,
          OutputFormat output,
          Integer soTimeoutMs,
          Boolean keepListening,
          Boolean interactive,
          String quotesFile) {
  }

  public static void apply(Path profileFile, RunConfig.Builder builder) {
    if (profileFile == null) {
      return;
    }
    if (!Files.isRegularFile(profileFile)) {
      throw new ProfileException("Profile file not found: " + profileFile);
    }

    Profile profile = read(profileFile);

    if (profile.mode() != null) {
      builder.mode(profile.mode());
    }
    if (profile.protocol() != null) {
      builder.protocol(profile.protocol());
    }
    if (profile.host() != null) {
      builder.host(profile.host());
    }
    if (profile.port() != null) {
      builder.port(profile.port());
    }
    if (profile.serverKind() != null) {
      builder.serverKind(profile.serverKind());
    }
    if (profile.output() != null) {
      builder.output(profile.output());
    }
    if (profile.soTimeoutMs() != null) {
      builder.soTimeoutMs(profile.soTimeoutMs());
    }
    if (profile.keepListening() != null) {
      builder.keepListening(profile.keepListening());
    }
    if (profile.interactive() != null) {
      builder.interactive(profile.interactive());
    }
    if (profile.quotesFile() != null) {
      builder.quotesFile(Path.of(profile.quotesFile()));
    }
  }

  private static Profile read(Path profileFile) {
    String content;
    try {
      content = Files.readString(profileFile, StandardCharsets.UTF_8);
    } catch (IOException ex) {
      throw new ProfileException("Cannot read profile " + profileFile + ": " + ex.getMessage());
    }

    try {
      return MAPPER.readValue(content, Profile.class);
    } catch (UnrecognizedPropertyException ex) {
      throw new ProfileException("Unknown profile field '" + ex.getPropertyName() + "' in " + profileFile);
    } catch (IOException ex) {
      throw new ProfileException("Invalid profile " + profileFile + ": " + ex.getMessage());
    }
  }
}
