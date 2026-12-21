package com.ioleak.jnetcat.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import javafx.application.Application;
import org.junit.jupiter.api.Test;

class JNetcatUiTest {

  @Test
  void launcherClassIsNotAJavaFxApplication() {
    // Otherwise the JDK routes main() through LauncherHelper$FXHelper and starts the toolkit
    // before main, breaking --version/--self-test/--cli on headless machines.
    assertFalse(Application.class.isAssignableFrom(JNetcatUi.class));
  }

  @Test
  void selfTestRunsHeadless() {
    assertEquals(0, JNetcatUi.selfTest());
  }
}
