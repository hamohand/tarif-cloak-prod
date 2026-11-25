# Sauvegarde PostgreSQL pour l edition locale TCI (conteneur tci-local-app-db)
param(
    [string]$EnvFile = ".env.local",
    [string]$OutputDir = "backups"
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Stop"

$RootDir = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "..")).Path
Set-Location -LiteralPath $RootDir

function Read-NonSecretEnvValue([string]$filePath, [string]$key, [string]$defaultVal) {
    if (-not (Test-Path -LiteralPath $filePath)) {
        return $defaultVal
    }
    foreach ($line in Get-Content -LiteralPath $filePath -Encoding UTF8) {
        if ($line -match "^\s*#") { continue }
        if ($line -match "^\s*$([regex]::Escape($key))\s*=\s*(.*)$") {
            $val = $Matches[1].Trim()
            if ($val) { return $val }
        }
    }
    return $defaultVal
}

function Convert-ToWslPath([string]$winPath) {
    $resolved = $winPath
    if (Test-Path -LiteralPath $winPath) {
        $resolved = (Resolve-Path -LiteralPath $winPath).Path
    }
    if ($resolved -match '^([A-Za-z]):\\(.*)$') {
        $drive = $Matches[1].ToLowerInvariant()
        $rest = $Matches[2] -replace '\\', '/'
        return "/mnt/$drive/$rest"
    }
    throw "Chemin Windows non convertible vers WSL : $winPath"
}

$envPath = Join-Path $RootDir $EnvFile
$projectName = Read-NonSecretEnvValue $envPath "PROJECT_NAME" "tci-local"
$pgUser = Read-NonSecretEnvValue $envPath "POSTGRES_USER" "postgres"
$pgDb = Read-NonSecretEnvValue $envPath "POSTGRES_DB" "tci_db"
$dbContainer = "$projectName-app-db"

$backupDirPath = Join-Path $RootDir $OutputDir
if (-not (Test-Path -LiteralPath $backupDirPath)) {
    New-Item -ItemType Directory -Force -Path $backupDirPath | Out-Null
}

$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$dumpFileName = "tci-local-$stamp.sql"
$dumpWinPath = Join-Path $backupDirPath $dumpFileName

Write-Host "=== Sauvegarde PostgreSQL TCI Local ===" -ForegroundColor Cyan
Write-Host "Conteneur : $dbContainer | Base : $pgDb"

$useNativeDocker = $false
if (Get-Command docker -ErrorAction SilentlyContinue) {
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    docker info *> $null
    $ok = ($LASTEXITCODE -eq 0)
    $ErrorActionPreference = $prevPref
    if ($ok) { $useNativeDocker = $true }
}

if ($useNativeDocker) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = "cmd.exe"
    $psi.Arguments = "/c docker exec `"$dbContainer`" pg_dump -U `"$pgUser`" -d `"$pgDb`" -c > `"$dumpWinPath`""
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $proc.WaitForExit()
    if ($proc.ExitCode -ne 0) {
        throw "Echec de pg_dump natif (code $($proc.ExitCode))."
    }
} else {
    $wslDumpDir = Convert-ToWslPath $backupDirPath
    $wslDumpPath = "$wslDumpDir/$dumpFileName"
    $safeContainer = $dbContainer -replace "'", "'\\''"
    $safeUser = $pgUser -replace "'", "'\\''"
    $safeDb = $pgDb -replace "'", "'\\''"
    $safeOut = $wslDumpPath -replace "'", "'\\''"
    $bashCmd = "(docker info >/dev/null 2>&1 || sudo service docker start) && docker exec '$safeContainer' pg_dump -U '$safeUser' -d '$safeDb' -c > '$safeOut'"
    & wsl -d Ubuntu -e bash -c $bashCmd
    if ($LASTEXITCODE -ne 0) {
        throw "Echec de pg_dump via WSL Ubuntu (code $LASTEXITCODE)."
    }
}

if (-not (Test-Path -LiteralPath $dumpWinPath) -or (Get-Item -LiteralPath $dumpWinPath).Length -le 0) {
    throw "Fichier de sauvegarde vide ou absent : $dumpWinPath"
}

$sizeBytes = (Get-Item -LiteralPath $dumpWinPath).Length
Write-Host "Sauvegarde creee : $dumpWinPath ($sizeBytes octets)" -ForegroundColor Green
