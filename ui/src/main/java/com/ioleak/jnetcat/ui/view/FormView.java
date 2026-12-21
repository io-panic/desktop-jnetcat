package com.ioleak.jnetcat.ui.view;

import com.ioleak.jnetcat.ui.model.Choice;
import com.ioleak.jnetcat.ui.model.FormValues;
import com.ioleak.jnetcat.ui.model.OptionCatalog;
import com.ioleak.jnetcat.ui.model.OptionSpec;
import com.ioleak.jnetcat.ui.model.OptionType;
import com.ioleak.jnetcat.ui.model.PositionalSpec;
import com.ioleak.jnetcat.ui.model.Section;
import com.ioleak.jnetcat.ui.model.Workflow;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Form generated from {@link OptionCatalog} for the selected workflow. Controls write directly to
 * the shared {@link FormValues} so common fields keep their value when switching workflows.
 */
public final class FormView {

  private static final double LABEL_WIDTH = 230;

  private final FormValues values;
  private final Runnable onChange;
  private final VBox root = new VBox(12);

  public FormView(FormValues values, Runnable onChange) {
    this.values = values;
    this.onChange = onChange;
    root.setPadding(new Insets(12));
  }

  public Node node() {
    return root;
  }

  /** Rebuilds the form for the given workflow from the current shared values. */
  public void show(Workflow workflow) {
    root.getChildren().clear();

    Map<Section, VBox> essential = new EnumMap<>(Section.class);
    Map<Section, VBox> advanced = new EnumMap<>(Section.class);

    List<PositionalSpec> positionals = OptionCatalog.positionals(workflow);
    if (!positionals.isEmpty()) {
      VBox targetSection = essential.computeIfAbsent(Section.TARGET, s -> new VBox(8));
      for (PositionalSpec positional : positionals) {
        Node control = createPositionalControl(positional);
        targetSection.getChildren().add(row(positional.label(), control, positional.help()));
      }
    }

    for (OptionSpec spec : OptionCatalog.forWorkflow(workflow)) {
      Map<Section, VBox> destination = spec.advanced() ? advanced : essential;
      VBox section = destination.computeIfAbsent(spec.section(), s -> new VBox(8));
      Node control = createOptionControl(spec);
      section
          .getChildren()
          .add(
              spec.type() == OptionType.TOGGLE ? control : row(spec.label(), control, spec.help()));
    }

    for (Section section : Section.values()) {
      VBox content = essential.get(section);
      if (content != null) {
        root.getChildren().add(sectionBox(section, content));
      }
    }

    if (!advanced.isEmpty()) {
      VBox advancedContent = new VBox(12);
      for (Section section : Section.values()) {
        VBox content = advanced.get(section);
        if (content != null) {
          TitledPane pane = new TitledPane(section.title(), content);
          pane.setExpanded(false);
          advancedContent.getChildren().add(pane);
        }
      }
      TitledPane advancedPane = new TitledPane("Advanced options", advancedContent);
      advancedPane.setExpanded(false);
      root.getChildren().add(advancedPane);
    }
  }

  private VBox sectionBox(Section section, VBox content) {
    Label title = new Label(section.title());
    title.setStyle("-fx-font-weight: bold; -fx-text-fill: #2c5b8a;");
    VBox box = new VBox(8, title, content);
    box.setPadding(new Insets(8, 0, 0, 0));
    return box;
  }

  private Node row(String labelText, Node control, String help) {
    Label label = new Label(labelText);
    label.setMinWidth(LABEL_WIDTH);
    label.setPrefWidth(LABEL_WIDTH);
    label.setWrapText(true);
    Tooltip tip = tooltip(help);
    if (tip != null) {
      label.setTooltip(tip);
    }
    if (control instanceof Region region) {
      region.setMaxWidth(Double.MAX_VALUE);
      HBox.setHgrow(region, Priority.ALWAYS);
    }
    HBox row = new HBox(10, label, control);
    row.setAlignment(Pos.TOP_LEFT);
    return row;
  }

  private Node createOptionControl(OptionSpec spec) {
    String id = spec.id();
    return switch (spec.type()) {
      case TOGGLE -> toggleControl(spec);
      case TEXT, NUMBER -> textControl(id, spec.placeholder(), spec.help());
      case FILE -> pathControl(id, false, spec.help());
      case DIR -> pathControl(id, true, spec.help());
      case CHOICE, FLAG_CHOICE -> choiceControl(id, withDefault(spec.choices()), spec.help());
      case LINES -> linesControl(id, spec.help(), spec.placeholder());
      case COUNT -> countControl(id, spec.help());
    };
  }

  private Node createPositionalControl(PositionalSpec spec) {
    return switch (spec.type()) {
      case CHOICE -> choiceControl(spec.id(), spec.choices(), spec.help());
      case LINES -> linesControl(spec.id(), spec.help(), spec.placeholder());
      default -> textControl(spec.id(), spec.placeholder(), spec.help());
    };
  }

