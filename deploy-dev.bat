@echo off
call "%~dp0dev-win\deploy-all.bat" %*
exit /b %errorlevel%
