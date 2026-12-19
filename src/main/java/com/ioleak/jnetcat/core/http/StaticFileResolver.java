package com.ioleak.jnetcat.core.http;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Maps an HTTP request target to a file or directory below the web root.
 * Rejects {@code ..} segments, NUL bytes, Windows separators / drive prefixes and symlinks
 * that escape the root ({@code toRealPath()} check).
 */
public final class StaticFileResolver {

  public enum Kind {
    FILE,
    DIRECTORY,
    REDIRECT,
    NOT_FOUND,
    FORBIDDEN,
    BAD_REQUEST
  }

  /**
   * @param kind        what the server should do
   * @param path        resolved path on disk (FILE, DIRECTORY and REDIRECT)
   * @param requestPath normalized request path: decoded, leading slash, trailing slash for directories
   */
  public record Resolution(Kind kind, Path path, String requestPath) {
  }

  private static final boolean WINDOWS = File.separatorChar == '\\';

  private final Path root;

  public StaticFileResolver(Path root) throws IOException {
    this.root = root.toRealPath();
  }

  public Path root() {
    return root;
  }

  public Resolution resolve(String target) {
    if (target == null || target.isEmpty() || target.charAt(0) != '/') {
      return new Resolution(Kind.BAD_REQUEST, null, null);
    }

    String rawPath = target;
    int query = rawPath.indexOf('?');
    if (query >= 0) {
      rawPath = rawPath.substring(0, query);
    }

    String decoded;
    try {
      decoded = UrlPaths.decode(rawPath);
    } catch (IllegalArgumentException ex) {
      return new Resolution(Kind.BAD_REQUEST, null, null);
    }
    if (decoded.indexOf('\0') >= 0 || (WINDOWS && decoded.indexOf('\\') >= 0)) {
      return new Resolution(Kind.BAD_REQUEST, null, null);
    }

    boolean trailingSlash = decoded.endsWith("/");
    List<String> segments = new ArrayList<>();
    for (String segment : decoded.split("/")) {
      if (segment.isEmpty() || segment.equals(".")) {
        continue;
      }
      if (segment.equals("..") || (WINDOWS && segment.indexOf(':') >= 0)) {
        return new Resolution(Kind.FORBIDDEN, null, safePath(decoded));
      }
      segments.add(segment);
    }

    Path candidate = root;
    for (String segment : segments) {
      try {
        candidate = candidate.resolve(segment);
      } catch (InvalidPathException ex) {
        return new Resolution(Kind.BAD_REQUEST, null, null);
      }
    }
    candidate = candidate.normalize();
    if (!candidate.startsWith(root)) {
      return new Resolution(Kind.FORBIDDEN, null, safePath(decoded));
    }

    StringBuilder normalized = new StringBuilder();
    for (String segment : segments) {
      normalized.append('/').append(segment);
    }
    if (segments.isEmpty() || trailingSlash) {
      normalized.append('/');
    }
    String requestPath = normalized.toString();

    if (!Files.exists(candidate)) {
      return new Resolution(Kind.NOT_FOUND, candidate, requestPath);
    }
    Path real;
    try {
      real = candidate.toRealPath();
    } catch (IOException ex) {
      return new Resolution(Kind.FORBIDDEN, candidate, requestPath);
    }
    if (!real.startsWith(root)) {
      return new Resolution(Kind.FORBIDDEN, candidate, requestPath);
    }
    if (Files.isDirectory(real)) {
      return new Resolution(trailingSlash ? Kind.DIRECTORY : Kind.REDIRECT, real, requestPath);
    }
    if (Files.isRegularFile(real)) {
      return new Resolution(Kind.FILE, real, requestPath);
    }
    return new Resolution(Kind.NOT_FOUND, real, requestPath);
  }

  /** The {@code index.html} file inside a directory when it exists and stays inside the root. */
  public Optional<Path> indexFile(Path directory) {
    Path index = directory.resolve("index.html");
    try {
      if (!Files.isRegularFile(index)) {
        return Optional.empty();
      }
      Path real = index.toRealPath();
      return real.startsWith(root) ? Optional.of(real) : Optional.empty();
    } catch (IOException ex) {
      return Optional.empty();
    }
  }

  private static String safePath(String decoded) {
    return decoded.startsWith("/") ? decoded : "/";
  }
}
