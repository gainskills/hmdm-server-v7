@echo off
rem Deploys a plugin built as a WAR to the local Tomcat.
rem
rem Usage: deploy-plugin.bat pluginid
setlocal
cd /d "%~dp0.." || exit /b 1
if "%~1"=="" goto usage
if not "%~2"=="" goto usage
set "PLUGIN_ID=%~1"

if not defined CATALINA_HOME (
    echo ERROR: CATALINA_HOME is not set. 1>&2
    exit /b 1
)

set "POM=plugins\%PLUGIN_ID%\pom.xml"
if not defined CATALINA_BASE set "CATALINA_BASE=%CATALINA_HOME%"
set "WAR_DST=%CATALINA_BASE%\webapps\plugins#%PLUGIN_ID%.war"

rem Check all source files first, so a failure never leaves a partial deployment
if not exist "%POM%" (
    echo ERROR: "%POM%" is not found. 1>&2
    exit /b 1
)
rem Get the project version; if it is omitted, Maven inherits it from the parent
set "VERSION="
for /f "usebackq delims=" %%V in (`powershell -NoProfile -Command "$p = ([xml](Get-Content -Raw -LiteralPath $env:POM)).project; if ($p.version) { $p.version } else { $p.parent.version }"`) do set "VERSION=%%V"
if not defined VERSION (
    echo ERROR: Failed to get the plugin version from "%POM%". 1>&2
    exit /b 1
)

set "WAR_SRC=plugins\%PLUGIN_ID%\target\%PLUGIN_ID%-%VERSION%.war"
if not exist "%WAR_SRC%" (
    echo ERROR: "%WAR_SRC%" is not found. Build the plugin first. 1>&2
    exit /b 1
)

:copy_war
echo Deploying "%WAR_DST%"
copy /Y "%WAR_SRC%" "%WAR_DST%" >nul
if errorlevel 1 (
    echo ERROR: Failed to copy the WAR file. 1>&2
    exit /b 1
)

echo Plugin %PLUGIN_ID% %VERSION% is deployed.
exit /b 0

:usage
echo Usage: %~nx0 pluginid 1>&2
exit /b 1
