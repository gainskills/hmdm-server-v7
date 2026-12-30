@echo off
setlocal EnableExtensions
cd /d "%~dp0.." || exit /b 1

if not defined CATALINA_HOME (
    >&2 echo Set CATALINA_HOME to your local development Tomcat installation.
    exit /b 1
)
if not defined CATALINA_BASE set "CATALINA_BASE=%CATALINA_HOME%"
if not exist "%CATALINA_HOME%\bin\catalina.bat" (
    >&2 echo CATALINA_HOME does not point to a Tomcat installation.
    exit /b 1
)
if not exist "%CATALINA_BASE%\conf\server.xml" (
    >&2 echo CATALINA_BASE does not point to a configured Tomcat instance.
    exit /b 1
)
if not exist "server\target\launcher.war" (
    >&2 echo Build the project with Maven before deploying.
    exit /b 1
)
if not exist "target\shared-libs\*.jar" (
    >&2 echo No shared libraries found. Build the project with Maven before deploying.
    exit /b 1
)
set "context_dir=%CATALINA_BASE%\conf\Catalina\localhost"
if not exist "%context_dir%\ROOT.xml" (
    if not exist "server\target\context.xml" (
        >&2 echo No generated context found. Build the project with Maven before deploying.
        exit /b 1
    )
    if not exist "%context_dir%\." (
        mkdir "%context_dir%" || exit /b 1
    )
    copy /Y "server\target\context.xml" "%context_dir%\ROOT.xml" || exit /b 1
)
robocopy "target\shared-libs" "%CATALINA_BASE%\lib" *.jar /XC /XN /XO
if errorlevel 8 exit /b 1
if not exist "%CATALINA_BASE%\webapps\." (
    mkdir "%CATALINA_BASE%\webapps" || exit /b 1
)
copy /Y "server\target\launcher.war" "%CATALINA_BASE%\webapps\ROOT.war" || exit /b 1
exit /b 0
