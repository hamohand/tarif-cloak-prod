# Lanceur standard TCI (Intradia - Tarif Commerce International) via Docker Compose / WSL Ubuntu
# Options : -Build, -Service <nom>, -Profile <nom>, -Stop, -Logs, -Status, -Menu, -Help
param(
    [switch]$Build,
    [string]$Service = "",
    [Alias("Profile")]
    [string[]]$ComposeProfile = @(),
    [switch]$Stop,
    [switch]$Logs,
    [switch]$Status,
    [switch]$Menu,
    [switch]$Help,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$ExtraArgs
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot

if ($ExtraArgs) {
    for ($i = 0; $i -lt $ExtraArgs.Count; $i++) {
        $arg = $ExtraArgs[$i]
        switch -Regex ($arg.ToLowerInvariant()) {
            '^(--help|-h|/\?)$' { $Help = $true }
            '^--build$'         { $Build = $true }
            '^--stop$'          { $Stop = $true }
            '^--logs$'          { $Logs = $true }
            '^--status$'        { $Status = $true }
            '^--menu$'          { $Menu = $true }
            '^--service$' {
                if ($i + 1 -lt $ExtraArgs.Count) { $Service = $ExtraArgs[++$i] }
            }
            '^--service=(.+)$' {
                $Service = $Matches[1]
            }
            '^--profile$' {
                if ($i + 1 -lt $ExtraArgs.Count) { $ComposeProfile += $ExtraArgs[++$i] }
            }
            '^--profile=(.+)$' {
                $ComposeProfile += $Matches[1]
            }
            default {
                Write-Warning "Option ignoree : $arg"
            }
        }
    }
}

function Get-ActiveBranch {
    if (Get-Command git -ErrorAction SilentlyContinue) {
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        $branch = (& git branch --show-current 2>$null)
        $ErrorActionPreference = $prevPref
        if ($LASTEXITCODE -eq 0 -and $branch) {
            return $branch.Trim()
        }
    }
    return "inconnue"
}

function Show-Help {
    $branch = Get-ActiveBranch
    Write-Host ""
    Write-Host "TCI (Intradia) - Lanceur standard (branche active : $branch)" -ForegroundColor Cyan
    Write-Host "Usage :"
    Write-Host "  .\start.bat                        Demarrer la stack Docker Compose (docker compose up -d)"
    Write-Host "  .\start.ps1 -Build                 Reconstruire les images et demarrer (--build)"
    Write-Host "  .\start.ps1 -Service backend       Cibler un service (backend, search-service, frontend...)"
    Write-Host "  .\start.ps1 -Profile keycloak      Activer un profil (keycloak, mailpit, proxy)"
    Write-Host "  .\start.ps1 -Stop                  Arreter les conteneurs (docker compose down)"
    Write-Host "  .\start.ps1 -Logs                  Suivre les logs (docker compose logs -f)"
    Write-Host "  .\start.ps1 -Status                Afficher l'etat des conteneurs (docker compose ps)"
    Write-Host "  .\start.ps1 -Menu                  Afficher le menu interactif"
    Write-Host "  .\start.ps1 -Help                  Afficher cette aide (alias : --help, -h)"
    Write-Host ""
}

function Convert-ToWslPath([string]$winPath) {
    $resolved = (Resolve-Path -LiteralPath $winPath).Path
    if ($resolved -match '^([A-Za-z]):\\(.*)$') {
        $drive = $Matches[1].ToLowerInvariant()
        $rest = $Matches[2] -replace '\\', '/'
        return "/mnt/$drive/$rest"
    }
    throw "Chemin Windows non convertible vers WSL : $winPath"
}

function Invoke-DockerCompose([string]$workDir, [string[]]$composeArgs) {
    $useNativeDocker = $false
    if (Get-Command docker -ErrorAction SilentlyContinue) {
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker info *> $null
        $dockerOk = ($LASTEXITCODE -eq 0)
        $ErrorActionPreference = $prevPref
        if ($dockerOk) {
            $useNativeDocker = $true
        }
    }

    if ($useNativeDocker) {
        Push-Location $workDir
        try {
            & docker compose @composeArgs
            exit $LASTEXITCODE
        } finally {
            Pop-Location
        }
    } else {
        $wslDir = Convert-ToWslPath $workDir
        $escapedArgs = ($composeArgs | ForEach-Object { "'" + ($_ -replace "'", "'\\''") + "'" }) -join " "
        $bashCmd = "cd '$wslDir' && (docker info >/dev/null 2>&1 || sudo service docker start) && docker compose $escapedArgs"
        Write-Host "Execution Docker via WSL Ubuntu..." -ForegroundColor Cyan
        & wsl -d Ubuntu -e bash -c $bashCmd
        exit $LASTEXITCODE
    }
}

function Ensure-EnvFile {
    if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot ".env"))) {
        Write-Error "Fichier .env introuvable. Copiez .env.example vers .env (Copy-Item .env.example .env) puis renseignez vos variables avant de demarrer."
        exit 1
    }
}

function Get-ProfileArgs([string[]]$profiles) {
    $list = @()
    foreach ($p in $profiles) {
        if ($p -and $p.Trim()) {
            $list += "--profile"
            $list += $p.Trim()
        }
    }
    return $list
}

if ($Help) {
    Show-Help
    exit 0
}

$branch = Get-ActiveBranch
Write-Host "TCI - Branche Git active : $branch" -ForegroundColor Cyan

if ($Menu) {
    Write-Host ""
    Write-Host "=== TCI : Menu de demarrage ===" -ForegroundColor Cyan
    Write-Host "  1. Demarrer la stack (docker compose up -d)"
    Write-Host "  2. Reconstruire et demarrer (docker compose up -d --build)"
    Write-Host "  3. Demarrer avec Keycloak embarque (--profile keycloak)"
    Write-Host "  4. Arreter la stack (docker compose down)"
    Write-Host "  5. Suivre les logs (docker compose logs -f)"
    Write-Host "  6. Etat des conteneurs (docker compose ps)"
    Write-Host ""
    $choice = Read-Host "Votre choix (1-6)"
    switch ($choice.Trim()) {
        "1" { Ensure-EnvFile; Invoke-DockerCompose $PSScriptRoot (@("up", "-d")) }
        "2" { Ensure-EnvFile; Invoke-DockerCompose $PSScriptRoot (@("up", "-d", "--build")) }
        "3" { Ensure-EnvFile; Invoke-DockerCompose $PSScriptRoot (@("--profile", "keycloak", "up", "-d")) }
        "4" { Invoke-DockerCompose $PSScriptRoot (@("down")) }
        "5" { Invoke-DockerCompose $PSScriptRoot (@("logs", "-f")) }
        "6" { Invoke-DockerCompose $PSScriptRoot (@("ps")) }
        default { Write-Host "Choix invalide." -ForegroundColor Red; exit 1 }
    }
}

$profArgs = Get-ProfileArgs $ComposeProfile

if ($Status) {
    Invoke-DockerCompose $PSScriptRoot ($profArgs + @("ps"))
}

if ($Logs) {
    $argsList = $profArgs + @("logs", "-f")
    if ($Service) { $argsList += $Service }
    Invoke-DockerCompose $PSScriptRoot $argsList
}

if ($Stop) {
    Invoke-DockerCompose $PSScriptRoot ($profArgs + @("down"))
}

Ensure-EnvFile
$upArgs = $profArgs + @("up", "-d")
if ($Build) { $upArgs += "--build" }
if ($Service) { $upArgs += $Service }
Invoke-DockerCompose $PSScriptRoot $upArgs