  private Node toggleControl(OptionSpec spec) {
    CheckBox box = new CheckBox(spec.label());
    box.setSelected(values.isChecked(spec.id()));
    Tooltip tip = tooltip(spec.help());
    if (tip != null) {
      box.setTooltip(tip);
    }
    box.selectedProperty()
        .addListener(
            (observable, oldValue, newValue) -> {
              values.setChecked(spec.id(), Boolean.TRUE.equals(newValue));
              onChange.run();
            });
    return box;
  }

  private TextField textControl(String id, String placeholder, String help) {
    TextField field = new TextField(values.get(id));
    if (placeholder != null && !placeholder.isBlank()) {
      field.setPromptText(placeholder);
    }
    Tooltip tip = tooltip(help);
    if (tip != null) {
      field.setTooltip(tip);
    }
    field
        .textProperty()
        .addListener(
            (observable, oldValue, newValue) -> {
              values.set(id, newValue);
              onChange.run();
            });
    return field;
  }

  private TextArea linesControl(String id, String help, String placeholder) {
    TextArea area = new TextArea(values.get(id));
    area.setPrefRowCount(3);
    area.setWrapText(false);
    String text = help == null ? "" : help;
    if (placeholder != null && !placeholder.isBlank()) {
      text = text + (text.isEmpty() ? "" : "\n") + "Example: " + placeholder;
    }
    Tooltip tip = tooltip(text);
    if (tip != null) {
      area.setTooltip(tip);
    }
    area.textProperty()
        .addListener(
            (observable, oldValue, newValue) -> {
              values.set(id, newValue);
              onChange.run();
            });
    return area;
  }

  private ComboBox<Choice> choiceControl(String id, List<Choice> choices, String help) {
    ComboBox<Choice> box = new ComboBox<>();
    box.getItems().setAll(choices);
    String current = values.get(id);
    Choice selected = choices.get(0);
    for (Choice choice : choices) {
      if (choice.value().equals(current)) {
        selected = choice;
        break;
      }
    }
    box.getSelectionModel().select(selected);
    Tooltip tip = tooltip(help);
    if (tip != null) {
      box.setTooltip(tip);
    }
    box.getSelectionModel()
        .selectedItemProperty()
        .addListener(
            (observable, oldValue, newValue) -> {
              values.set(id, newValue == null ? "" : newValue.value());
              onChange.run();
            });
    return box;
  }

  private Spinner<Integer> countControl(String id, String help) {
    int initial = 0;
    try {
      initial = Integer.parseInt(values.get(id));
    } catch (NumberFormatException ignored) {
      // Empty or invalid value: start at zero
    }
    Spinner<Integer> spinner = new Spinner<>(0, 5, Math.max(0, Math.min(5, initial)), 1);
    spinner.setEditable(true);
    spinner.setPrefWidth(90);
    Tooltip tip = tooltip(help);
    if (tip != null) {
      spinner.setTooltip(tip);
    }
    spinner
        .valueProperty()
        .addListener(
            (observable, oldValue, newValue) -> {
              values.set(id, newValue == null || newValue == 0 ? "" : newValue.toString());
              onChange.run();
            });
    return spinner;
  }

  private Node pathControl(String id, boolean directory, String help) {
    TextField field = textControl(id, directory ? "/path/to/dir" : "path/to/file", help);
    Button browse = new Button(directory ? "Folder..." : "File...");
    browse.setFocusTraversable(false);
    browse.setOnAction(event -> browse(field, directory));
    HBox box = new HBox(6, field, browse);
    HBox.setHgrow(field, Priority.ALWAYS);
    field.setMaxWidth(Double.MAX_VALUE);
    return box;
  }

  private void browse(TextField field, boolean directory) {
    Window owner = field.getScene() == null ? null : field.getScene().getWindow();
    File initial = initialDirectory(field.getText());
    if (directory) {
      DirectoryChooser chooser = new DirectoryChooser();
      if (initial != null) {
        chooser.setInitialDirectory(initial);
      }
      File selected = chooser.showDialog(owner);
      if (selected != null) {
        field.setText(selected.getAbsolutePath());
      }
    } else {
      FileChooser chooser = new FileChooser();
      if (initial != null) {
        chooser.setInitialDirectory(initial);
      }
      File selected = chooser.showOpenDialog(owner);
      if (selected != null) {
        field.setText(selected.getAbsolutePath());
      }
    }
  }

  private static File initialDirectory(String current) {
    if (current == null || current.isBlank()) {
      return null;
    }
    try {
      Path path = Path.of(current.trim());
      Path dir = path.toAbsolutePath().getParent();
      if (dir != null && dir.toFile().isDirectory()) {
        return dir.toFile();
      }
    } catch (RuntimeException ignored) {
      // Not a valid path yet
    }
    return null;
  }

  private static List<Choice> withDefault(List<Choice> choices) {
    List<Choice> result = new ArrayList<>();
    result.add(new Choice("", "(default)"));
    for (Choice choice : choices) {
      if (!choice.value().isEmpty()) {
        result.add(choice);
      }
    }
    return result;
  }

  private static Tooltip tooltip(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    Tooltip tooltip = new Tooltip(text);
    tooltip.setWrapText(true);
    tooltip.setMaxWidth(420);
    return tooltip;
  }
}
