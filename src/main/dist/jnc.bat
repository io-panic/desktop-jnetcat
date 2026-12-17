@ECHO OFF
SETLOCAL
SET "DIR=%~dp0"
java -jar "%DIR%lib\jnetcat.jar" %*
EXIT /B %ERRORLEVEL%
