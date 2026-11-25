# Lanceur standard TCI (Intradia - Tarif Commerce International) via Docker Compose / WSL Ubuntu
# Options : -Local, -Ollama, -Wsl, -Build, -Service <nom>, -Profile <nom>, -Stop, -Logs, -Status, -Backup, -Restore <fichier>, -Menu, -Help
param(
    [switch]$Local,
    [switch]$Ollama,
    [switch]$Wsl,
    [switch]$Build,
    [string]$Service = "",
    [Alias("Profile")]
    [string[]]$ComposeProfile = @(),
    [switch]$Stop,
    [switch]$Logs,
    [switch]$Status,
    [switch]$Backup,
    [string]$Restore = "",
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
            '^--local$'         { $Local = $true }
            '^--ollama$'        { $Ollama = $true }
            '^--wsl$'           { $Wsl = $true }
            '^--build$'         { $Build = $true }
            '^--stop$'          { $Stop = $true }
            '^--logs$'          { $Logs = $true }
            '^--status$'        { $Status = $true }
            '^--backup$'        { $Backup = $true }
            '^--menu$'          { $Menu = $true }
            '^--restore$' {
                if ($i + 1 -lt $ExtraArgs.Count) { $Restore = $ExtraArgs[++$i] }
            }
            '^--restore=(.+)$' {
                $Restore = $Matches[1]
            }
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

function Read-NonSecretEnvValue([string]$filePath, [string]$key, [string]$defaultVal) {
    if (-not (Test-Path -LiteralPath $filePath)) {
        return $defaultVal
    }
    $result = $defaultVal
    foreach ($line in Get-Content -LiteralPath $filePath -Encoding UTF8) {
        if ($line -match "^\s*#") { continue }
        if ($line -match "^\s*$([regex]::Escape($key))\s*=\s*(.*)$") {
            $val = $Matches[1].Trim()
            if ($val) { $result = $val }
        }
    }
    return $result
}

function Show-Help {
    $branch = Get-ActiveBranch
    Write-Host ""
    Write-Host "TCI (Intradia) - Lanceur standard (branche active : $branch)" -ForegroundColor Cyan
    Write-Host "Usage :"
    Write-Host "  .\start.bat                        Demarrer la stack SaaS par defaut (docker compose up -d)"
    Write-Host "  .\start.bat -Local                 Demarrer l edition locale 4 conteneurs (.env.local + docker-compose.local.yml)"
    Write-Host "  .\start.ps1 -Local -Build          Reconstruire et demarrer l edition locale"
    Write-Host "  .\start.ps1 -Local -Wsl            Forcer l execution Docker via WSL Ubuntu"
    Write-Host "  .\start.ps1 -Local -Ollama         Demarrer l edition locale avec conteneur Ollama (--profile ollama)"
    Write-Host "  .\start.ps1 -Backup                Sauvegarder la base PostgreSQL locale dans backups/"
    Write-Host "  .\start.ps1 -Restore <fichier.sql> Restaurer une sauvegarde PostgreSQL locale"
    Write-Host "  .\start.ps1 -Build                 Reconstruire les images et demarrer (--build)"
    Write-Host "  .\start.ps1 -Service backend       Cibler un service (backend, search-service, frontend...)"
    Write-Host "  .\start.ps1 -Profile keycloak      Activer un profil (keycloak, mailpit, proxy, ollama)"
    Write-Host "  .\start.ps1 -Stop                  Arreter les conteneurs (ajouter -Local pour l edition locale)"
    Write-Host "  .\start.ps1 -Logs                  Suivre les logs (ajouter -Local pour l edition locale)"
    Write-Host "  .\start.ps1 -Status                Afficher l etat des conteneurs (ajouter -Local pour l edition locale)"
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

function Ensure-EnvFile([bool]$isLocal) {
    if ($isLocal) {
        $localEnv = Join-Path $PSScriptRoot ".env.local"
        $localExample = Join-Path $PSScriptRoot ".env.local.example"
        if (-not (Test-Path -LiteralPath $localEnv)) {
            if (Test-Path -LiteralPath $localExample) {
                Copy-Item -LiteralPath $localExample -Destination $localEnv
                Write-Host "Fichier .env.local cree automatiquement depuis .env.local.example" -ForegroundColor Yellow
            } else {
                Write-Error "Fichiers .env.local et .env.local.example introuvables."
                exit 1
            }
        }
    } else {
        if (-not (Test-Path -LiteralPath (Join-Path $PSScriptRoot ".env"))) {
            Write-Error "Fichier .env introuvable. Copiez .env.example vers .env (Copy-Item .env.example .env) puis renseignez vos variables avant de demarrer."
            exit 1
        }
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

$script:LastComposeExitCode = 0

function Invoke-DockerCompose(
    [string]$workDir,
    [string[]]$composeArgs,
    [bool]$detectWindowsOllamaInWsl = $false,
    [bool]$forceContainerOllamaUrl = $false,
    [bool]$isLocalMode = $false
) {
    $useNativeDocker = $false
    if (-not $Wsl -and (Get-Command docker -ErrorAction SilentlyContinue)) {
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        docker info *> $null
        $dockerOk = ($LASTEXITCODE -eq 0)
        if ($dockerOk -and $isLocalMode) {
            $nativeLocal = ((& docker ps -a --filter "name=^tci-local-app-db$" -q 2>$null) | Out-String).Trim()
            if (-not $nativeLocal -and (Get-Command wsl -ErrorAction SilentlyContinue)) {
                $wslLocal = ((& wsl -u root -d Ubuntu -e bash -c "docker info >/dev/null 2>&1 && docker ps -a --filter 'name=^tci-local-app-db$' -q" 2>$null) | Out-String).Trim()
                if ($wslLocal) {
                    Write-Host "Pile locale existante detectee dans WSL Ubuntu : bascule automatique sur WSL Ubuntu..." -ForegroundColor Yellow
                    $dockerOk = $false
                }
            }
        }
        $ErrorActionPreference = $prevPref
        if ($dockerOk) {
            $useNativeDocker = $true
        }
    }

    if ($useNativeDocker) {
        $prevOllama = $env:OLLAMA_BASE_URL
        if ($forceContainerOllamaUrl) {
            $env:OLLAMA_BASE_URL = "http://ollama:11434"
        }
        Push-Location $workDir
        try {
            & docker compose @composeArgs | Out-Host
            $script:LastComposeExitCode = $LASTEXITCODE
        } finally {
            Pop-Location
            if ($forceContainerOllamaUrl) {
                $env:OLLAMA_BASE_URL = $prevOllama
            }
        }
    } else {
        $wslDir = Convert-ToWslPath $workDir
        $escapedArgs = ($composeArgs | ForEach-Object { "'" + ($_ -replace "'", "'\\''") + "'" }) -join " "
        $lines = @(
            "set -e",
            "cd '$wslDir'",
            "docker info >/dev/null 2>&1 || sudo service docker start"
        )
        if ($forceContainerOllamaUrl) {
            $lines += "export OLLAMA_BASE_URL='http://ollama:11434'"
        } elseif ($detectWindowsOllamaInWsl) {
            $lines += 'WIN_IP=$(ip route show default 2>/dev/null | awk ''/default/ {print $3; exit}'')'
            $lines += 'if [ -z "$WIN_IP" ] && [ -f /etc/resolv.conf ]; then WIN_IP=$(awk ''/^nameserver / {print $2; exit}'' /etc/resolv.conf); fi'
            $lines += 'if [ -n "$WIN_IP" ] && command -v curl >/dev/null 2>&1 && curl -fsS --max-time 2 "http://${WIN_IP}:11434/api/tags" >/dev/null 2>&1; then export OLLAMA_BASE_URL="http://${WIN_IP}:11434"; echo "Ollama Windows detecte depuis WSL2 : $OLLAMA_BASE_URL"; fi'
        }
        $lines += 'if [ -x /usr/libexec/docker/cli-plugins/docker-compose ] || [ -x /usr/libexec/docker/cli-plugins/docker-buildx ]; then mkdir -p /tmp/tci-docker-cfg/cli-plugins; [ -x /usr/libexec/docker/cli-plugins/docker-compose ] && ln -sf /usr/libexec/docker/cli-plugins/docker-compose /tmp/tci-docker-cfg/cli-plugins/docker-compose; [ -x /usr/libexec/docker/cli-plugins/docker-buildx ] && ln -sf /usr/libexec/docker/cli-plugins/docker-buildx /tmp/tci-docker-cfg/cli-plugins/docker-buildx; export DOCKER_CONFIG=/tmp/tci-docker-cfg; fi'
        $lines += "docker compose $escapedArgs"
        $bashScript = ($lines -join "`n") + "`n"
        $bashB64 = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($bashScript))
        $runner = "printf %s $bashB64 | base64 -d | bash"
        Write-Host "Execution Docker via WSL Ubuntu..." -ForegroundColor Cyan
        & wsl -d Ubuntu -e bash -c $runner | Out-Host
        $script:LastComposeExitCode = $LASTEXITCODE
    }
}

function Show-LocalEndpoints {
    $localEnv = Join-Path $PSScriptRoot ".env.local"
    $port = Read-NonSecretEnvValue $localEnv "APP_PORT" "8088"
    $bind = Read-NonSecretEnvValue $localEnv "BIND_ADDRESS" "0.0.0.0"
    $aiProvider = Read-NonSecretEnvValue $localEnv "AI_PROVIDER" "ollama"
    $orgEmail = Read-NonSecretEnvValue $localEnv "ORG_EMAIL" "admin@local.dz"

    Write-Host ""
    Write-Host "=== TCI Edition Locale prete ===" -ForegroundColor Green
    Write-Host "  Poste local : http://localhost:$port" -ForegroundColor White
    if ($bind -eq "0.0.0.0") {
        $lanIps = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
            Where-Object {
                $_.IPAddress -notlike "127.*" -and
                $_.IPAddress -notlike "169.254.*" -and
                $_.InterfaceAlias -notmatch "vEthernet|WSL|Loopback"
            } |
            Select-Object -ExpandProperty IPAddress -Unique
        foreach ($ip in $lanIps) {
            Write-Host "  Reseau LAN  : http://${ip}:$port" -ForegroundColor White
        }
    }
    Write-Host "  Moteur IA   : $aiProvider" -ForegroundColor Cyan
    Write-Host "  Compte init : $orgEmail (definir / modifier dans .env.local)" -ForegroundColor Cyan
    Write-Host ""
}

function Invoke-SelectedFlow(
    [bool]$isLocalMode,
    [bool]$useOllamaProfile,
    [string[]]$profiles,
    [string]$action,
    [bool]$rebuild,
    [string]$targetService
) {
    $baseArgs = @()
    $shouldDetectOllama = $false
    $shouldForceOllamaUrl = $false

    if ($isLocalMode) {
        $baseArgs += @("-f", "docker-compose.local.yml", "--env-file", ".env.local")
        if ($useOllamaProfile -and -not ($profiles -contains "ollama")) {
            $profiles = $profiles + @("ollama")
        }
    }

    $profArgs = Get-ProfileArgs $profiles

    if ($action -eq "status") {
        if ($isLocalMode) { Ensure-EnvFile $true }
        Invoke-DockerCompose $PSScriptRoot ($baseArgs + $profArgs + @("ps")) $false $false $isLocalMode
        return
    }
    if ($action -eq "logs") {
        if ($isLocalMode) { Ensure-EnvFile $true }
        $argsList = $baseArgs + $profArgs + @("logs", "-f")
        if ($targetService) { $argsList += $targetService }
        Invoke-DockerCompose $PSScriptRoot $argsList $false $false $isLocalMode
        return
    }
    if ($action -eq "stop") {
        if ($isLocalMode) { Ensure-EnvFile $true }
        Invoke-DockerCompose $PSScriptRoot ($baseArgs + $profArgs + @("down")) $false $false $isLocalMode
        return
    }

    Ensure-EnvFile $isLocalMode
    if ($isLocalMode) {
        $localEnv = Join-Path $PSScriptRoot ".env.local"
        $aiProvider = Read-NonSecretEnvValue $localEnv "AI_PROVIDER" "ollama"
        $ollamaUrl = Read-NonSecretEnvValue $localEnv "OLLAMA_BASE_URL" "http://host.docker.internal:11434"
        if ($useOllamaProfile -or ($profiles -contains "ollama")) {
            $shouldForceOllamaUrl = $true
        } elseif ($aiProvider.ToLowerInvariant() -eq "ollama" -and $ollamaUrl -match "host\.docker\.internal") {
            $shouldDetectOllama = $true
        }
    }

    $upArgs = $baseArgs + $profArgs + @("up", "-d")
    if ($rebuild) { $upArgs += "--build" }
    if ($targetService) { $upArgs += $targetService }
    Invoke-DockerCompose $PSScriptRoot $upArgs $shouldDetectOllama $shouldForceOllamaUrl $isLocalMode
    if ($script:LastComposeExitCode -eq 0 -and $isLocalMode) {
        Show-LocalEndpoints
    }
}

if ($Help) {
    Show-Help
    exit 0
}

$branch = Get-ActiveBranch
Write-Host "TCI - Branche Git active : $branch" -ForegroundColor Cyan

if ($Backup) {
    & (Join-Path $PSScriptRoot "scripts\backup-local.ps1")
    exit $LASTEXITCODE
}

if ($Restore) {
    & (Join-Path $PSScriptRoot "scripts\restore-local.ps1") -DumpFile $Restore
    exit $LASTEXITCODE
}

if ($Menu) {
    Write-Host ""
    Write-Host "=== TCI : Menu de demarrage ===" -ForegroundColor Cyan
    Write-Host "  1. Demarrer Edition Locale 4 conteneurs (-Local)"
    Write-Host "  2. Reconstruire et demarrer Edition Locale (-Local -Build)"
    Write-Host "  3. Arreter Edition Locale (-Local -Stop)"
    Write-Host "  4. Sauvegarder PostgreSQL Local (-Backup)"
    Write-Host "  5. Demarrer Edition SaaS (docker compose up -d)"
    Write-Host "  6. Reconstruire et demarrer Edition SaaS (docker compose up -d --build)"
    Write-Host "  7. Demarrer SaaS avec Keycloak embarque (--profile keycloak)"
    Write-Host "  8. Arreter Edition SaaS (docker compose down)"
    Write-Host "  9. Etat des conteneurs (Local si -Local, sinon SaaS)"
    Write-Host ""
    $choice = Read-Host "Votre choix (1-9)"
    switch ($choice.Trim()) {
        "1" { Invoke-SelectedFlow $true $Ollama $ComposeProfile "up" $false $Service; exit $script:LastComposeExitCode }
        "2" { Invoke-SelectedFlow $true $Ollama $ComposeProfile "up" $true $Service; exit $script:LastComposeExitCode }
        "3" { Invoke-SelectedFlow $true $Ollama $ComposeProfile "stop" $false $Service; exit $script:LastComposeExitCode }
        "4" { & (Join-Path $PSScriptRoot "scripts\backup-local.ps1"); exit $LASTEXITCODE }
        "5" { Invoke-SelectedFlow $false $false $ComposeProfile "up" $false $Service; exit $script:LastComposeExitCode }
        "6" { Invoke-SelectedFlow $false $false $ComposeProfile "up" $true $Service; exit $script:LastComposeExitCode }
        "7" { Invoke-SelectedFlow $false $false ($ComposeProfile + @("keycloak")) "up" $false $Service; exit $script:LastComposeExitCode }
        "8" { Invoke-SelectedFlow $false $false $ComposeProfile "stop" $false $Service; exit $script:LastComposeExitCode }
        "9" { Invoke-SelectedFlow $Local $Ollama $ComposeProfile "status" $false $Service; exit $script:LastComposeExitCode }
        default { Write-Host "Choix invalide." -ForegroundColor Red; exit 1 }
    }
}

$action = "up"
if ($Status) { $action = "status" }
elseif ($Logs) { $action = "logs" }
elseif ($Stop) { $action = "stop" }

if ($Ollama) { $Local = $true }

Invoke-SelectedFlow $Local $Ollama $ComposeProfile $action $Build $Service
exit $script:LastComposeExitCode
