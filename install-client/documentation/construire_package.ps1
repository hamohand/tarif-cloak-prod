<#
.SYNOPSIS
    Construit le package d'installation client TCI Edition Locale (mode hybride).

.DESCRIPTION
    1) Assemble tci-local.zip depuis les sources du depot (backend, frontend,
       search-service, docker-compose.local.yml, .env.client.template) sans
       aucune donnee ni secret local.
    2) Si des parametres client (-ClientEnvFile, -OrgName, -AiProvider,
       -OpenAiApiKey, -LicensePublicKey, -LicenseToken...) sont fournis, les
       injecte UNIQUEMENT dans le dossier temporaire de staging (jamais dans Git).
    3) Genere TCI-Installation.zip (ou TCI-Installation-<ClientSlug>.zip) et
       controle son contenu avant livraison.
#>
param(
    [string]$Destination = [Environment]::GetFolderPath("Desktop"),
    [string]$ClientSlug = "",
    [string]$ClientEnvFile = "",
    [string]$OrgName = "",
    [string]$OrgEmail = "",
    [string]$OrgAddress = "",
    [string]$OrgPhone = "",
    [string]$BoxId = "",
    [ValidateSet("", "openai", "ollama", "anthropic")]
    [string]$AiProvider = "",
    [string]$OpenAiApiKey = "",
    [string]$AnthropicApiKey = "",
    [string]$OllamaBaseUrl = "",
    [string]$OllamaApiKey = "",
    [string]$LicensePublicKey = "",
    [string]$LicenseToken = "",
    [string]$AppPort = "",
    [string]$ProjectName = "",
    [switch]$NoMasterPublicKey
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

# install-client/documentation/construire_package.ps1 -> racine du depot = deux niveaux au-dessus
$depot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$sourceWindows = Join-Path $depot "install-client\windows"
$sourceLinux = Join-Path $depot "install-client\linux"
$templateSource = Join-Path $sourceWindows ".env.client.template"

$fichiersRacine = @(
    "Installer-TCI.bat",
    "Installer-TCI.ps1",
    "LISEZMOI.txt",
    "sauvegarder.bat",
    "restaurer.bat",
    "desinstaller.bat"
)

function Write-Etape([string]$texte) {
    Write-Host ""
    Write-Host "=== $texte ===" -ForegroundColor Cyan
}

function Set-StagedEnvValue([string]$filePath, [string]$key, [string]$value) {
    $lines = New-Object System.Collections.Generic.List[string]
    foreach ($line in Get-Content -LiteralPath $filePath -Encoding UTF8) {
        $lines.Add($line)
    }
    $pattern = "^\s*$([regex]::Escape($key))\s*="
    $updated = $false
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -notmatch "^\s*#" -and $lines[$i] -match $pattern) {
            $lines[$i] = "$key=$value"
            $updated = $true
            break
        }
    }
    if (-not $updated) {
        $lines.Add("$key=$value")
    }
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText($filePath, (($lines -join "`n") + "`n"), $utf8NoBom)
}

function Assert-TemplateClean([string]$pathToCheck) {
    $content = Get-Content -LiteralPath $pathToCheck -Raw -Encoding UTF8
    $forbiddenSecrets = @("POSTGRES_PASSWORD", "JWT_SECRET", "ORG_PASSWORD", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "OLLAMA_API_KEY", "LICENSE_TOKEN")
    foreach ($cle in $forbiddenSecrets) {
        if ($content -match "(?m)^[ `t]*$([regex]::Escape($cle))[ `t]*=[ `t]*\S") {
            throw "SECURITE : $cle doit rester vide dans le modele versionne $pathToCheck !"
        }
    }
}

Write-Etape "1/3 - Preparation des sources et du modele client"
Assert-TemplateClean $templateSource

