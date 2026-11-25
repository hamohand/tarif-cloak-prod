@echo off
title TCI - Sauvegarde locale
setlocal enabledelayedexpansion

echo.
echo ====================================================
echo          TCI (Intradia) - Sauvegarde manuelle
echo ====================================================
echo.

if exist "%~dp0docker-compose.local.yml" (
    set "TCI_DIR=%~dp0"
    if "!TCI_DIR:~-1!"=="\" set "TCI_DIR=!TCI_DIR:~0,-1!"
) else (
    set "TCI_DIR=%USERPROFILE%\TCI-Local"
)
if not exist "%TCI_DIR%\docker-compose.local.yml" (
    echo    ERREUR : installation introuvable dans "%TCI_DIR%".
    echo    Lancez d'abord Installer-TCI.bat.
    pause
    exit /b 1
)

set "LINUX_DIR="
for /f "delims=" %%p in ('wsl -d Ubuntu -e wslpath -a "%TCI_DIR%" 2^>nul') do set "LINUX_DIR=%%p"
if not defined LINUX_DIR (
    echo    ERREUR : WSL Ubuntu ne repond pas.
    echo    Demarrez TCI (raccourci "Demarrer-TCI" sur le Bureau) puis reessayez.
    pause
    exit /b 1
)

set "POSTGRES_USER=postgres"
set "POSTGRES_DB=tci_db"
set "PROJECT_NAME=tci-local"
for /f "usebackq tokens=1,2 delims==" %%a in ("%TCI_DIR%\.env.local") do (
    if /i "%%a"=="POSTGRES_USER" set "POSTGRES_USER=%%b"
    if /i "%%a"=="POSTGRES_DB" set "POSTGRES_DB=%%b"
    if /i "%%a"=="PROJECT_NAME" set "PROJECT_NAME=%%b"
)

set "STAMP="
for /f %%i in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd_HHmm"') do set "STAMP=%%i"
if not defined STAMP set "STAMP=manuel"
set "BACKUP_NAME=tci_backup_%STAMP%"
set "BACKUP_DIR=%TCI_DIR%\backups\%BACKUP_NAME%"

if not exist "%TCI_DIR%\backups" mkdir "%TCI_DIR%\backups"
mkdir "%BACKUP_DIR%"

echo [1/1] Sauvegarde de la base PostgreSQL...
wsl -u root -d Ubuntu -e bash -c "docker exec %PROJECT_NAME%-app-db pg_dump -U '%POSTGRES_USER%' '%POSTGRES_DB%' > '%LINUX_DIR%/backups/%BACKUP_NAME%/database.sql'"
if errorlevel 1 (
    echo    ERREUR : impossible de sauvegarder la base de donnees.
    echo    Verifiez que TCI est demarre (raccourci "Demarrer-TCI").
    pause
    exit /b 1
)

echo.
echo ====================================================
echo   Sauvegarde terminee avec succes !
echo ====================================================
echo.
echo   Emplacement : %BACKUP_DIR%\database.sql
echo.
echo   Conseil : copiez ce dossier sur une cle USB ou un disque externe.
echo.
pause
