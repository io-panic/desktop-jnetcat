package com.ioleak.jnetcat.ui;

import com.ioleak.jnetcat.ui.view.MainView;
import javafx.application.Application;
import javafx.stage.Stage;

/**
 * JavaFX application started by {@link JNetcatUi#main(String[])}. Kept separate so the launcher
 * class {@code JNetcatUi} does not extend {@link Application}: the JDK would otherwise route it
 * through {@code LauncherHelper$FXHelper}, which starts the JavaFX toolkit before {@code main} and
 * breaks the headless entry points ({@code --version}, {@code --help}, {@code --self-test}, {@code
 * --cli}) on machines without a display.
 */
public final class UiApplication extends Application {

  @Override
  public void start(Stage primaryStage) {
    new MainView().show(primaryStage);
  }
}
