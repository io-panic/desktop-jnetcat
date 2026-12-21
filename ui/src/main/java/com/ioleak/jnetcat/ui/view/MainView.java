package com.ioleak.jnetcat.ui.view;

import com.ioleak.jnetcat.JNetcat;
import com.ioleak.jnetcat.ui.model.CliLauncher;
import com.ioleak.jnetcat.ui.model.CliProcess;
import com.ioleak.jnetcat.ui.model.CliValidator;
import com.ioleak.jnetcat.ui.model.CommandBuilder;
import com.ioleak.jnetcat.ui.model.CommandRenderer;
import com.ioleak.jnetcat.ui.model.FormValues;
import com.ioleak.jnetcat.ui.model.Workflow;
import java.io.IOException;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Main window: workflow selector, generated form, console and the status bar showing the exact
 * command line that the Start button runs.
 */
public final class MainView {

  private final FormValues values = new FormValues();
  private final CliProcess session = new CliProcess();
  private final ComboBox<Workflow> workflowBox = new ComboBox<>();
  private final Label workflowDescription = new Label();
  private final FormView form;
  private final TextArea console = new TextArea();
  private final TextField stdinField = new TextField();
  private final Button sendButton = new Button("Send");
  private final Button eofButton = new Button("EOF");
  private final TextField commandField = new TextField();
  private final Button copyCommandButton = new Button("Copy command");
  private final Button startButton = new Button("Start");
  private final Button stopButton = new Button("Stop");
  private final Label validationLabel = new Label();
  private final Label exitLabel = new Label();
  private final PauseTransition debounce = new PauseTransition(Duration.millis(120));
  private List<String> currentArgs = List.of();
  private boolean commandValid;

  public MainView() {
    form = new FormView(values, this::scheduleRefresh);
    debounce.setOnFinished(event -> refresh());
    buildControls();
    workflowBox.getSelectionModel().select(Workflow.CLIENT);
    onWorkflowChanged();
  }

  public void show(Stage stage) {
    Scene scene = new Scene(buildRoot(), 1180, 780);
    var style = getClass().getResource("/com/ioleak/jnetcat/ui/style.css");
    if (style != null) {
      scene.getStylesheets().add(style.toExternalForm());
    }
    stage.setTitle("JNetcat UI " + JNetcat.version());
    stage.setMinWidth(900);
    stage.setMinHeight(600);
    stage.setScene(scene);
    stage.show();
    refresh();
  }

  private void buildControls() {
    workflowBox.getItems().setAll(Workflow.values());
    workflowBox.setPrefWidth(240);
    workflowDescription.setWrapText(true);
    workflowDescription.getStyleClass().add("workflow-description");
    workflowBox.setOnAction(event -> onWorkflowChanged());

    console.setEditable(false);
    console.setWrapText(false);
    console.getStyleClass().add("console-area");
    console.appendText(
        "JNetcat UI "
            + JNetcat.version()
            + "\nThe command shown in the status bar is exactly the command that runs.\n\n");

    stdinField.setPromptText("Text to send on stdin (a newline is appended)");
    stdinField.setOnAction(event -> sendStdin());

    commandField.setEditable(false);
    commandField.getStyleClass().add("command-field");
    copyCommandButton.setOnAction(event -> copyCommand());
    startButton.setOnAction(event -> startSession());
    stopButton.setOnAction(event -> stopSession());
    startButton.setDefaultButton(false);
    stopButton.setDisable(true);
    sendButton.setOnAction(event -> sendStdin());
    eofButton.setOnAction(event -> sendEof());
    sendButton.setDisable(true);
    eofButton.setDisable(true);
    validationLabel.getStyleClass().add("error");
    exitLabel.getStyleClass().add("exit-label");
  }

  private Parent buildRoot() {
    BorderPane root = new BorderPane();
    root.setTop(header());
    SplitPane split = new SplitPane(formPane(), consolePane());
    split.setDividerPositions(0.46);
    root.setCenter(split);
    root.setBottom(statusBar());
    return root;
  }

  private Node header() {
    HBox row = new HBox(10, new Label("Workflow:"), workflowBox);
    row.setAlignment(Pos.CENTER_LEFT);
    VBox box = new VBox(6, row, workflowDescription);
    box.setPadding(new Insets(12, 12, 4, 12));
    return box;
  }

  private Node formPane() {
    ScrollPane scroll = new ScrollPane(form.node());
    scroll.setFitToWidth(true);
    scroll.setFitToHeight(true);
    return scroll;
  }

  private Node consolePane() {
    Button clear = new Button("Clear");
    clear.setOnAction(event -> console.clear());
    Button copy = new Button("Copy console");
    copy.setOnAction(event -> copyConsole());
    HBox toolbar = new HBox(8, new Label("Console"), spacer(), clear, copy);
    toolbar.setAlignment(Pos.CENTER_LEFT);
    HBox stdinRow = new HBox(8, new Label("Stdin:"), stdinField, sendButton, eofButton);
    stdinRow.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(stdinField, Priority.ALWAYS);
    VBox box = new VBox(8, toolbar, console, stdinRow);
    box.setPadding(new Insets(12));
    VBox.setVgrow(console, Priority.ALWAYS);
    return box;
  }

