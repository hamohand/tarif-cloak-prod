@echo off
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\documentation\construire_package.ps1" %*
echo.
pause
