@echo off
title TCI - Desinstallation
setlocal enabledelayedexpansion

echo.
echo ====================================================
echo          TCI (Intradia) - Desinstallation
echo ====================================================
echo.
echo   ATTENTION : ceci DESINSTALLE TCI Edition Locale.
echo   Pour simplement arreter TCI, fermez cette fenetre et
echo   utilisez le raccourci "Arreter-TCI" sur le Bureau.
echo.

if exist "%~dp0docker-compose.local.yml" (
    set "TCI_DIR=%~dp0"
    if "!TCI_DIR:~-1!"=="\" set "TCI_DIR=!TCI_DIR:~0,-1!"
) else (
    set "TCI_DIR=%USERPROFILE%\TCI-Local"
)
if not exist "%TCI_DIR%\docker-compose.local.yml" (
    echo    Aucune installation trouvee dans "%TCI_DIR%". Rien a faire.
    pause
    exit /b 0
)

set "LINUX_DIR="
for /f "delims=" %%p in ('wsl -d Ubuntu -e wslpath -a "%TCI_DIR%" 2^>nul') do set "LINUX_DIR=%%p"
if not defined LINUX_DIR (
    echo    ERREUR : WSL Ubuntu ne repond pas. Impossible d'arreter les services.
    pause
    exit /b 1
)

set "CONFIRM="
set /p CONFIRM="Confirmez-vous la desinstallation ? (O/N) : "
if /i not "%CONFIRM%"=="O" (
    echo.
    echo    Desinstallation annulee. Rien n'a ete modifie.
    pause
    exit /b 0
)

set "KEEP_DATA="
echo.
set /p KEEP_DATA="Voulez-vous CONSERVER vos donnees (base, comptes, licence) ? (O/N) : "
echo.

set "PROJECT_NAME=tci-local"
if exist "%TCI_DIR%\.env.local" (
    for /f "usebackq tokens=1,2 delims==" %%a in ("%TCI_DIR%\.env.local") do (
        if /i "%%a"=="PROJECT_NAME" set "PROJECT_NAME=%%b"
    )
)

echo Arret du demarrage automatique...
set "AUTOSTART=%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup\TCI-Demarrage.vbs"
if exist "%AUTOSTART%" (
    del /q "%AUTOSTART%"
    echo    Demarrage automatique retire.
)
if exist "%TCI_DIR%\tci-service.ps1" powershell -NoProfile -ExecutionPolicy Bypass -File "%TCI_DIR%\tci-service.ps1" -Action stop

echo Arret des services...
wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local down"
if errorlevel 1 (
    echo    AVERTISSEMENT : l'arret des conteneurs a echoue (deja arretes ?).
) else (
    echo    Services arretes.
)

if /i "%KEEP_DATA%"=="N" (
    echo.
    echo Suppression des donnees et volumes...
    wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local down -v"
    if exist "%TCI_DIR%\backups" rmdir /s /q "%TCI_DIR%\backups"
    echo    Donnees supprimees.
) else (
    echo.
    echo    Vos donnees et sauvegardes sont conservees dans "%TCI_DIR%".
)

echo.
echo ====================================================
echo   TCI a ete desinstalle.
echo   Pour reinstaller, relancez Installer-TCI.bat
echo ====================================================
echo.
pause
