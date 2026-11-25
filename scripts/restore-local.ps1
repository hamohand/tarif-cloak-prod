# Restauration PostgreSQL pour l edition locale TCI (conteneur tci-local-app-db)
param(
    [Parameter(Mandatory = $true)]
    [string]$DumpFile,
    [string]$EnvFile = ".env.local",
    [switch]$Force
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Stop"

$RootDir = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "..")).Path
Set-Location -LiteralPath $RootDir

if (-not (Test-Path -LiteralPath $DumpFile)) {
    throw "Fichier SQL introuvable : $DumpFile"
}
$resolvedDump = (Resolve-Path -LiteralPath $DumpFile).Path

if (-not $Force) {
    $confirm = Read-Host "Restaurer '$resolvedDump' dans tci-local-app-db ? Les tables concernees seront remplacees (o/N)"
    if ($confirm.Trim().ToLowerInvariant() -notin @("o", "oui", "y", "yes")) {
        Write-Host "Restauration annulee." -ForegroundColor Yellow
        exit 0
    }
}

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
    $resolved = (Resolve-Path -LiteralPath $winPath).Path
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

Write-Host "=== Restauration PostgreSQL TCI Local ===" -ForegroundColor Cyan
Write-Host "Source : $resolvedDump -> $dbContainer ($pgDb)"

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
    $psi.Arguments = "/c docker exec -i `"$dbContainer`" psql -v ON_ERROR_STOP=1 -U `"$pgUser`" -d `"$pgDb`" < `"$resolvedDump`""
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $proc.WaitForExit()
    if ($proc.ExitCode -ne 0) {
        throw "Echec de la restauration native (code $($proc.ExitCode))."
    }
} else {
    $wslDumpPath = Convert-ToWslPath $resolvedDump
    $safeContainer = $dbContainer -replace "'", "'\\''"
    $safeUser = $pgUser -replace "'", "'\\''"
    $safeDb = $pgDb -replace "'", "'\\''"
    $safeIn = $wslDumpPath -replace "'", "'\\''"
    $bashCmd = "(docker info >/dev/null 2>&1 || sudo service docker start) && docker exec -i '$safeContainer' psql -v ON_ERROR_STOP=1 -U '$safeUser' -d '$safeDb' < '$safeIn'"
    & wsl -d Ubuntu -e bash -c $bashCmd
    if ($LASTEXITCODE -ne 0) {
        throw "Echec de la restauration via WSL Ubuntu (code $LASTEXITCODE)."
    }
}

Write-Host "Restauration terminee avec succes." -ForegroundColor Green
