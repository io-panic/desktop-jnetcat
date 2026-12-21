package com.ioleak.jnetcat.ui.model;

import java.io.File;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves how to run the CLI for a generated argument list: the bundled jlink runtime of the UI
 * distribution when present, else a native executable next to the UI, else the JVM running the UI
 * with the current class path (which contains {@code jnetcat.jar}).
 */
public final class CliLauncher {

  private static final String MAIN_CLASS = "com.ioleak.jnetcat.JNetcat";
  private static final String UTF8_FLAGS_PREFIX = "-Dstdout.encoding=UTF-8";

  private CliLauncher() {}

  public static List<String> resolve(List<String> cliArgs) {
    return resolve(
        locateAppHome(),
        Path.of(System.getProperty("java.home", "")),
        System.getProperty("java.class.path", ""),
        cliArgs);
  }

  static List<String> resolve(Path appHome, Path javaHome, String classpath, List<String> cliArgs) {
    if (appHome != null) {
      Path bundledJava = javaBinary(appHome.resolve("jre"));
      Path cliJar = appHome.resolve("lib").resolve("jnetcat.jar");
      if (bundledJava != null && Files.isRegularFile(cliJar)) {
        List<String> command = new ArrayList<>();
        command.add(bundledJava.toString());
        command.addAll(encodingFlags());
        command.add("-cp");
        command.add(appHome.resolve("lib") + File.separator + "*");
        command.add(MAIN_CLASS);
        command.addAll(cliArgs);
        return List.copyOf(command);
      }
      Path appCliJar = appImageCliJar(appHome);
      if (appCliJar != null) {
        Path launcher = appImageLauncher(appHome);
        if (launcher != null) {
          List<String> command = new ArrayList<>();
          command.add(launcher.toString());
          command.add("--cli");
          command.addAll(cliArgs);
          return List.copyOf(command);
        }
        Path appRuntimeJava = javaBinary(appHome.resolve("runtime"));
        if (appRuntimeJava != null) {
          List<String> command = new ArrayList<>();
          command.add(appRuntimeJava.toString());
          command.addAll(encodingFlags());
          command.add("-cp");
          command.add(appCliJar.getParent() + File.separator + "*");
          command.add(MAIN_CLASS);
          command.addAll(cliArgs);
          return List.copyOf(command);
        }
      }
      Path nativeExe = nativeExecutable(appHome);
      if (nativeExe != null) {
        List<String> command = new ArrayList<>();
        command.add(nativeExe.toString());
        command.addAll(cliArgs);
        return List.copyOf(command);
      }
    }
    Path java = javaBinary(javaHome);
    List<String> command = new ArrayList<>();
    command.add(java == null ? "java" : java.toString());
    command.addAll(encodingFlags());
    command.add("-cp");
    command.add(classpath);
    command.add(MAIN_CLASS);
    command.addAll(cliArgs);
    return List.copyOf(command);
  }

  private static List<String> encodingFlags() {
    return List.of(UTF8_FLAGS_PREFIX, "-Dstderr.encoding=UTF-8", "-Dfile.encoding=UTF-8");
  }

  /**
   * JVM executable of a runtime home. On Windows {@code javaw.exe} is preferred so the CLI child
   * never opens a console window; its standard streams are still connected to the UI pipes.
   */
  private static Path javaBinary(Path home) {
    if (home == null) {
      return null;
    }
    for (String name : List.of("javaw.exe", "java.exe", "java")) {
      Path candidate = home.resolve("bin").resolve(name);
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
    }
    return null;
  }

  private static Path nativeExecutable(Path home) {
    for (String name : List.of("jnetcat.exe", "jnetcat")) {
      Path candidate = home.resolve(name);
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
    }
    return null;
  }

  /** CLI jar of a jpackage app-image: {@code app/} on Windows, {@code lib/app/} on Linux. */
  private static Path appImageCliJar(Path home) {
    for (Path candidate :
        List.of(
            home.resolve("app").resolve("jnetcat.jar"),
            home.resolve("lib").resolve("app").resolve("jnetcat.jar"))) {
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
    }
    return null;
  }

  private static Path appImageLauncher(Path home) {
    for (Path candidate :
        List.of(
            home.resolve("JNetcatUI.exe"),
            home.resolve("bin").resolve("JNetcatUI"),
            home.resolve("bin").resolve("JNetcatUI.exe"))) {
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
    }
    return null;
  }

  /** Directory of the UI distribution (the parent of {@code lib/}) when running from a jar. */
  static Path locateAppHome() {
    try {
      Path location =
          Path.of(CliLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      Path directory = Files.isDirectory(location) ? location : location.getParent();
      if (directory == null) {
        return null;
      }
      Path folder = directory.getFileName();
      if (folder == null) {
        return null;
      }
      String name = folder.toString();
      Path parent = directory.getParent();
      if ("app".equals(name)) {
        Path grandParent = parent == null ? null : parent.getParent();
        Path parentName = parent == null ? null : parent.getFileName();
        if (grandParent != null && parentName != null && "lib".equals(parentName.toString())) {
          return grandParent;
        }
        return parent;
      }
      if ("lib".equals(name) || "jre".equals(name)) {
        return parent;
      }
      return null;
    } catch (URISyntaxException | RuntimeException ex) {
      return null;
    }
  }
}