  private Node statusBar() {
    HBox commandRow =
        new HBox(8, new Label("Command"), commandField, copyCommandButton, startButton, stopButton);
    commandRow.setAlignment(Pos.CENTER_LEFT);
    HBox.setHgrow(commandField, Priority.ALWAYS);
    HBox messageRow = new HBox(12, validationLabel, spacer(), exitLabel);
    messageRow.setAlignment(Pos.CENTER_LEFT);
    VBox bar = new VBox(6, commandRow, messageRow);
    bar.setPadding(new Insets(10));
    bar.getStyleClass().add("status-bar");
    return bar;
  }

  private static Node spacer() {
    Region region = new Region();
    HBox.setHgrow(region, Priority.ALWAYS);
    return region;
  }

  private void scheduleRefresh() {
    debounce.playFromStart();
  }

  private void onWorkflowChanged() {
    Workflow workflow = workflowBox.getValue();
    if (workflow == null) {
      return;
    }
    workflowDescription.setText(workflow.description());
    form.show(workflow);
    refresh();
  }

  /** Rebuilds the command line, validates it with the CLI and updates the status bar. */
  private void refresh() {
    Workflow workflow = workflowBox.getValue();
    if (workflow == null) {
      return;
    }
    currentArgs = CommandBuilder.build(workflow, values);
    commandField.setText(CommandRenderer.render(currentArgs));
    CliValidator.Result result = CliValidator.validate(currentArgs);
    commandValid = result.valid();
    if (commandValid) {
      setValidation(true, "Command is valid");
    } else {
      setValidation(false, "Invalid: " + result.message());
    }
    updateButtons();
  }

  private void setValidation(boolean ok, String message) {
    validationLabel.setText(message);
    validationLabel.getStyleClass().removeAll("ok", "error");
    validationLabel.getStyleClass().add(ok ? "ok" : "error");
    if (ok) {
      validationLabel.setTooltip(null);
    } else {
      Tooltip tooltip = new Tooltip(message);
      tooltip.setWrapText(true);
      tooltip.setMaxWidth(520);
      validationLabel.setTooltip(tooltip);
      commandField.setTooltip(tooltip);
    }
    if (ok) {
      commandField.setTooltip(null);
    }
  }

  private void updateButtons() {
    boolean running = session.isRunning();
    startButton.setDisable(!commandValid || running);
    stopButton.setDisable(!running);
    sendButton.setDisable(!running);
    eofButton.setDisable(!running);
    stdinField.setDisable(!running);
    commandField.setDisable(false);
  }

  private void startSession() {
    if (!commandValid || session.isRunning()) {
      return;
    }
    List<String> args = List.copyOf(currentArgs);
    console.appendText("$ " + commandField.getText() + "\n");
    exitLabel.setText("Running...");
    try {
      session.start(
          CliLauncher.resolve(args),
          new CliProcess.Listener() {
            @Override
            public void onOutput(String text) {
              Platform.runLater(() -> appendOutput(text));
            }

            @Override
            public void onExit(int exitCode) {
              Platform.runLater(() -> onSessionExit(exitCode));
            }
          });
    } catch (IOException ex) {
      console.appendText("error: cannot start the command (" + ex.getMessage() + ")\n");
      exitLabel.setText("");
      return;
    }
    updateButtons();
  }

  private void stopSession() {
    if (!session.isRunning()) {
      return;
    }
    exitLabel.setText("Stopping...");
    session.stop();
  }

  private void appendOutput(String text) {
    console.appendText(text);
    console.positionCaret(console.getLength());
  }

  private void onSessionExit(int exitCode) {
    console.appendText("\n[exit code " + exitCode + "]\n");
    console.positionCaret(console.getLength());
    exitLabel.setText("Exited with code " + exitCode);
    updateButtons();
  }

  private void sendStdin() {
    if (!session.isRunning()) {
      return;
    }
    try {
      session.write(stdinField.getText() + "\n");
      stdinField.clear();
    } catch (IOException ex) {
      console.appendText("error: cannot write to stdin (" + ex.getMessage() + ")\n");
    }
  }

  private void sendEof() {
    if (!session.isRunning()) {
      return;
    }
    session.closeStdin();
    console.appendText("\n[stdin closed]\n");
  }

  private void copyCommand() {
    copyToClipboard(commandField.getText());
  }

  private void copyConsole() {
    copyToClipboard(console.getText());
  }

  private void copyToClipboard(String text) {
    ClipboardContent content = new ClipboardContent();
    content.putString(text);
    Clipboard.getSystemClipboard().setContent(content);
  }
}
