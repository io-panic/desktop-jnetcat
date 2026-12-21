package com.ioleak.jnetcat.ui.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliLauncherTest {

  @Test
  void javawIsPreferredForTheCliChildWhenBothLaunchersExist(@TempDir Path home) throws IOException {
    Path java = home.resolve("jre").resolve("bin").resolve("java.exe");
    Path javaw = home.resolve("jre").resolve("bin").resolve("javaw.exe");
    Files.createDirectories(java.getParent());
    Files.writeString(java, "");
    Files.writeString(javaw, "");
    Path cliJar = home.resolve("lib").resolve("jnetcat.jar");
    Files.createDirectories(cliJar.getParent());
    Files.writeString(cliJar, "");

    List<String> command =
        CliLauncher.resolve(home, home.resolve("jre"), "", List.of("-l", "8080"));
    assertEquals(javaw.toString(), command.get(0));
  }

  @Test
  void bundledRuntimeIsUsedWhenPresent(@TempDir Path home) throws IOException {
    Path java = home.resolve("jre").resolve("bin").resolve("java.exe");
    Files.createDirectories(java.getParent());
    Files.writeString(java, "");
    Path cliJar = home.resolve("lib").resolve("jnetcat.jar");
    Files.createDirectories(cliJar.getParent());
    Files.writeString(cliJar, "");

    List<String> command =
        CliLauncher.resolve(home, home.resolve("jre"), "", List.of("-l", "8080"));
    assertEquals(java.toString(), command.get(0));
    assertTrue(command.contains("-Dstdout.encoding=UTF-8"));
    assertTrue(command.contains("com.ioleak.jnetcat.JNetcat"));
    assertTrue(command.contains(home.resolve("lib").toString() + File.separator + "*"));
    assertEquals(List.of("-l", "8080"), command.subList(command.size() - 2, command.size()));
  }

  @Test
  void jpackageAppImageLauncherRunsTheCliWithItsInternalFlag(@TempDir Path home)
      throws IOException {
    Path launcher = home.resolve("JNetcatUI.exe");
    Files.writeString(launcher, "");
    Path appCliJar = home.resolve("app").resolve("jnetcat.jar");
    Files.createDirectories(appCliJar.getParent());
    Files.writeString(appCliJar, "");

    List<String> command =
        CliLauncher.resolve(home, home.resolve("missing"), "", List.of("-l", "8080"));
    assertEquals(List.of(launcher.toString(), "--cli", "-l", "8080"), command);
  }

  @Test
  void jpackageAppImageLayoutUsesItsOwnRuntime(@TempDir Path home) throws IOException {
    Path java = home.resolve("runtime").resolve("bin").resolve("java.exe");
    Files.createDirectories(java.getParent());
    Files.writeString(java, "");
    Path appCliJar = home.resolve("app").resolve("jnetcat.jar");
    Files.createDirectories(appCliJar.getParent());
    Files.writeString(appCliJar, "");

    List<String> command =
        CliLauncher.resolve(home, home.resolve("missing"), "", List.of("--version"));
    assertEquals(java.toString(), command.get(0));
    assertTrue(command.contains(home.resolve("app") + File.separator + "*"));
    assertTrue(command.contains("com.ioleak.jnetcat.JNetcat"));
    assertEquals("--version", command.get(command.size() - 1));
  }

  @Test
  void nativeExecutableIsUsedWhenThereIsNoBundledRuntime(@TempDir Path home) throws IOException {
    Path exe = home.resolve("jnetcat.exe");
    Files.writeString(exe, "");

    List<String> command =
        CliLauncher.resolve(home, home.resolve("missing"), "", List.of("--version"));
    assertEquals(List.of(exe.toString(), "--version"), command);
  }

  @Test
  void fallsBackToTheJvmRunningTheUi(@TempDir Path home, @TempDir Path javaHome)
      throws IOException {
    Path java = javaHome.resolve("bin").resolve("java.exe");
    Files.createDirectories(java.getParent());
    Files.writeString(java, "");

    List<String> command =
        CliLauncher.resolve(null, javaHome, "lib/a.jar:lib/b.jar", List.of("-l", "8080"));
    assertEquals(java.toString(), command.get(0));
    assertTrue(command.contains("-cp"));
    assertTrue(command.contains("lib/a.jar:lib/b.jar"));
    assertTrue(command.contains("com.ioleak.jnetcat.JNetcat"));
  }
}
