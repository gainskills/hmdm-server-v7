@echo off
setlocal
cd /d "%~dp0.."
if not defined CATALINA_HOME exit /b 1
if not exist "%CATALINA_HOME%\conf\Catalina\localhost\ROOT.xml" (
    copy "server\target\context.xml" "%CATALINA_HOME%\conf\Catalina\localhost\ROOT.xml"
)
robocopy "target\shared-libs" "%CATALINA_HOME%\lib" /XC /XN /XO
copy /Y server\target\launcher.war "%CATALINA_HOME%\webapps\ROOT.war"
if errorlevel 1 exit /b 1

