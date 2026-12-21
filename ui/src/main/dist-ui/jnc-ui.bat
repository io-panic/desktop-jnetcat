@ECHO OFF
SETLOCAL
SET "DIR=%~dp0"

REM With arguments (--version, --help, --self-test, --cli ...) keep the console and the exit code.
IF NOT "%~1"=="" GOTO console

REM Double-click / no arguments: start the GUI without a console window (javaw, detached).
IF EXIST "%DIR%jre\bin\javaw.exe" (
  START "" "%DIR%jre\bin\javaw.exe" --add-modules javafx.controls -cp "%DIR%lib\*" com.ioleak.jnetcat.ui.JNetcatUi
) ELSE (
  START "" javaw --module-path "%DIR%lib\javafx" --add-modules javafx.controls -cp "%DIR%lib\*" com.ioleak.jnetcat.ui.JNetcatUi
)
EXIT /B 0

:console
IF EXIST "%DIR%jre\bin\java.exe" (
  "%DIR%jre\bin\java.exe" --add-modules javafx.controls -cp "%DIR%lib\*" com.ioleak.jnetcat.ui.JNetcatUi %*
) ELSE (
  java --module-path "%DIR%lib\javafx" --add-modules javafx.controls -cp "%DIR%lib\*" com.ioleak.jnetcat.ui.JNetcatUi %*
)
EXIT /B %ERRORLEVEL%
