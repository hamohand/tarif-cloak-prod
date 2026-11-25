@echo off
:: ============================================================
::   TCI (Intradia) - Installation locale (Docker dans WSL)
::   Double-cliquez pour lancer. Elevation Administrateur requise.
:: ============================================================

NET SESSION >nul 2>&1
if %errorLevel% == 0 (
    echo Droits administrateur confirmes.
) else (
    echo Ce script necessite les droits d'administration pour installer WSL et ouvrir le pare-feu.
    echo Relance en tant qu'administrateur...
    PowerShell -NoProfile -Command "Start-Process '%~dpnx0' -ArgumentList '\"%USERPROFILE%\"' -Verb RunAs"
    exit /b
)

echo Lancement de l'installation de TCI Edition Locale...
if "%~1"=="" (
    PowerShell -NoProfile -STA -ExecutionPolicy Bypass -File "%~dp0Installer-TCI.ps1"
) else (
    PowerShell -NoProfile -STA -ExecutionPolicy Bypass -File "%~dp0Installer-TCI.ps1" -TargetUserProfile "%~1"
)
pause
