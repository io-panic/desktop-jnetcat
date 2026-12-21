package com.ioleak.jnetcat.ui;

import com.ioleak.jnetcat.JNetcat;
import com.ioleak.jnetcat.ui.model.CliValidator;
import com.ioleak.jnetcat.ui.model.CommandBuilder;
import com.ioleak.jnetcat.ui.model.CommandRenderer;
import com.ioleak.jnetcat.ui.model.FormValues;
import com.ioleak.jnetcat.ui.model.Workflow;
import java.util.Arrays;
import java.util.List;
import javafx.application.Application;

/** JavaFX front-end for JNetcat. Builds and runs the equivalent {@code jnc} command line. */
public final class JNetcatUi {

  /**
   * Internal flag used by the UI when it runs the CLI through a {@code jpackage} app-image launcher
   * (the app-image runtime has no {@code java} executable of its own).
   */
  public static final String CLI_FLAG = "--cli";

  public static void main(String[] args) {
    for (int index = 0; index < args.length; index++) {
      String arg = args[index];
      if ("--version".equals(arg)) {
        System.out.println("jnetcat-ui " + JNetcat.version());
        System.exit(0);
        return;
      }
      if ("--help".equals(arg) || "-h".equals(arg)) {
        System.out.println(help());
        System.exit(0);
        return;
      }
      if ("--self-test".equals(arg)) {
        System.exit(selfTest());
        return;
      }
      if (CLI_FLAG.equals(arg)) {
        String[] cliArgs = Arrays.copyOfRange(args, index + 1, args.length);
        System.exit(JNetcat.run(cliArgs, System.out, System.err, System.in));
        return;
      }
    }
    Application.launch(UiApplication.class, args);
  }

  public static String help() {
    return "JNetcat UI "
        + JNetcat.version()
        + """
         - JavaFX front-end for JNetcat

        Usage: jnc-ui [--version | --help | --self-test | --cli <jnc args>]

        The window builds a jnc command line from a form. The status bar always shows the exact
        command that the Start button runs, so it can be copied and pasted into a terminal.
        Validation is delegated to the CLI: a command is accepted here if and only if jnc accepts it.
        --cli is the internal entry point used by jpackage app-image launchers to run the CLI.
        """;
  }

  /**
   * Headless check used by the build: JavaFX modules resolve and the model builds a valid command.
   */
  static int selfTest() {
    try {
      ClassLoader loader = JNetcatUi.class.getClassLoader();
      // Load without initializing: JavaFX control classes need a running toolkit in their
      // static initializer, which this headless test never starts.
      Class.forName("javafx.application.Application", false, loader);
      Class.forName("javafx.scene.control.ComboBox", false, loader);

      FormValues values = new FormValues();
      values.set("listen.port", "8080");
      List<String> args = CommandBuilder.build(Workflow.LISTEN, values);
      CliValidator.Result result = CliValidator.validate(args);
      if (!result.valid()) {
        throw new IllegalStateException("validation failed: " + result.message());
      }
      String rendered = CommandRenderer.render(args);
      if (!rendered.startsWith("jnc -l ")) {
        throw new IllegalStateException("unexpected command line: " + rendered);
      }
      System.out.println("ui self-test: ok (" + rendered + ")");
      return 0;
    } catch (ClassNotFoundException | RuntimeException ex) {
      System.err.println("ui self-test failed: " + ex);
      return 1;
    }
  }
}
