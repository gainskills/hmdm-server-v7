@echo off
rem Deploys a plugin built as a WAR to the local Tomcat.
rem
rem Usage: deploy-plugin.bat pluginid [/f]
rem   /f   overwrite the existing Tomcat context file

setlocal
cd /d "%~dp0.."

set "PLUGIN_ID="
set "FORCE="

:parse_args
if "%~1"=="" goto args_done
if /i "%~1"=="/f" (
    set "FORCE=1"
    shift
    goto parse_args
)
set "ARG=%~1"
if "%ARG:~0,1%"=="/" goto usage
if defined PLUGIN_ID goto usage
set "PLUGIN_ID=%ARG%"
shift
goto parse_args

:args_done
if not defined PLUGIN_ID goto usage

if not defined CATALINA_HOME (
    echo ERROR: CATALINA_HOME is not set. 1>&2
    exit /b 1
)

set "POM=plugins\%PLUGIN_ID%\pom.xml"
set "CONTEXT_SRC=plugins\%PLUGIN_ID%\target\context.xml"
set "CONTEXT_DIR=%CATALINA_HOME%\conf\Catalina\localhost"
set "CONTEXT_DST=%CONTEXT_DIR%\plugins#%PLUGIN_ID%.xml"
set "WAR_DST=%CATALINA_HOME%\webapps\plugins#%PLUGIN_ID%.war"

rem Check all source files first, so a failure never leaves a partial deployment
if not exist "%POM%" (
    echo ERROR: "%POM%" is not found. 1>&2
    exit /b 1
)
if not exist "%CONTEXT_SRC%" (
    echo ERROR: "%CONTEXT_SRC%" is not found. Build the plugin first. 1>&2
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

if not exist "%CONTEXT_DST%" goto copy_context
if defined FORCE goto copy_context
echo Context file already exists, skipping. Use /f to overwrite it.
goto copy_war

:copy_context
echo Deploying "%CONTEXT_DST%"
if not exist "%CONTEXT_DIR%\" mkdir "%CONTEXT_DIR%"
copy /Y "%CONTEXT_SRC%" "%CONTEXT_DST%" >nul
if errorlevel 1 (
    echo ERROR: Failed to copy the context file. 1>&2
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
echo Usage: %~nx0 pluginid [/f] 1>&2
echo   /f   overwrite the existing Tomcat context file 1>&2
exit /b 1
