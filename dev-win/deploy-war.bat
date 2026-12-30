@echo off
setlocal
cd /d "%~dp0.." || exit /b 1
if not defined CATALINA_HOME exit /b 1
if not defined CATALINA_BASE set "CATALINA_BASE=%CATALINA_HOME%"

set "SRC=server\target\launcher.war"
set "DST=%CATALINA_BASE%\webapps\ROOT.war"

if not exist "%SRC%" exit /b 1

if exist "%DST%" (
    fc /b "%SRC%" "%DST%" >nul 2>&1
    if not errorlevel 1 (
        echo WAR is unchanged. Skipping deployment.
        exit /b 0
    )
)

echo Deploying WAR...
copy /Y "%SRC%" "%DST%" >nul
if errorlevel 1 exit /b 1

exit /b 0