$stage = Join-Path $env:TEMP ("tci-zip-stage-" + [guid]::NewGuid().ToString("N"))
$etape = Join-Path $env:TEMP ("tci-package-stage-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $stage -Force | Out-Null
New-Item -ItemType Directory -Path $etape -Force | Out-Null

try {
    $flags = @("/E", "/NFL", "/NDL", "/NJH", "/NJS", "/NC", "/NS", "/NP")
    & robocopy (Join-Path $depot "backend")        (Join-Path $stage "backend")        @flags /XD target .git .idea /XF *.log | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "Echec robocopy backend (code $LASTEXITCODE)" }
    & robocopy (Join-Path $depot "search-service") (Join-Path $stage "search-service") @flags /XD target .git .idea /XF *.log | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "Echec robocopy search-service (code $LASTEXITCODE)" }
    & robocopy (Join-Path $depot "frontend")       (Join-Path $stage "frontend")       @flags /XD node_modules dist .angular .git .idea /XF *.log | Out-Null
    if ($LASTEXITCODE -ge 8) { throw "Echec robocopy frontend (code $LASTEXITCODE)" }
    $global:LASTEXITCODE = 0

    Copy-Item -LiteralPath (Join-Path $depot "docker-compose.local.yml") -Destination (Join-Path $stage "docker-compose.local.yml")
    Copy-Item -LiteralPath $templateSource -Destination (Join-Path $stage ".env.client.template")
    if (Test-Path -LiteralPath (Join-Path $sourceLinux "deploy-linux.sh")) {
        Copy-Item -LiteralPath (Join-Path $sourceLinux "deploy-linux.sh") -Destination (Join-Path $stage "deploy-linux.sh")
    }

    $stagedTemplate = Join-Path $stage ".env.client.template"

    if ($ClientEnvFile) {
        if (-not (Test-Path -LiteralPath $ClientEnvFile)) {
            throw "Fichier ClientEnvFile introuvable : $ClientEnvFile"
        }
        foreach ($line in Get-Content -LiteralPath $ClientEnvFile -Encoding UTF8) {
            if ($line -match "^\s*#" -or $line -match "^\s*$") { continue }
            if ($line -match "^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$") {
                Set-StagedEnvValue $stagedTemplate $Matches[1].Trim() $Matches[2].Trim()
            }
        }
    }

    $stagedCurrent = Get-Content -LiteralPath $stagedTemplate -Raw -Encoding UTF8
    $hasStagedPubKey = ($stagedCurrent -match "(?m)^[ `t]*LICENSE_PUBLIC_KEY[ `t]*=[ `t]*\S")
    if ([string]::IsNullOrWhiteSpace($LicensePublicKey) -and (-not $hasStagedPubKey) -and (-not $NoMasterPublicKey)) {
        $masterPubPath = Join-Path $env:USERPROFILE ".tci-editeur\master-ed25519.pub"
        if (Test-Path -LiteralPath $masterPubPath) {
            $masterPubValue = (Get-Content -LiteralPath $masterPubPath -Raw -Encoding UTF8).Trim()
            if (-not [string]::IsNullOrWhiteSpace($masterPubValue)) {
                $LicensePublicKey = $masterPubValue
                Write-Host "Cle publique maitresse Ed25519 injectee depuis $masterPubPath" -ForegroundColor Green
            }
        } else {
            Write-Warning "Cle publique maitresse absente ($masterPubPath). Lancez install-client\editeur\Generer-Licence.bat pour l'initialiser avant livraison."
        }
    }

    $overrides = [ordered]@{
        "ORG_NAME"           = $OrgName
        "ORG_EMAIL"          = $OrgEmail
        "ORG_ADDRESS"        = $OrgAddress
        "ORG_PHONE"          = $OrgPhone
        "BOX_ID"             = $BoxId
        "AI_PROVIDER"        = $AiProvider
        "OPENAI_API_KEY"     = $OpenAiApiKey
        "ANTHROPIC_API_KEY"  = $AnthropicApiKey
        "OLLAMA_BASE_URL"    = $OllamaBaseUrl
        "OLLAMA_API_KEY"     = $OllamaApiKey
        "LICENSE_PUBLIC_KEY" = $LicensePublicKey
        "LICENSE_TOKEN"      = $LicenseToken
        "APP_PORT"           = $AppPort
        "PROJECT_NAME"       = $ProjectName
    }
    foreach ($entry in $overrides.GetEnumerator()) {
        if (-not [string]::IsNullOrWhiteSpace($entry.Value)) {
            Set-StagedEnvValue $stagedTemplate $entry.Key $entry.Value.Trim()
        }
    }

    # Verification : les secrets locaux du poste restent vides dans le stage
    $stagedContent = Get-Content -LiteralPath $stagedTemplate -Raw -Encoding UTF8
    foreach ($localOnlySecret in @("POSTGRES_PASSWORD", "JWT_SECRET", "ORG_PASSWORD")) {
        if ($stagedContent -match "(?m)^[ `t]*$localOnlySecret[ `t]*=[ `t]*\S") {
            Write-Warning "$localOnlySecret a une valeur pre-remplie dans le stage ; il est recommande de le laisser vide pour qu'il soit genere uniquement sur le PC client."
        }
    }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zipSources = Join-Path $etape "tci-local.zip"
    if (Test-Path -LiteralPath $zipSources) { Remove-Item -LiteralPath $zipSources -Force }
    [System.IO.Compression.ZipFile]::CreateFromDirectory($stage, $zipSources, [System.IO.Compression.CompressionLevel]::Optimal, $false)
    $nbFichiers = (Get-ChildItem -Path $stage -Recurse -File).Count
    Write-Host ("tci-local.zip genere : {0} fichiers, {1} Ko" -f $nbFichiers, [math]::Round((Get-Item -LiteralPath $zipSources).Length / 1KB)) -ForegroundColor Green

    Write-Etape "2/3 - Controles avant assemblage"
    foreach ($f in $fichiersRacine) {
        if (-not (Test-Path -LiteralPath (Join-Path $sourceWindows $f))) {
            throw "Fichier manquant dans $sourceWindows : $f"
        }
    }

    Write-Etape "3/3 - Assemblage de l'archive livrable"
    if (-not (Test-Path -LiteralPath $Destination)) {
        New-Item -ItemType Directory -Path $Destination -Force | Out-Null
    }
    $archiveName = if ([string]::IsNullOrWhiteSpace($ClientSlug)) {
        "TCI-Installation.zip"
    } else {
        $safeSlug = ($ClientSlug.Trim() -replace '[^A-Za-z0-9_-]', '-')
        "TCI-Installation-$safeSlug.zip"
    }
    $cible = Join-Path $Destination $archiveName

    foreach ($f in $fichiersRacine) {
        Copy-Item -LiteralPath (Join-Path $sourceWindows $f) -Destination (Join-Path $etape $f)
    }

    if (Test-Path -LiteralPath $cible) {
        Remove-Item -LiteralPath $cible -Force
    }
    [System.IO.Compression.ZipFile]::CreateFromDirectory($etape, $cible, [System.IO.Compression.CompressionLevel]::Optimal, $false)

    $livre = [System.IO.Compression.ZipFile]::OpenRead($cible)
    $noms = $livre.Entries | ForEach-Object { $_.FullName }
    $attendusRacine = $fichiersRacine + @("tci-local.zip")
    $manquants = $attendusRacine | Where-Object { $noms -notcontains $_ }
    if ($manquants) {
        $livre.Dispose()
        throw "Fichier(s) absent(s) du zip livre : $($manquants -join ', ')"
    }

    $interne = [System.IO.Compression.ZipFile]::OpenRead($zipSources)
    $nomsInternes = $interne.Entries | ForEach-Object { $_.FullName }
    foreach ($attendu in @(".env.client.template", "docker-compose.local.yml")) {
        if ($nomsInternes -notcontains $attendu) {
            $interne.Dispose()
            $livre.Dispose()
            throw "$attendu absent de la racine de tci-local.zip"
        }
    }
    $interdites = $nomsInternes | Where-Object { $_ -match '(^|/)\.env(\.local)?$' -or $_ -match '\.log$' }
    if ($interdites) {
        $interne.Dispose()
        $livre.Dispose()
        throw "SECURITE : fichier(s) interdit(s) detecte(s) dans tci-local.zip : $($interdites -join ', ')"
    }
    $interne.Dispose()
    $livre.Dispose()

    Write-Host ("Package livrable pret : {0}" -f $cible) -ForegroundColor Green
    Write-Host ("Contenu racine : {0}" -f ($noms -join ", ")) -ForegroundColor Green
    Write-Host ("Taille : {0} Ko" -f [math]::Round((Get-Item -LiteralPath $cible).Length / 1KB)) -ForegroundColor Green
} finally {
    Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $etape -Recurse -Force -ErrorAction SilentlyContinue
}
