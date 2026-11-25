@echo off
title TCI - Restauration d'une sauvegarde
setlocal enabledelayedexpansion

echo.
echo ====================================================
echo       TCI (Intradia) - Restauration sauvegarde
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
    pause
    exit /b 1
)

set "LINUX_DIR="
for /f "delims=" %%p in ('wsl -d Ubuntu -e wslpath -a "%TCI_DIR%" 2^>nul') do set "LINUX_DIR=%%p"
if not defined LINUX_DIR (
    echo    ERREUR : WSL Ubuntu ne repond pas. Demarrez TCI puis reessayez.
    pause
    exit /b 1
)

echo Sauvegardes disponibles dans backups :
echo.
set "COUNT=0"
for /d %%d in ("%TCI_DIR%\backups\*") do (
    if exist "%%d\database.sql" (
        set /a COUNT+=1
        echo    %%~nxd
    )
)
if "%COUNT%"=="0" (
    echo    Aucune sauvegarde trouvee dans "%TCI_DIR%\backups".
    pause
    exit /b 1
)

echo.
set "CHOIX="
set /p CHOIX="Nom exact du dossier a restaurer : "
set "SRC=%TCI_DIR%\backups\%CHOIX%"
if not exist "%SRC%\database.sql" (
    echo    ERREUR : "%SRC%\database.sql" introuvable.
    pause
    exit /b 1
)

echo.
echo   ATTENTION : la base actuelle sera REMPLACEE par cette sauvegarde.
set "CONFIRM="
set /p CONFIRM="Confirmez-vous ? (O/N) : "
if /i not "%CONFIRM%"=="O" (
    echo    Restauration annulee.
    pause
    exit /b 0
)

set "POSTGRES_USER=postgres"
set "POSTGRES_DB=tci_db"
set "PROJECT_NAME=tci-local"
for /f "usebackq tokens=1,2 delims==" %%a in ("%TCI_DIR%\.env.local") do (
    if /i "%%a"=="POSTGRES_USER" set "POSTGRES_USER=%%b"
    if /i "%%a"=="POSTGRES_DB" set "POSTGRES_DB=%%b"
    if /i "%%a"=="PROJECT_NAME" set "PROJECT_NAME=%%b"
)

echo.
echo [1/4] Arret du backend et du service IA...
wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local stop backend search-service"

echo [2/4] Verification de la base PostgreSQL...
wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local up -d app-db"
if errorlevel 1 (
    echo    ERREUR : impossible de demarrer app-db.
    pause
    exit /b 1
)

echo [3/4] Restauration de la base de donnees...
wsl -u root -d Ubuntu -e bash -c "docker exec -i %PROJECT_NAME%-app-db psql -U '%POSTGRES_USER%' -d postgres -c 'DROP DATABASE IF EXISTS %POSTGRES_DB% WITH (FORCE);'"
if errorlevel 1 goto :erreur_restauration
wsl -u root -d Ubuntu -e bash -c "docker exec -i %PROJECT_NAME%-app-db psql -U '%POSTGRES_USER%' -d postgres -c 'CREATE DATABASE %POSTGRES_DB%;'"
if errorlevel 1 goto :erreur_restauration
REM Le dump est reinjecte par pipe cote WSL sans redirection Windows
wsl -u root -d Ubuntu -e bash -c "cat '%LINUX_DIR%/backups/%CHOIX%/database.sql' | docker exec -i %PROJECT_NAME%-app-db psql -U '%POSTGRES_USER%' -d '%POSTGRES_DB%'"
if errorlevel 1 goto :erreur_restauration
echo    Base restauree.

echo.
echo [4/4] Redemarrage de TCI...
wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local up -d"

echo.
echo ====================================================
echo   Restauration terminee !
echo   TCI a redemarre, rechargez votre navigateur.
echo ====================================================
echo.
pause
exit /b 0

:erreur_restauration
echo    ERREUR : la restauration de la base a echoue.
echo    Redemarrage des services TCI...
wsl -u root -d Ubuntu -e bash -c "cd '%LINUX_DIR%' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '%PROJECT_NAME%' -f docker-compose.local.yml --env-file .env.local up -d"
pause
exit /b 1
