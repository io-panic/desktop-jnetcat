@ECHO OFF
SETLOCAL
SET "DIR=%~dp0"
"%DIR%jre\bin\java.exe" -jar "%DIR%lib\jnetcat.jar" %*
EXIT /B %ERRORLEVEL%
