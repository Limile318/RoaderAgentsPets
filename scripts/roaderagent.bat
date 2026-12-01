@echo off
setlocal
set "DIR=%~dp0"
set "JAVA="
if defined JAVA_HOME (
  if exist "%JAVA_HOME%\lib\security\default.policy" (
    if exist "%JAVA_HOME%\bin\javaw.exe" set "JAVA=%JAVA_HOME%\bin\javaw.exe"
    if not defined JAVA if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
  )
)
if not defined JAVA if exist "%LOCALAPPDATA%\RoaderAgent\jre21\bin\javaw.exe" set "JAVA=%LOCALAPPDATA%\RoaderAgent\jre21\bin\javaw.exe"
if not defined JAVA for /f "delims=" %%I in ('where javaw.exe 2^>nul') do if not defined JAVA set "JAVA=%%I"
if not defined JAVA for /f "delims=" %%I in ('where java.exe 2^>nul') do if not defined JAVA set "JAVA=%%I"
if not defined JAVA (
  echo RoaderAgent: no usable Java 21 runtime found.
  echo Install JDK 21 and set JAVA_HOME, or add javaw.exe/java.exe to PATH.
  pause
  exit /b 1
)
start "" "%JAVA%" -jar "%DIR%roaderagent-desktop-all.jar" --renderer-jar "%DIR%roaderagent-pet-renderer-all.jar" --hook-bridge-jar "%DIR%roaderagent-hook-bridge-all.jar"
endlocal
