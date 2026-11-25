# =====================================================================
#   TCI (Intradia) - Installateur Client Windows (Docker dans WSL2)
#   Modele : Frida (WSL2 Ubuntu + Docker natif + Ancre WSL + Raccourcis)
#   Configuration hybride : pre-remplie par package ou saisie guidee
# =====================================================================
param(
    [string]$TargetUserProfile = "",
    [switch]$NoGui
)

$ErrorActionPreference = "Continue"
$ProgressPreference = "SilentlyContinue"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$env:WSL_UTF8 = "1"

function Show-Popup([string]$message, [string]$title) {
    try {
        $wshell = New-Object -ComObject WScript.Shell
        $wshell.Popup($message, 0, $title, 0x1000 + 64) | Out-Null
    } catch { }
}

function Clean-WslOutput($raw) {
    if (-not $raw) { return "" }
    return (($raw -join " ") -replace "`0", "").Trim()
}

function Write-Section([string]$title) {
    Write-Host ""
    Write-Host "=========================================" -ForegroundColor Cyan
    Write-Host " $title" -ForegroundColor Cyan
    Write-Host "=========================================" -ForegroundColor Cyan
}

function Test-WslUbuntuReady {
    try {
        $test = Clean-WslOutput (wsl -d Ubuntu -u root -e echo "ready" 2>&1)
        return ($test -match "ready")
    } catch { return $false }
}

function Show-RedemarrageRequis {
    Write-Host ""
    Write-Host "REDEMARRAGE WINDOWS NECESSAIRE" -ForegroundColor Yellow
    Write-Host "  1. Redemarrez Windows."
    Write-Host "  2. Double-cliquez a nouveau sur Installer-TCI.bat : l'installation reprendra."
    Write-Host "  Aucun compte Linux n'est a creer."
    Show-Popup "Le sous-systeme Linux (WSL) vient d'etre installe, mais Windows doit redemarrer pour l'activer.`n`n1. Redemarrez le PC`n2. Double-cliquez a nouveau sur Installer-TCI.bat`n`nAucun compte Linux n'est a creer." "TCI - Redemarrage necessaire (etape 1 sur 5)"
    pause
    exit 0
}

function New-RandomString([int]$length) {
    $chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
    $bytes = New-Object byte[] $length
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $sb = New-Object System.Text.StringBuilder
    foreach ($b in $bytes) {
        [void]$sb.Append($chars[$b % $chars.Length])
    }
    return $sb.ToString()
}

function Get-EnvValue([string]$filePath, [string]$key) {
    if (-not (Test-Path -LiteralPath $filePath)) { return "" }
    foreach ($line in Get-Content -LiteralPath $filePath -Encoding UTF8) {
        if ($line -match "^\s*#") { continue }
        if ($line -match "^\s*$([regex]::Escape($key))\s*=\s*(.*)$") {
            return $Matches[1].Trim()
        }
    }
    return ""
}

function Set-EnvValue([string]$filePath, [string]$key, [string]$value) {
    $lines = New-Object System.Collections.Generic.List[string]
    if (Test-Path -LiteralPath $filePath) {
        foreach ($line in Get-Content -LiteralPath $filePath -Encoding UTF8) {
            $lines.Add($line)
        }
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

function Get-WindowsHostIpForWsl {
    try {
        $gw = Clean-WslOutput (wsl -d Ubuntu -e bash -c "ip route show default | awk '/default/ {print `$3; exit}'" 2>$null)
        if ($gw -match '^\d+\.\d+\.\d+\.\d+$') {
            return $gw
        }
    } catch { }
    return "host.docker.internal"
}

function Get-LanIpAddress {
    try {
        $ip = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
            Where-Object {
                $_.IPAddress -notlike '127.*' -and
                $_.IPAddress -notlike '169.254.*' -and
                $_.InterfaceAlias -notmatch 'vEthernet|WSL|Loopback|Docker'
            } |
            Select-Object -First 1 -ExpandProperty IPAddress
        if ($ip) { return $ip.Trim() }
    } catch { }
    return "localhost"
}

function ConvertTo-BoxSlug([string]$orgName) {
    if ([string]::IsNullOrWhiteSpace($orgName)) { return "box-client" }
    $normalized = $orgName.Normalize([System.Text.NormalizationForm]::FormD)
    $sb = New-Object System.Text.StringBuilder
    foreach ($ch in $normalized.ToCharArray()) {
        $cat = [System.Globalization.CharUnicodeInfo]::GetUnicodeCategory($ch)
        if ($cat -ne [System.Globalization.UnicodeCategory]::NonSpacingMark) {
            [void]$sb.Append($ch)
        }
    }
    $ascii = $sb.ToString().ToLowerInvariant() -replace '[^a-z0-9]+', '-'
    $ascii = $ascii.Trim('-')
    if ($ascii.Length -gt 32) {
        $ascii = $ascii.Substring(0, 32).Trim('-')
    }
    if ([string]::IsNullOrWhiteSpace($ascii)) { return "box-client" }
    return "box-$ascii"
}

function Parse-TciLicenseToken([string]$raw) {
    if ([string]::IsNullOrWhiteSpace($raw)) {
        return @{ Valid = $false; Error = ""; Summary = ""; Payload = $null; CleanToken = "" }
    }
    $clean = ($raw -replace '\s+', '').Trim()
    $parts = $clean -split '\.'
    if ($parts.Count -ne 3 -or $parts[0] -ne "TCI1" -or [string]::IsNullOrWhiteSpace($parts[1]) -or [string]::IsNullOrWhiteSpace($parts[2])) {
        return @{ Valid = $false; Error = "Format attendu : TCI1.<payload>.<signature>"; Summary = ""; Payload = $null; CleanToken = $clean }
    }
    try {
        $b64 = $parts[1].Replace('-', '+').Replace('_', '/')
        switch ($b64.Length % 4) {
            2 { $b64 += "==" }
            3 { $b64 += "=" }
        }
        $bytes = [Convert]::FromBase64String($b64)
        $json = [System.Text.Encoding]::UTF8.GetString($bytes)
        $payload = $json | ConvertFrom-Json
        if ([string]::IsNullOrWhiteSpace($payload.organizationName) -or [string]::IsNullOrWhiteSpace($payload.expiresAt) -or [string]::IsNullOrWhiteSpace($payload.boxId) -or [string]::IsNullOrWhiteSpace($payload.licenseId)) {
            return @{ Valid = $false; Error = "Contenu de licence incomplet (champs requis absents)."; Summary = ""; Payload = $null; CleanToken = $clean }
        }
        $quotaLabel = "Illimite"
        if ($null -ne $payload.totalQuota -and "$($payload.totalQuota)" -ne "") {
            $quotaLabel = "Pack $($payload.totalQuota) credits"
        } elseif ($null -ne $payload.monthlyQuota -and "$($payload.monthlyQuota)" -ne "") {
            $quotaLabel = "$($payload.monthlyQuota) credits/mois"
        }
        $summary = "Valide : $($payload.organizationName) | $quotaLabel | Expire $($payload.expiresAt) | Box : $($payload.boxId)"
        return @{ Valid = $true; Error = ""; Summary = $summary; Payload = $payload; CleanToken = $clean }
    } catch {
        return @{ Valid = $false; Error = "Jeton TCI1 illisible (decodage Base64/JSON impossible)."; Summary = ""; Payload = $null; CleanToken = $clean }
    }
}

function Read-EnvMapFromText([string]$text) {
    $map = @{}
    if ([string]::IsNullOrWhiteSpace($text)) { return $map }
    foreach ($line in ($text -split "`r?`n")) {
        if ($line -match "^\s*#" -or $line -match "^\s*$") { continue }
        if ($line -match "^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$") {
            $map[$Matches[1].Trim()] = $Matches[2].Trim()
        }
    }
    return $map
}

function Read-EnvMapFromFile([string]$filePath) {
    if (-not (Test-Path -LiteralPath $filePath)) { return @{} }
    return Read-EnvMapFromText ([System.IO.File]::ReadAllText($filePath, [System.Text.Encoding]::UTF8))
}

function Get-InstallTargetDir([string]$rootDir, [string]$projName) {
    $cleanProj = if ([string]::IsNullOrWhiteSpace($projName)) { "tci-local" } else { $projName.Trim() }
    if ($cleanProj -eq "tci-local") {
        return Join-Path -Path $rootDir -ChildPath "TCI-Local"
    }
    return Join-Path -Path $rootDir -ChildPath "TCI-Local-$cleanProj"
}

function Read-TemplateFromZip([string]$zipArchivePath) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zipArchive = [System.IO.Compression.ZipFile]::OpenRead($zipArchivePath)
    try {
        $tplEntry = $zipArchive.Entries | Where-Object { $_.FullName -eq ".env.client.template" } | Select-Object -First 1
        if (-not $tplEntry) { return @{ Text = ""; Map = @{} } }
        $reader = New-Object System.IO.StreamReader($tplEntry.Open(), [System.Text.Encoding]::UTF8)
        try {
            $raw = $reader.ReadToEnd()
            return @{ Text = $raw; Map = (Read-EnvMapFromText $raw) }
        } finally {
            $reader.Dispose()
        }
    } finally {
        $zipArchive.Dispose()
    }
}

function Show-TciSetupForm([hashtable]$initialValues, [string]$rootDir, [bool]$existingDetected) {
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing
    [System.Windows.Forms.Application]::EnableVisualStyles()

    $initOrg = if ($initialValues["ORG_NAME"]) { $initialValues["ORG_NAME"] } else { "" }
    $initEmail = if ($initialValues["ORG_EMAIL"]) { $initialValues["ORG_EMAIL"] } else { "" }
    $initAddr = if ($initialValues["ORG_ADDRESS"]) { $initialValues["ORG_ADDRESS"] } else { "Alger, Algerie" }
    $initPhone = if ($initialValues["ORG_PHONE"]) { $initialValues["ORG_PHONE"] } else { "+21321000000" }
    $initProj = if ($initialValues["PROJECT_NAME"]) { $initialValues["PROJECT_NAME"] } else { "tci-local" }
    $initPort = if ($initialValues["APP_PORT"]) { $initialValues["APP_PORT"] } else { "8088" }
    $initAi = if ($initialValues["AI_PROVIDER"] -eq "ollama") { "ollama" } else { "openai" }
    $initOpenAi = if ($initialValues["OPENAI_API_KEY"]) { $initialValues["OPENAI_API_KEY"] } else { "" }
    $initOllamaUrl = if ($initialValues["OLLAMA_BASE_URL"]) { $initialValues["OLLAMA_BASE_URL"] } else { "http://host.docker.internal:11434" }
    $initOllamaKey = if ($initialValues["OLLAMA_API_KEY"]) { $initialValues["OLLAMA_API_KEY"] } else { "" }
    $initPubKey = if ($initialValues["LICENSE_PUBLIC_KEY"]) { $initialValues["LICENSE_PUBLIC_KEY"] } else { "" }
    $initToken = if ($initialValues["LICENSE_TOKEN"]) { $initialValues["LICENSE_TOKEN"] } else { "" }
    $initBox = if ($initialValues["BOX_ID"]) { $initialValues["BOX_ID"] } else { ConvertTo-BoxSlug $initOrg }

    $uiState = @{
        BoxIdManual = [bool]($initialValues["BOX_ID"])
        BoxLockedByToken = $false
        SyncingBox = $false
        Result = $null
    }

    $form = New-Object System.Windows.Forms.Form
    $form.Text = "TCI (Intradia) Edition Locale - Configuration de l'installation"
    $form.ClientSize = New-Object System.Drawing.Size(710, 530)
    $form.StartPosition = "CenterScreen"
    $form.FormBorderStyle = "FixedDialog"
    $form.MaximizeBox = $false
    $form.AutoScaleMode = "Dpi"
    $form.Font = New-Object System.Drawing.Font("Segoe UI", 9.5)
    $form.BackColor = [System.Drawing.Color]::FromArgb(248, 250, 252)

    $headerPanel = New-Object System.Windows.Forms.Panel
    $headerPanel.Location = New-Object System.Drawing.Point(0, 0)
    $headerPanel.Size = New-Object System.Drawing.Size(710, 62)
    $headerPanel.BackColor = [System.Drawing.Color]::FromArgb(15, 23, 42)
    $form.Controls.Add($headerPanel)

    $titleLbl = New-Object System.Windows.Forms.Label
    $titleLbl.Text = "TCI (Intradia) - Assistant d'installation"
    $titleLbl.ForeColor = [System.Drawing.Color]::White
    $titleLbl.Font = New-Object System.Drawing.Font("Segoe UI", 12, [System.Drawing.FontStyle]::Bold)
    $titleLbl.Location = New-Object System.Drawing.Point(18, 10)
    $titleLbl.AutoSize = $true
    $headerPanel.Controls.Add($titleLbl)

    $subLbl = New-Object System.Windows.Forms.Label
    $subLbl.Text = "Renseignez les parametres du client puis validez pour lancer le deploiement."
    $subLbl.ForeColor = [System.Drawing.Color]::FromArgb(148, 163, 184)
    $subLbl.Location = New-Object System.Drawing.Point(20, 36)
    $subLbl.AutoSize = $true
    $headerPanel.Controls.Add($subLbl)

    $infoBanner = New-Object System.Windows.Forms.Panel
    $infoBanner.Location = New-Object System.Drawing.Point(18, 72)
    $infoBanner.Size = New-Object System.Drawing.Size(674, 42)
    $infoBanner.BorderStyle = "FixedSingle"
    $form.Controls.Add($infoBanner)

    $infoLbl = New-Object System.Windows.Forms.Label
    $infoLbl.Location = New-Object System.Drawing.Point(12, 11)
    $infoLbl.Size = New-Object System.Drawing.Size(650, 22)
    $infoBanner.Controls.Add($infoLbl)

    $updateBanner = {
        param([string]$projVal, [bool]$isExisting)
        $dest = Get-InstallTargetDir $rootDir $projVal
        if ($isExisting) {
            $infoBanner.BackColor = [System.Drawing.Color]::FromArgb(239, 246, 255)
            $infoLbl.ForeColor = [System.Drawing.Color]::FromArgb(30, 64, 175)
            $infoLbl.Text = "Installation existante detectee ($dest) : parametres pre-remplis, mots de passe et donnees conserves."
        } else {
            $infoBanner.BackColor = [System.Drawing.Color]::FromArgb(241, 245, 249)
            $infoLbl.ForeColor = [System.Drawing.Color]::FromArgb(51, 65, 85)
            $infoLbl.Text = "Nouvelle installation dans : $dest"
        }
    }
    & $updateBanner $initProj $existingDetected

    # Panneau champs principaux
    $mainPanel = New-Object System.Windows.Forms.Panel
    $mainPanel.Location = New-Object System.Drawing.Point(18, 122)
    $mainPanel.Size = New-Object System.Drawing.Size(674, 338)
    $mainPanel.BackColor = [System.Drawing.Color]::White
    $mainPanel.BorderStyle = "FixedSingle"
    $form.Controls.Add($mainPanel)

    function Add-Lbl([System.Windows.Forms.Control]$parent, [string]$txt, [int]$x, [int]$y) {
        $l = New-Object System.Windows.Forms.Label
        $l.Text = $txt
        $l.Location = New-Object System.Drawing.Point($x, $y)
        $l.AutoSize = $true
        $parent.Controls.Add($l)
        return $l
    }

    [void](Add-Lbl $mainPanel "Nom de l'entreprise *" 16 14)
    $txtOrg = New-Object System.Windows.Forms.TextBox
    $txtOrg.Location = New-Object System.Drawing.Point(210, 11)
    $txtOrg.Size = New-Object System.Drawing.Size(446, 24)
    $txtOrg.Text = $initOrg
    $mainPanel.Controls.Add($txtOrg)

    [void](Add-Lbl $mainPanel "Email administrateur *" 16 48)
    $txtEmail = New-Object System.Windows.Forms.TextBox
    $txtEmail.Location = New-Object System.Drawing.Point(210, 45)
    $txtEmail.Size = New-Object System.Drawing.Size(446, 24)
    $txtEmail.Text = $initEmail
    $mainPanel.Controls.Add($txtEmail)

    [void](Add-Lbl $mainPanel "Formule IA *" 16 84)
    $rbOpenAi = New-Object System.Windows.Forms.RadioButton
    $rbOpenAi.Text = "Local + IA en ligne (OpenAI)"
    $rbOpenAi.Location = New-Object System.Drawing.Point(210, 82)
    $rbOpenAi.AutoSize = $true
    $rbOpenAi.Checked = ($initAi -ne "ollama")
    $mainPanel.Controls.Add($rbOpenAi)

    $rbOllama = New-Object System.Windows.Forms.RadioButton
    $rbOllama.Text = "Local souverain (Ollama GPU)"
    $rbOllama.Location = New-Object System.Drawing.Point(440, 82)
    $rbOllama.AutoSize = $true
    $rbOllama.Checked = ($initAi -eq "ollama")
    $mainPanel.Controls.Add($rbOllama)

    # Sous-panneau OpenAI
    $pnlOpenAi = New-Object System.Windows.Forms.Panel
    $pnlOpenAi.Location = New-Object System.Drawing.Point(10, 110)
    $pnlOpenAi.Size = New-Object System.Drawing.Size(650, 62)
    $mainPanel.Controls.Add($pnlOpenAi)

    [void](Add-Lbl $pnlOpenAi "Cle API OpenAI" 6 8)
    $txtOpenAi = New-Object System.Windows.Forms.TextBox
    $txtOpenAi.Location = New-Object System.Drawing.Point(200, 5)
    $txtOpenAi.Size = New-Object System.Drawing.Size(356, 24)
    $txtOpenAi.UseSystemPasswordChar = $true
    $txtOpenAi.Text = $initOpenAi
    $pnlOpenAi.Controls.Add($txtOpenAi)

    $chkShowOpenAi = New-Object System.Windows.Forms.CheckBox
    $chkShowOpenAi.Text = "Afficher"
    $chkShowOpenAi.Location = New-Object System.Drawing.Point(566, 7)
    $chkShowOpenAi.AutoSize = $true
    $pnlOpenAi.Controls.Add($chkShowOpenAi)

    $lblOpenAiHint = Add-Lbl $pnlOpenAi "Optionnel maintenant (sans cle, seul le Decodage P10 fonctionne jusqu'a saisie dans .env.local)." 200 35
    $lblOpenAiHint.ForeColor = [System.Drawing.Color]::FromArgb(100, 116, 139)
    $lblOpenAiHint.Font = New-Object System.Drawing.Font("Segoe UI", 8.2)

    # Sous-panneau Ollama
    $pnlOllama = New-Object System.Windows.Forms.Panel
    $pnlOllama.Location = New-Object System.Drawing.Point(10, 110)
    $pnlOllama.Size = New-Object System.Drawing.Size(650, 62)
    $mainPanel.Controls.Add($pnlOllama)

    [void](Add-Lbl $pnlOllama "URL serveur Ollama *" 6 6)
    $txtOllamaUrl = New-Object System.Windows.Forms.TextBox
    $txtOllamaUrl.Location = New-Object System.Drawing.Point(200, 3)
    $txtOllamaUrl.Size = New-Object System.Drawing.Size(446, 24)
    $txtOllamaUrl.Text = $initOllamaUrl
    $pnlOllama.Controls.Add($txtOllamaUrl)

    [void](Add-Lbl $pnlOllama "Cle API Ollama (optionnelle)" 6 37)
    $txtOllamaKey = New-Object System.Windows.Forms.TextBox
    $txtOllamaKey.Location = New-Object System.Drawing.Point(200, 34)
    $txtOllamaKey.Size = New-Object System.Drawing.Size(446, 24)
    $txtOllamaKey.UseSystemPasswordChar = $true
    $txtOllamaKey.Text = $initOllamaKey
    $pnlOllama.Controls.Add($txtOllamaKey)

    $pnlOpenAi.Visible = $rbOpenAi.Checked
    $pnlOllama.Visible = $rbOllama.Checked

    [void](Add-Lbl $mainPanel "Jeton de licence TCI1" 16 182)
    $txtToken = New-Object System.Windows.Forms.TextBox
    $txtToken.Location = New-Object System.Drawing.Point(210, 178)
    $txtToken.Size = New-Object System.Drawing.Size(446, 54)
    $txtToken.Multiline = $true
    $txtToken.ScrollBars = "Vertical"
    $txtToken.Font = New-Object System.Drawing.Font("Consolas", 8.5)
    $txtToken.Text = $initToken
    $mainPanel.Controls.Add($txtToken)

    $lblTokenPreview = New-Object System.Windows.Forms.Label
    $lblTokenPreview.Location = New-Object System.Drawing.Point(210, 236)
    $lblTokenPreview.Size = New-Object System.Drawing.Size(446, 30)
    $lblTokenPreview.Font = New-Object System.Drawing.Font("Segoe UI", 8.5)
    $mainPanel.Controls.Add($lblTokenPreview)

    $lblBoxBadge = New-Object System.Windows.Forms.Label
    $lblBoxBadge.Location = New-Object System.Drawing.Point(16, 274)
    $lblBoxBadge.Size = New-Object System.Drawing.Size(506, 22)
    $lblBoxBadge.Font = New-Object System.Drawing.Font("Segoe UI", 9, [System.Drawing.FontStyle]::Bold)
    $lblBoxBadge.ForeColor = [System.Drawing.Color]::FromArgb(30, 41, 59)
    $lblBoxBadge.Text = "Identifiant boitier (BOX_ID) : $initBox"
    $mainPanel.Controls.Add($lblBoxBadge)

    $btnCopyBox = New-Object System.Windows.Forms.Button
    $btnCopyBox.Text = "Copier BOX_ID"
    $btnCopyBox.Location = New-Object System.Drawing.Point(536, 270)
    $btnCopyBox.Size = New-Object System.Drawing.Size(120, 26)
    $btnCopyBox.FlatStyle = "Flat"
    $btnCopyBox.BackColor = [System.Drawing.Color]::FromArgb(241, 245, 249)
    $mainPanel.Controls.Add($btnCopyBox)

    $chkAdvanced = New-Object System.Windows.Forms.CheckBox
    $chkAdvanced.Text = "Afficher les options avancees (BOX_ID, Adresse, Telephone, Port, Instance)"
    $chkAdvanced.Location = New-Object System.Drawing.Point(16, 306)
    $chkAdvanced.AutoSize = $true
    $mainPanel.Controls.Add($chkAdvanced)

    # Panneau options avancees (replie par defaut)
    $advPanel = New-Object System.Windows.Forms.Panel
    $advPanel.Location = New-Object System.Drawing.Point(18, 466)
    $advPanel.Size = New-Object System.Drawing.Size(674, 168)
    $advPanel.BackColor = [System.Drawing.Color]::White
    $advPanel.BorderStyle = "FixedSingle"
    $advPanel.Visible = $false
    $form.Controls.Add($advPanel)

    [void](Add-Lbl $advPanel "Boitier (BOX_ID) *" 16 14)
    $txtBox = New-Object System.Windows.Forms.TextBox
    $txtBox.Location = New-Object System.Drawing.Point(210, 11)
    $txtBox.Size = New-Object System.Drawing.Size(356, 24)
    $txtBox.Text = $initBox
    $advPanel.Controls.Add($txtBox)

    $btnBoxAuto = New-Object System.Windows.Forms.Button
    $btnBoxAuto.Text = "Auto"
    $btnBoxAuto.Location = New-Object System.Drawing.Point(574, 10)
    $btnBoxAuto.Size = New-Object System.Drawing.Size(82, 25)
    $btnBoxAuto.FlatStyle = "Flat"
    $advPanel.Controls.Add($btnBoxAuto)

    [void](Add-Lbl $advPanel "Adresse" 16 48)
    $txtAddr = New-Object System.Windows.Forms.TextBox
    $txtAddr.Location = New-Object System.Drawing.Point(210, 45)
    $txtAddr.Size = New-Object System.Drawing.Size(210, 24)
    $txtAddr.Text = $initAddr
    $advPanel.Controls.Add($txtAddr)

    [void](Add-Lbl $advPanel "Tel" 432 48)
    $txtPhone = New-Object System.Windows.Forms.TextBox
    $txtPhone.Location = New-Object System.Drawing.Point(466, 45)
    $txtPhone.Size = New-Object System.Drawing.Size(190, 24)
    $txtPhone.Text = $initPhone
    $advPanel.Controls.Add($txtPhone)

    [void](Add-Lbl $advPanel "Port HTTP local *" 16 82)
    $txtPort = New-Object System.Windows.Forms.TextBox
    $txtPort.Location = New-Object System.Drawing.Point(210, 79)
    $txtPort.Size = New-Object System.Drawing.Size(96, 24)
    $txtPort.Text = $initPort
    $advPanel.Controls.Add($txtPort)

    [void](Add-Lbl $advPanel "Instance Docker *" 326 82)
    $txtProject = New-Object System.Windows.Forms.TextBox
    $txtProject.Location = New-Object System.Drawing.Point(446, 79)
    $txtProject.Size = New-Object System.Drawing.Size(210, 24)
    $txtProject.Text = $initProj
    $advPanel.Controls.Add($txtProject)

    [void](Add-Lbl $advPanel "Cle publique Ed25519 *" 16 116)
    $txtPubKey = New-Object System.Windows.Forms.TextBox
    $txtPubKey.Location = New-Object System.Drawing.Point(210, 113)
    $txtPubKey.Size = New-Object System.Drawing.Size(356, 24)
    $txtPubKey.Text = $initPubKey
    $advPanel.Controls.Add($txtPubKey)

    $btnDemoKey = New-Object System.Windows.Forms.Button
    $btnDemoKey.Text = "Mode Demo"
    $btnDemoKey.Location = New-Object System.Drawing.Point(574, 112)
    $btnDemoKey.Size = New-Object System.Drawing.Size(82, 25)
    $btnDemoKey.FlatStyle = "Flat"
    $advPanel.Controls.Add($btnDemoKey)

    $lblPubInfo = Add-Lbl $advPanel "" 210 140
    $lblPubInfo.Font = New-Object System.Drawing.Font("Segoe UI", 8.2)
    if ($initPubKey) {
        $lblPubInfo.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $lblPubInfo.Text = "Cle publique editeur Ed25519 integree dans ce kit."
    } else {
        $lblPubInfo.ForeColor = [System.Drawing.Color]::FromArgb(180, 83, 9)
        $lblPubInfo.Text = "Aucune cle publique embarquee : collez-la ci-dessus ou cliquez sur Mode Demo."
    }

    # Barre inferieure
    $footerPanel = New-Object System.Windows.Forms.Panel
    $footerPanel.Location = New-Object System.Drawing.Point(18, 468)
    $footerPanel.Size = New-Object System.Drawing.Size(674, 52)
    $form.Controls.Add($footerPanel)

    $lblUrlPreview = New-Object System.Windows.Forms.Label
    $lblUrlPreview.Location = New-Object System.Drawing.Point(0, 16)
    $lblUrlPreview.Size = New-Object System.Drawing.Size(350, 22)
    $lblUrlPreview.ForeColor = [System.Drawing.Color]::FromArgb(71, 85, 105)
    $lblUrlPreview.Text = "Acces apres installation : http://localhost:$initPort"
    $footerPanel.Controls.Add($lblUrlPreview)

    $btnCancel = New-Object System.Windows.Forms.Button
    $btnCancel.Text = "Annuler"
    $btnCancel.Location = New-Object System.Drawing.Point(378, 8)
    $btnCancel.Size = New-Object System.Drawing.Size(110, 36)
    $btnCancel.FlatStyle = "Flat"
    $btnCancel.BackColor = [System.Drawing.Color]::White
    $footerPanel.Controls.Add($btnCancel)

    $btnLaunch = New-Object System.Windows.Forms.Button
    $btnLaunch.Text = "Lancer l'installation"
    $btnLaunch.Location = New-Object System.Drawing.Point(498, 8)
    $btnLaunch.Size = New-Object System.Drawing.Size(176, 36)
    $btnLaunch.BackColor = [System.Drawing.Color]::FromArgb(37, 99, 235)
    $btnLaunch.ForeColor = [System.Drawing.Color]::White
    $btnLaunch.Font = New-Object System.Drawing.Font("Segoe UI", 9.5, [System.Drawing.FontStyle]::Bold)
    $btnLaunch.FlatStyle = "Flat"
    $footerPanel.Controls.Add($btnLaunch)

    # Evenements interactifs
    $setBoxValue = {
        param([string]$newVal, [bool]$keepManualState)
        $uiState.SyncingBox = $true
        $txtBox.Text = $newVal
        $lblBoxBadge.Text = "Identifiant boitier (BOX_ID) : $newVal"
        $uiState.SyncingBox = $false
        if (-not $keepManualState) {
            $uiState.BoxIdManual = $false
        }
    }

    $rbOpenAi.Add_CheckedChanged({
        $pnlOpenAi.Visible = $rbOpenAi.Checked
        $pnlOllama.Visible = $rbOllama.Checked
    })
    $chkShowOpenAi.Add_CheckedChanged({
        $txtOpenAi.UseSystemPasswordChar = (-not $chkShowOpenAi.Checked)
    })

    $txtOrg.Add_TextChanged({
        if (-not $uiState.BoxIdManual -and -not $uiState.BoxLockedByToken) {
            & $setBoxValue (ConvertTo-BoxSlug $txtOrg.Text) $false
        }
    })

    $txtBox.Add_TextChanged({
        if (-not $uiState.SyncingBox) {
            $uiState.BoxIdManual = $true
            $lblBoxBadge.Text = "Identifiant boitier (BOX_ID) : $($txtBox.Text.Trim())"
        }
    })

    $btnBoxAuto.Add_Click({
        $uiState.BoxLockedByToken = $false
        & $setBoxValue (ConvertTo-BoxSlug $txtOrg.Text) $false
    })

    $btnCopyBox.Add_Click({
        $val = $txtBox.Text.Trim()
        if ($val) {
            [System.Windows.Forms.Clipboard]::SetText($val)
            $lblBoxBadge.Text = "Identifiant boitier (BOX_ID) : $val (copie !)"
        }
    })

    $refreshTokenPreview = {
        $rawTok = $txtToken.Text
        if ([string]::IsNullOrWhiteSpace($rawTok)) {
            $uiState.BoxLockedByToken = $false
            $lblTokenPreview.ForeColor = [System.Drawing.Color]::FromArgb(100, 116, 139)
            $lblTokenPreview.Text = "Optionnel : vous pouvez aussi coller un jeton TCI1 plus tard dans Mon organisation."
            return
        }
        $parsed = Parse-TciLicenseToken $rawTok
        if ($parsed.Valid) {
            $lblTokenPreview.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
            $lblTokenPreview.Text = $parsed.Summary
            if ($parsed.Payload.boxId -and $parsed.Payload.boxId -ne "*") {
                $uiState.BoxLockedByToken = $true
                & $setBoxValue ([string]$parsed.Payload.boxId) $true
            }
            if ([string]::IsNullOrWhiteSpace($txtOrg.Text) -and $parsed.Payload.organizationName) {
                $txtOrg.Text = [string]$parsed.Payload.organizationName
            }
        } else {
            $uiState.BoxLockedByToken = $false
            $lblTokenPreview.ForeColor = [System.Drawing.Color]::FromArgb(185, 28, 28)
            $lblTokenPreview.Text = $parsed.Error
        }
    }
    $txtToken.Add_TextChanged($refreshTokenPreview)
    & $refreshTokenPreview

    $chkAdvanced.Add_CheckedChanged({
        $advPanel.Visible = $chkAdvanced.Checked
        if ($chkAdvanced.Checked) {
            $footerPanel.Top = 640
            $form.ClientSize = New-Object System.Drawing.Size(710, 702)
        } else {
            $footerPanel.Top = 468
            $form.ClientSize = New-Object System.Drawing.Size(710, 530)
        }
    })

    $txtPort.Add_TextChanged({
        $lblUrlPreview.Text = "Acces apres installation : http://localhost:$($txtPort.Text.Trim())"
    })

    $txtProject.Add_Leave({
        $pName = $txtProject.Text.Trim()
        if ($pName) {
            $candEnv = Join-Path (Get-InstallTargetDir $rootDir $pName) ".env.local"
            & $updateBanner $pName (Test-Path -LiteralPath $candEnv)
        }
    })

    $btnDemoKey.Add_Click({
        $txtPubKey.Text = "MCowBQYDK2VwAyEAUDscHKOh0aetNUIVtgMBxnO8/M7pInDiFsU9PjOAiLo="
        $uiState.BoxLockedByToken = $true
        & $setBoxValue "box-local-dz" $true
        $txtToken.Text = "TCI1.eyJsaWNlbnNlSWQiOiJMSUMtREVNTy1MT0NBTC1EWiIsImJveElkIjoiYm94LWxvY2FsLWR6Iiwib3JnYW5pemF0aW9uTmFtZSI6IkVudHJlcHJpc2UgTG9jYWxlIERaIiwicGxhbk5hbWUiOiJMaWNlbmNlIExvY2FsZSBQb3N0ZSBEWiIsIm1heFVzZXJzIjoxMCwibW9udGhseVF1b3RhIjoxMDAwMCwiaXNzdWVkQXQiOiIyMDI2LTAxLTAxIiwiZXhwaXJlc0F0IjoiMjAzMC0xMi0zMSIsImdyYWNlRGF5cyI6MzY1fQ.C7OElO_VEzG2EflFrVkMxwrkbWR56Hb6LZuqwUpUoEx1Zn2-0ew8e2mt8uRaFeypJ_oWtyZFhPt9SYdF92xqCg"
        if ([string]::IsNullOrWhiteSpace($txtOrg.Text)) { $txtOrg.Text = "Entreprise Demo DZ" }
        $lblPubInfo.ForeColor = [System.Drawing.Color]::FromArgb(180, 83, 9)
        $lblPubInfo.Text = "Mode Demo applique (a remplacer avant facturation client)."
    })

    $btnCancel.Add_Click({
        $uiState.Result = $null
        $form.DialogResult = [System.Windows.Forms.DialogResult]::Cancel
        $form.Close()
    })

    $btnLaunch.Add_Click({
        $orgVal = $txtOrg.Text.Trim()
        $emailVal = $txtEmail.Text.Trim().ToLowerInvariant()
        $boxVal = $txtBox.Text.Trim()
        $addrVal = $txtAddr.Text.Trim()
        $phoneVal = $txtPhone.Text.Trim()
        $portVal = $txtPort.Text.Trim()
        $projVal = $txtProject.Text.Trim()
        $pubVal = $txtPubKey.Text.Trim()
        $tokRaw = $txtToken.Text
        $aiVal = if ($rbOllama.Checked) { "ollama" } else { "openai" }
        $openAiVal = $txtOpenAi.Text.Trim()
        $ollamaUrlVal = $txtOllamaUrl.Text.Trim()
        $ollamaKeyVal = $txtOllamaKey.Text.Trim()

        if ([string]::IsNullOrWhiteSpace($orgVal)) {
            [System.Windows.Forms.MessageBox]::Show("Veuillez saisir le nom de l'entreprise.", "Champ requis", "OK", "Warning") | Out-Null
            return
        }
        if ($emailVal -notmatch '^[^@\s]+@[^@\s]+\.[^@\s]+$') {
            [System.Windows.Forms.MessageBox]::Show("Veuillez saisir un email administrateur valide.", "Champ requis", "OK", "Warning") | Out-Null
            return
        }
        if ($boxVal -notmatch '^[a-zA-Z0-9._-]+$') {
            $chkAdvanced.Checked = $true
            [System.Windows.Forms.MessageBox]::Show("BOX_ID invalide (lettres, chiffres, '.', '_' et '-' uniquement).", "Options avancees", "OK", "Warning") | Out-Null
            return
        }
        $portNum = 0
        if (-not [int]::TryParse($portVal, [ref]$portNum) -or $portNum -lt 1024 -or $portNum -gt 65535) {
            $chkAdvanced.Checked = $true
            [System.Windows.Forms.MessageBox]::Show("Le port HTTP doit etre un entier entre 1024 et 65535.", "Options avancees", "OK", "Warning") | Out-Null
            return
        }
        if ($projVal -notmatch '^[a-z0-9][a-z0-9_-]{1,31}$') {
            $chkAdvanced.Checked = $true
            [System.Windows.Forms.MessageBox]::Show("Nom d'instance invalide (2 a 32 caracteres minuscules, chiffres, '-' ou '_').", "Options avancees", "OK", "Warning") | Out-Null
            return
        }
        if ($aiVal -eq "ollama" -and [string]::IsNullOrWhiteSpace($ollamaUrlVal)) {
            [System.Windows.Forms.MessageBox]::Show("Veuillez saisir l'URL du serveur Ollama.", "Champ requis", "OK", "Warning") | Out-Null
            return
        }
        $cleanTok = ""
        if (-not [string]::IsNullOrWhiteSpace($tokRaw)) {
            $parsed = Parse-TciLicenseToken $tokRaw
            if (-not $parsed.Valid) {
                [System.Windows.Forms.MessageBox]::Show($parsed.Error, "Jeton de licence invalide", "OK", "Warning") | Out-Null
                return
            }
            $cleanTok = $parsed.CleanToken
        }
        if ([string]::IsNullOrWhiteSpace($pubVal)) {
            $chkAdvanced.Checked = $true
            [System.Windows.Forms.MessageBox]::Show("Aucune cle publique Ed25519 n'est configuree. Ouvrez 'Options avancees' pour coller la cle ou utiliser Mode Demo.", "Cle publique manquante", "OK", "Warning") | Out-Null
            return
        }

        $uiState.Result = @{
            ORG_NAME           = $orgVal
            ORG_EMAIL          = $emailVal
            ORG_ADDRESS        = if ($addrVal) { $addrVal } else { "Alger, Algerie" }
            ORG_PHONE          = if ($phoneVal) { $phoneVal } else { "+21321000000" }
            BOX_ID             = $boxVal
            AI_PROVIDER        = $aiVal
            OPENAI_API_KEY     = $openAiVal
            OLLAMA_BASE_URL    = $ollamaUrlVal
            OLLAMA_API_KEY     = $ollamaKeyVal
            LICENSE_PUBLIC_KEY = $pubVal
            LICENSE_TOKEN      = $cleanTok
            APP_PORT           = "$portNum"
            PROJECT_NAME       = $projVal
        }
        $form.DialogResult = [System.Windows.Forms.DialogResult]::OK
        $form.Close()
    })

    $form.Add_Shown({
        $form.TopMost = $true
        $form.Activate()
        $form.TopMost = $false
    })

    [void]$form.ShowDialog()
    return $uiState.Result
}

# ------------------------------------------------------------
#  Pre-phase : Chargement du modele et formulaire graphique
# ------------------------------------------------------------
$userRoot = $env:USERPROFILE.TrimEnd('\')
if ($TargetUserProfile -and (Test-Path -LiteralPath $TargetUserProfile)) {
    $userRoot = $TargetUserProfile.TrimEnd('\')
}
$zipPath = Join-Path -Path $PSScriptRoot -ChildPath "tci-local.zip"
if ($userRoot -ine $env:USERPROFILE.TrimEnd('\')) {
    Write-Host "Profil Windows cible (avant elevation UAC) : $userRoot" -ForegroundColor Cyan
}

if (-not (Test-Path -LiteralPath $zipPath)) {
    Write-Host "ERREUR : tci-local.zip introuvable a cote de Installer-TCI.bat." -ForegroundColor Red
    pause
    exit 1
}

$tplInfo = Read-TemplateFromZip $zipPath
$defaultProjectName = if ($tplInfo.Map["PROJECT_NAME"]) { $tplInfo.Map["PROJECT_NAME"].Trim() } else { "tci-local" }
$defaultTargetDir = Get-InstallTargetDir $userRoot $defaultProjectName
$defaultEnvPath = Join-Path $defaultTargetDir ".env.local"
$existingDetected = Test-Path -LiteralPath $defaultEnvPath

$initialValues = @{}
foreach ($k in $tplInfo.Map.Keys) {
    $initialValues[$k] = $tplInfo.Map[$k]
}
if ($existingDetected) {
    $existingMap = Read-EnvMapFromFile $defaultEnvPath
    foreach ($k in @("ORG_NAME", "ORG_EMAIL", "ORG_ADDRESS", "ORG_PHONE", "BOX_ID", "AI_PROVIDER", "OPENAI_API_KEY", "OLLAMA_BASE_URL", "OLLAMA_API_KEY", "LICENSE_PUBLIC_KEY", "LICENSE_TOKEN", "APP_PORT", "PROJECT_NAME")) {
        if ($existingMap.ContainsKey($k) -and -not [string]::IsNullOrWhiteSpace($existingMap[$k])) {
            $initialValues[$k] = $existingMap[$k]
        }
    }
}

$guiCompleted = $false
$configuredProjectName = $defaultProjectName

if (-not $NoGui) {
    $guiOpened = $false
    $formValues = $null
    try {
        $formValues = Show-TciSetupForm $initialValues $userRoot $existingDetected
        $guiOpened = $true
    } catch {
        Write-Warning "Interface graphique indisponible ($($_.Exception.Message)). Poursuite en mode console."
    }

    if ($guiOpened -and $null -eq $formValues) {
        Write-Host "Installation annulee par l'utilisateur." -ForegroundColor Yellow
        exit 0
    }

    if ($null -ne $formValues) {
        $guiCompleted = $true
        $configuredProjectName = $formValues["PROJECT_NAME"]
        $preTargetPath = Get-InstallTargetDir $userRoot $configuredProjectName
        if (-not (Test-Path -LiteralPath $preTargetPath)) {
            New-Item -ItemType Directory -Force -Path $preTargetPath | Out-Null
        }
        $preEnvPath = Join-Path $preTargetPath ".env.local"
        if (-not (Test-Path -LiteralPath $preEnvPath)) {
            $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
            [System.IO.File]::WriteAllText($preEnvPath, ($tplInfo.Text.Replace("`r`n", "`n").TrimEnd("`n") + "`n"), $utf8NoBom)
        }
        foreach ($requiredKey in @("ORG_NAME", "ORG_EMAIL", "ORG_ADDRESS", "ORG_PHONE", "BOX_ID", "AI_PROVIDER", "LICENSE_PUBLIC_KEY", "APP_PORT", "PROJECT_NAME")) {
            Set-EnvValue $preEnvPath $requiredKey $formValues[$requiredKey]
        }
        foreach ($optionalKey in @("OPENAI_API_KEY", "OLLAMA_BASE_URL", "OLLAMA_API_KEY", "LICENSE_TOKEN")) {
            if (-not [string]::IsNullOrWhiteSpace($formValues[$optionalKey])) {
                Set-EnvValue $preEnvPath $optionalKey $formValues[$optionalKey]
            }
        }
        Write-Host "Parametres enregistres dans $preEnvPath" -ForegroundColor Green
    }
}

# ------------------------------------------------------------
#  Phase 1 : Verification / Installation de WSL Ubuntu
# ------------------------------------------------------------
Write-Section "[1/5] Verification de l'environnement Linux (WSL Ubuntu)"

if (-not (Test-WslUbuntuReady)) {
    $listStr = Clean-WslOutput (wsl -l -q 2>&1)
    if ($listStr -notmatch "Ubuntu") {
        Write-Host "WSL Ubuntu n'est pas installe. Installation en cours..." -ForegroundColor Yellow
        wsl --install -d Ubuntu --no-launch
    }
    if (-not (Test-WslUbuntuReady)) {
        Show-RedemarrageRequis
    }
}
Write-Host "WSL Ubuntu detecte et pret." -ForegroundColor Green

# ------------------------------------------------------------
#  Phase 2 : Extraction de tci-local.zip & Configuration hybride
# ------------------------------------------------------------
Write-Section "[2/5] Extraction des sources TCI et configuration"

$isCustomProject = (-not [string]::IsNullOrWhiteSpace($configuredProjectName) -and $configuredProjectName -ne "tci-local")
$installFolderName = if ($isCustomProject) { "TCI-Local-$configuredProjectName" } else { "TCI-Local" }
$targetPath = Join-Path -Path $userRoot -ChildPath $installFolderName

Write-Host "Decompression de $zipPath vers $targetPath ..."
if (-not (Test-Path -LiteralPath $targetPath)) {
    New-Item -ItemType Directory -Force -Path $targetPath | Out-Null
}
foreach ($dossierCode in @("backend", "frontend", "search-service")) {
    $chemin = Join-Path $targetPath $dossierCode
    if (Test-Path -LiteralPath $chemin) {
        Remove-Item -LiteralPath $chemin -Recurse -Force
    }
}
Expand-Archive -Path $zipPath -DestinationPath $targetPath -Force
Write-Host "Extraction terminee." -ForegroundColor Green

$composeInTarget = Join-Path $targetPath "docker-compose.local.yml"
$templateInTarget = Join-Path $targetPath ".env.client.template"
$envInTarget = Join-Path $targetPath ".env.local"
if (-not (Test-Path -LiteralPath $composeInTarget)) {
    Write-Host "ERREUR : docker-compose.local.yml absent de tci-local.zip." -ForegroundColor Red
    pause
    exit 1
}
if (-not (Test-Path -LiteralPath $envInTarget)) {
    if (-not (Test-Path -LiteralPath $templateInTarget)) {
        Write-Host "ERREUR : .env.client.template absent de tci-local.zip." -ForegroundColor Red
        pause
        exit 1
    }
    Copy-Item -LiteralPath $templateInTarget -Destination $envInTarget
    Write-Host "Fichier .env.local cree depuis .env.client.template." -ForegroundColor Green
}

foreach ($tool in @("sauvegarder.bat", "restaurer.bat", "desinstaller.bat")) {
    $src = Join-Path $PSScriptRoot $tool
    if (Test-Path -LiteralPath $src) {
        Copy-Item -LiteralPath $src -Destination (Join-Path $targetPath $tool) -Force
    }
}

$linuxPath = (wsl -d Ubuntu -e wslpath -a "$targetPath" 2>$null | Select-Object -First 1)
if (-not $linuxPath) {
    Write-Host "ERREUR : impossible de convertir $targetPath en chemin WSL." -ForegroundColor Red
    pause
    exit 1
}
$linuxPath = $linuxPath.Trim()

# Generation automatique des secrets uniques du poste (jamais embarques dans le zip)
$pgPasswordGenerated = $false
if (-not (Get-EnvValue $envInTarget "POSTGRES_PASSWORD")) {
    Set-EnvValue $envInTarget "POSTGRES_PASSWORD" (New-RandomString 24)
    $pgPasswordGenerated = $true
    Write-Host "Mot de passe PostgreSQL local genere pour ce poste." -ForegroundColor Green
}
if (-not (Get-EnvValue $envInTarget "JWT_SECRET")) {
    $bytes = New-Object byte[] 48
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $jwtSecret = [Convert]::ToBase64String($bytes).Replace('+', '-').Replace('/', '_').Replace('=', '')
    Set-EnvValue $envInTarget "JWT_SECRET" $jwtSecret
    Write-Host "Cle JWT HS256 generee pour ce poste." -ForegroundColor Green
}
if (-not (Get-EnvValue $envInTarget "ORG_PASSWORD")) {
    Set-EnvValue $envInTarget "ORG_PASSWORD" (New-RandomString 12)
    Write-Host "Mot de passe initial administrateur genere pour ce poste." -ForegroundColor Green
}
if (-not (Get-EnvValue $envInTarget "BOX_ID")) {
    $hexBytes = New-Object byte[] 4
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($hexBytes)
    $hexSuffix = ($hexBytes | ForEach-Object { $_.ToString("x2") }) -join ""
    Set-EnvValue $envInTarget "BOX_ID" "box-tci-$hexSuffix"
    Write-Host "Identifiant boitier genere : box-tci-$hexSuffix" -ForegroundColor Green
}

# Assistant interactif uniquement pour les champs non pre-remplis
$orgName = Get-EnvValue $envInTarget "ORG_NAME"
if (-not $orgName) {
    $inputName = Read-Host "Nom de l'entreprise [Entreprise DZ]"
    $orgName = if ($inputName.Trim()) { $inputName.Trim() } else { "Entreprise DZ" }
    Set-EnvValue $envInTarget "ORG_NAME" $orgName
}

$orgEmail = Get-EnvValue $envInTarget "ORG_EMAIL"
if (-not $orgEmail) {
    $inputEmail = Read-Host "Email du compte administrateur [admin@local.dz]"
    $orgEmail = if ($inputEmail.Trim()) { $inputEmail.Trim().ToLowerInvariant() } else { "admin@local.dz" }
    Set-EnvValue $envInTarget "ORG_EMAIL" $orgEmail
}

$aiProvider = Get-EnvValue $envInTarget "AI_PROVIDER"
if (-not $aiProvider) {
    Write-Host ""
    Write-Host "Choix de la formule IA :" -ForegroundColor Yellow
    Write-Host "  [1] Local + IA en ligne (OpenAI - PC standard, seules les designations sortent)"
    Write-Host "  [2] Local souverain (Ollama - machine GPU LAN ou serveur GPU en Algerie)"
    $choice = Read-Host "Votre choix [1]"
    if ($choice -eq "2") {
        $aiProvider = "ollama"
    } else {
        $aiProvider = "openai"
    }
    Set-EnvValue $envInTarget "AI_PROVIDER" $aiProvider
}

if ($aiProvider -eq "openai") {
    $openAiKey = Get-EnvValue $envInTarget "OPENAI_API_KEY"
    if (-not $openAiKey) {
        if (-not $guiCompleted) {
            $openAiKey = (Read-Host "Cle API OpenAI (sk-proj-... ou Entree pour configurer plus tard dans .env.local)").Trim()
            if ($openAiKey) {
                Set-EnvValue $envInTarget "OPENAI_API_KEY" $openAiKey
            }
        }
        if (-not $openAiKey) {
            Write-Warning "OPENAI_API_KEY vide : le Decodage fonctionnera, mais la Recherche IA attendra la cle dans .env.local."
        }
    }
} elseif ($aiProvider -eq "ollama") {
    $ollamaUrl = Get-EnvValue $envInTarget "OLLAMA_BASE_URL"
    if (-not $ollamaUrl) {
        $defaultIp = Get-WindowsHostIpForWsl
        $defaultUrl = if ($defaultIp -eq "host.docker.internal") { "http://host.docker.internal:11434" } else { "http://${defaultIp}:11434" }
        $inputUrl = Read-Host "URL du serveur Ollama [$defaultUrl]"
        $ollamaUrl = if ($inputUrl.Trim()) { $inputUrl.Trim() } else { $defaultUrl }
        Set-EnvValue $envInTarget "OLLAMA_BASE_URL" $ollamaUrl
    }
    $ollamaApiKey = Get-EnvValue $envInTarget "OLLAMA_API_KEY"
    if (-not $ollamaApiKey -and (-not $guiCompleted) -and $ollamaUrl -notmatch '127\.0\.0\.1|localhost|host\.docker\.internal|192\.168\.|10\.|172\.') {
        $inputOllamaKey = (Read-Host "Cle API Ollama (Bearer, Entree si aucune)").Trim()
        if ($inputOllamaKey) {
            Set-EnvValue $envInTarget "OLLAMA_API_KEY" $inputOllamaKey
        }
    }
}

$licensePubKey = Get-EnvValue $envInTarget "LICENSE_PUBLIC_KEY"
while (-not $licensePubKey) {
    Write-Host ""
    Write-Host "Cle publique de licence Ed25519 (LICENSE_PUBLIC_KEY) requise pour demarrer le backend." -ForegroundColor Yellow
    $inputPub = (Read-Host "Collez la cle publique Ed25519 (ou tapez DEMO pour une licence de demonstration immediate)").Trim()
    if ($inputPub -ieq "DEMO") {
        $licensePubKey = "MCowBQYDK2VwAyEAUDscHKOh0aetNUIVtgMBxnO8/M7pInDiFsU9PjOAiLo="
        Set-EnvValue $envInTarget "LICENSE_PUBLIC_KEY" $licensePubKey
        Set-EnvValue $envInTarget "BOX_ID" "box-local-dz"
        if (-not (Get-EnvValue $envInTarget "LICENSE_TOKEN")) {
            $demoToken = "TCI1.eyJsaWNlbnNlSWQiOiJMSUMtREVNTy1MT0NBTC1EWiIsImJveElkIjoiYm94LWxvY2FsLWR6Iiwib3JnYW5pemF0aW9uTmFtZSI6IkVudHJlcHJpc2UgTG9jYWxlIERaIiwicGxhbk5hbWUiOiJMaWNlbmNlIExvY2FsZSBQb3N0ZSBEWiIsIm1heFVzZXJzIjoxMCwibW9udGhseVF1b3RhIjoxMDAwMCwiaXNzdWVkQXQiOiIyMDI2LTAxLTAxIiwiZXhwaXJlc0F0IjoiMjAzMC0xMi0zMSIsImdyYWNlRGF5cyI6MzY1fQ.C7OElO_VEzG2EflFrVkMxwrkbWR56Hb6LZuqwUpUoEx1Zn2-0ew8e2mt8uRaFeypJ_oWtyZFhPt9SYdF92xqCg"
            Set-EnvValue $envInTarget "LICENSE_TOKEN" $demoToken
        }
        Write-Warning "Licence de demonstration (BOX_ID=box-local-dz) appliquee. Remplacez-la par votre cle de production avant facturation."
    } elseif ($inputPub) {
        $licensePubKey = $inputPub
        Set-EnvValue $envInTarget "LICENSE_PUBLIC_KEY" $licensePubKey
    }
}

$licenseToken = Get-EnvValue $envInTarget "LICENSE_TOKEN"
if (-not $licenseToken -and (-not $guiCompleted)) {
    $inputTok = (Read-Host "Jeton de licence TCI1... (Entree pour l'activer ensuite dans Mon organisation)").Trim()
    if ($inputTok) {
        Set-EnvValue $envInTarget "LICENSE_TOKEN" $inputTok
    }
}

$appPort = Get-EnvValue $envInTarget "APP_PORT"
if (-not $appPort) { $appPort = "8088" }
$projectName = Get-EnvValue $envInTarget "PROJECT_NAME"
if (-not $projectName) { $projectName = "tci-local" }
$orgPassword = Get-EnvValue $envInTarget "ORG_PASSWORD"
$boxId = Get-EnvValue $envInTarget "BOX_ID"
$appUrl = "http://localhost:$appPort"
$lanIp = Get-LanIpAddress
$lanUrl = if ($lanIp -ne "localhost") { "http://${lanIp}:$appPort" } else { $appUrl }

# ------------------------------------------------------------
#  Phase 3 : Installation de Docker dans WSL Ubuntu
# ------------------------------------------------------------
$contenuScriptDocker = @'
#!/bin/bash
set -u
export DEBIAN_FRONTEND=noninteractive
JOURNAL="$(dirname "$0")/install-docker.log"
: > "$JOURNAL"

echo 'Acquire::ForceIPv4 "true";' > /etc/apt/apt.conf.d/99tci-force-ipv4
echo 'DPkg::Lock::Timeout "300";' > /etc/apt/apt.conf.d/99tci-lock-timeout

essayer() {
    local tentative
    for tentative in 1 2 3; do
        echo "--- $* (tentative $tentative) ---" >> "$JOURNAL"
        if "$@" >> "$JOURNAL" 2>&1; then
            return 0
        fi
        echo "  Tentative $tentative echouee, nouvel essai dans 15 secondes..."
        sleep 15
    done
    return 1
}

echo "Mise a jour de la liste des paquets..."
essayer apt-get update || { echo "ECHEC : mise a jour des paquets (apt-get update)"; exit 1; }

echo "Installation de curl..."
essayer apt-get install -y curl ca-certificates || { echo "ECHEC : installation de curl"; exit 1; }

echo "Telechargement du script officiel Docker..."
essayer curl -fsSL https://get.docker.com -o /tmp/get-docker.sh || { echo "ECHEC : telechargement de get.docker.com"; exit 1; }

echo "Installation de Docker (3 a 5 minutes)..."
essayer sh /tmp/get-docker.sh || { echo "ECHEC : installation de Docker"; exit 1; }

command -v docker >/dev/null || { echo "ECHEC : docker introuvable apres installation"; exit 1; }
echo "Docker installe : $(docker --version)"
'@

Write-Section "[3/5] Installation de Docker dans WSL Ubuntu"
Write-Host "(Cette etape peut prendre 3 a 5 minutes la premiere fois.)"

$dockerCheck = Clean-WslOutput (wsl -u root -d Ubuntu -e bash -c "command -v docker >/dev/null && echo installed || echo missing" 2>&1)
if ($dockerCheck -match "installed") {
    Write-Host "Docker deja installe dans WSL." -ForegroundColor Green
} else {
    Write-Host "Installation de Docker via get.docker.com ..."
    $scriptDocker = Join-Path $targetPath "installer-docker.sh"
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText($scriptDocker, $contenuScriptDocker.Replace("`r`n", "`n"), $utf8NoBom)
    wsl -u root -d Ubuntu -e bash -c "bash '$linuxPath/installer-docker.sh' 2>&1" | Out-Host

    if ($LASTEXITCODE -ne 0) {
        Write-Host ""
        Write-Host "ERREUR : L'installation de Docker a echoue." -ForegroundColor Red
        Write-Host "Dernieres lignes du journal ($targetPath\install-docker.log) :" -ForegroundColor Yellow
        wsl -u root -d Ubuntu -e bash -c "tail -n 25 '$linuxPath/install-docker.log' 2>&1" | Out-Host
        pause
        exit 1
    }
    Write-Host "Docker installe." -ForegroundColor Green

    Write-Host "Activation de systemd dans WSL..."
    wsl -u root -d Ubuntu -e bash -c "printf '[boot]\nsystemd=true\n' > /etc/wsl.conf" 2>&1 | Out-Null

    Write-Host "Redemarrage de WSL pour appliquer systemd..."
    wsl --shutdown
    Start-Sleep -Seconds 3
    wsl -d Ubuntu -u root -e echo "restarted" 2>&1 | Out-Null
}

$daemonCheck = Clean-WslOutput (wsl -u root -d Ubuntu -e bash -c "docker info >/dev/null 2>&1 && echo up || echo down" 2>&1)
if ($daemonCheck -match "down") {
    Write-Host "Demarrage du daemon Docker..."
    wsl -u root -d Ubuntu -e bash -c "service docker start" 2>&1 | Out-Null
    Start-Sleep -Seconds 3
}

# Prioriser les plugins Docker natifs d'Ubuntu si Docker Desktop monte des liens WSL incompatibles
$pluginSetupCmd = "if [ -x /usr/libexec/docker/cli-plugins/docker-compose ] || [ -x /usr/libexec/docker/cli-plugins/docker-buildx ]; then mkdir -p /root/.tci-docker-cfg/cli-plugins && rm -f /root/.tci-docker-cfg/cli-plugins/* && ([ -x /usr/libexec/docker/cli-plugins/docker-compose ] && ln -sf /usr/libexec/docker/cli-plugins/docker-compose /root/.tci-docker-cfg/cli-plugins/docker-compose || true) && ([ -x /usr/libexec/docker/cli-plugins/docker-buildx ] && ln -sf /usr/libexec/docker/cli-plugins/docker-buildx /root/.tci-docker-cfg/cli-plugins/docker-buildx || true); fi"
wsl -u root -d Ubuntu -e bash -c $pluginSetupCmd 2>&1 | Out-Null

if ($pgPasswordGenerated) {
    $volName = "${projectName}-app-data"
    $volCheck = Clean-WslOutput (wsl -u root -d Ubuntu -e bash -c "docker volume inspect '$volName' >/dev/null 2>&1 && echo exists || echo missing" 2>&1)
    if ($volCheck -match "exists") {
        Write-Host ""
        Write-Warning "Le volume Docker '$volName' existe deja avec un autre mot de passe PostgreSQL (installation precedente)."
        Write-Host "Conserver ce volume avec un nouveau .env.local provoque 'password authentication failed for user postgres'." -ForegroundColor Yellow
        $resetVol = Read-Host "Reinitialiser le volume '$volName' pour repartir a zero ? (O/N) [N]"
        if ($resetVol -match '^[OoYy]') {
            Write-Host "Reinitialisation du volume '$volName'..." -ForegroundColor Yellow
            wsl -u root -d Ubuntu -e bash -c "cd '$linuxPath' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '$projectName' -f docker-compose.local.yml --env-file .env.local down >/dev/null 2>&1 || true; docker volume rm -f '$volName' >/dev/null 2>&1" | Out-Host
        } else {
            Write-Host "Installation annulee pour proteger les donnees existantes dans '$volName'." -ForegroundColor Red
            Write-Host "Utilisez un PROJECT_NAME distinct (ex: -ProjectName tci-test -AppPort 8089) ou restaurez l'ancien .env.local." -ForegroundColor Yellow
            pause
            exit 1
        }
    }
}

# ------------------------------------------------------------
#  Phase 4 : Build et lancement de la stack TCI Edition Locale
# ------------------------------------------------------------
Write-Section "[4/5] Build et lancement de TCI Edition Locale"
Write-Host "(Le premier build peut prendre 10 a 20 minutes.)"

$composeCmd = "cd '$linuxPath' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '$projectName' -f docker-compose.local.yml --env-file .env.local up -d --build 2>&1"
wsl -u root -d Ubuntu -e bash -c $composeCmd | Out-Host

if ($LASTEXITCODE -ne 0) {
    Write-Host ""
    Write-Host "ERREUR : Le build ou le demarrage a echoue." -ForegroundColor Red
    Write-Host "Verifiez .env.local dans $targetPath et relancez Installer-TCI.bat." -ForegroundColor Yellow
    pause
    exit 1
}
Write-Host "Les 4 conteneurs TCI sont en cours d'execution." -ForegroundColor Green

Write-Host ""
Write-Host "Configuration du pare-feu Windows pour l'acces reseau local (Port $appPort)..."
$ruleName = if ($isCustomProject) { "TCI ($projectName) - Acces Reseau Local (Port $appPort)" } else { "TCI - Acces Reseau Local (Port $appPort)" }
$ruleCheck = Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
if (-not $ruleCheck) {
    New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -LocalPort $appPort -Protocol TCP -Action Allow -Profile Any | Out-Null
    Write-Host "Regle de pare-feu ajoutee (Port $appPort)." -ForegroundColor Green
} else {
    Write-Host "La regle de pare-feu existe deja." -ForegroundColor Green
}

# ------------------------------------------------------------
#  Phase 5 : Ancre WSL2, raccourcis Bureau, demarrage auto
# ------------------------------------------------------------
Write-Section "[5/5] Creation des raccourcis et du demarrage automatique"

if ($userRoot -ieq $env:USERPROFILE.TrimEnd('\')) {
    $desktopPath = [Environment]::GetFolderPath("Desktop")
    $startupDir = [Environment]::GetFolderPath("Startup")
} else {
    $desktopCandidates = @(
        (Join-Path $userRoot "OneDrive\Desktop"),
        (Join-Path $userRoot "OneDrive\Bureau"),
        (Join-Path $userRoot "Desktop")
    )
    $desktopPath = ($desktopCandidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1)
    if (-not $desktopPath) {
        $desktopPath = Join-Path $userRoot "Desktop"
        New-Item -ItemType Directory -Force -Path $desktopPath | Out-Null
    }
    $startupDir = Join-Path $userRoot "AppData\Roaming\Microsoft\Windows\Start Menu\Programs\Startup"
    if (-not (Test-Path -LiteralPath $startupDir)) {
        New-Item -ItemType Directory -Force -Path $startupDir | Out-Null
    }
}

$servicePath = Join-Path $targetPath "tci-service.ps1"
$serviceContent = @"
param([ValidateSet("start","stop")][string]`$Action = "start")
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
`$OutputEncoding = [System.Text.Encoding]::UTF8

`$linuxPath   = '$linuxPath'
`$projectName = '$projectName'
`$marker      = 'tci-wsl-anchor-$projectName'

function Get-Anchor {
    Get-CimInstance Win32_Process -Filter "Name='wsl.exe'" -ErrorAction SilentlyContinue |
        Where-Object { `$_.CommandLine -like "*`$marker*" }
}

if (`$Action -eq "start") {
    if (-not (Get-Anchor)) {
        Start-Process wsl -ArgumentList '-d','Ubuntu','-u','root','-e','sh','-c','"sleep infinity # tci-wsl-anchor-$projectName"' -WindowStyle Hidden
        Start-Sleep -Seconds 3
    }
    wsl -u root -d Ubuntu -e bash -c 'docker info >/dev/null 2>&1 || /usr/sbin/service docker start >/dev/null 2>&1; i=0; while ! docker info >/dev/null 2>&1 && [ `$i -lt 15 ]; do sleep 1; i=`$((i+1)); done'
    wsl -u root -d Ubuntu -e bash -c "cd '`$linuxPath' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '`$projectName' -f docker-compose.local.yml --env-file .env.local up -d"
} else {
    wsl -u root -d Ubuntu -e bash -c "cd '`$linuxPath' && if [ -d /root/.tci-docker-cfg/cli-plugins ]; then export DOCKER_CONFIG=/root/.tci-docker-cfg; fi && docker compose -p '`$projectName' -f docker-compose.local.yml --env-file .env.local stop"
    Get-Anchor | ForEach-Object { Stop-Process -Id `$_.ProcessId -Force -ErrorAction SilentlyContinue }
}
"@
$utf8Bom = [System.Text.UTF8Encoding]::new($true)
[System.IO.File]::WriteAllText($servicePath, $serviceContent.Replace("`r`n", "`n").Replace("`n", "`r`n"), $utf8Bom)

$startShortcutName = if ($isCustomProject) { "Demarrer-TCI-$projectName.bat" } else { "Demarrer-TCI.bat" }
$stopShortcutName  = if ($isCustomProject) { "Arreter-TCI-$projectName.bat" } else { "Arreter-TCI.bat" }
$startupVbsName    = if ($isCustomProject) { "TCI-Demarrage-$projectName.vbs" } else { "TCI-Demarrage.vbs" }

$launcherPath = Join-Path -Path $desktopPath -ChildPath $startShortcutName
$launcherContent = @"
@echo off
title TCI - Demarrage
echo.
echo ============================================
echo          Demarrage de TCI (Intradia)
echo ============================================
echo.
echo Reveil des services Docker dans WSL...
powershell -NoProfile -ExecutionPolicy Bypass -File "$servicePath" -Action start
echo.
echo Attente du demarrage complet (20 secondes)...
timeout /t 20 /nobreak >nul
echo.
echo Ouverture du navigateur...
start $appUrl
echo.
echo TCI est pret a l'usage.
pause
"@
Set-Content -Path $launcherPath -Value $launcherContent -Encoding ASCII
Write-Host "Raccourci '$startShortcutName' cree sur le Bureau." -ForegroundColor Green

$stopPath = Join-Path -Path $desktopPath -ChildPath $stopShortcutName
$stopContent = @"
@echo off
title TCI - Arret
echo.
echo ============================================
echo            Arret de TCI (Intradia)
echo ============================================
echo.
echo Vos donnees et votre licence sont conservees.
echo Pour redemarrer, double-cliquez sur "$startShortcutName".
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "$servicePath" -Action stop
echo.
echo TCI est arrete.
pause
"@
Set-Content -Path $stopPath -Value $stopContent -Encoding ASCII
Write-Host "Raccourci '$stopShortcutName' cree sur le Bureau." -ForegroundColor Green

$autoStart = Join-Path $startupDir $startupVbsName
$autoContent = @"
' Demarre TCI Edition Locale en arriere-plan a l'ouverture de session Windows.
CreateObject("WScript.Shell").Run "powershell -NoProfile -ExecutionPolicy Bypass -File ""$servicePath"" -Action start", 0, False
"@
Set-Content -Path $autoStart -Value $autoContent -Encoding ASCII
Write-Host "Demarrage automatique installe ($startupVbsName)." -ForegroundColor Green

Start-Process powershell -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$servicePath`" -Action start" -WindowStyle Hidden

$credPath = Join-Path $targetPath "IDENTIFIANTS.txt"
$credContent = @"
TCI (Intradia) Edition Locale - Identifiants du poste
======================================================

Adresse locale   : $appUrl
Adresse LAN      : $lanUrl
Organisation     : $orgName
Boitier (BOX_ID) : $boxId
Formule IA       : $aiProvider

Compte Administrateur Organisation :
  Email / Identifiant : $orgEmail
  Mot de passe        : $orgPassword

Ce mot de passe est genere uniquement pour ce poste et enregistre dans :
  $envInTarget

Maintenance :
  Sauvegarde      : $targetPath\sauvegarder.bat
  Restauration    : $targetPath\restaurer.bat
  Desinstallation : $targetPath\desinstaller.bat
"@
[System.IO.File]::WriteAllText($credPath, $credContent.Replace("`r`n", "`n").Replace("`n", "`r`n"), [System.Text.UTF8Encoding]::new($false))

Write-Host ""
Write-Host "=============================================" -ForegroundColor Green
Write-Host "  INSTALLATION TCI TERMINEE AVEC SUCCES !" -ForegroundColor Green
Write-Host "=============================================" -ForegroundColor Green
Write-Host "  Poste local : $appUrl"
Write-Host "  Reseau LAN  : $lanUrl"
Write-Host "  BOX_ID      : $boxId"
Write-Host "  Email admin : $orgEmail"
Write-Host "  Mot de passe: $orgPassword"
Write-Host "  Fiche       : $credPath"
Write-Host ""

Show-Popup "Installation TCI terminee.`n`nPoste local : $appUrl`nReseau LAN : $lanUrl`nBOX_ID : $boxId`n`nEmail : $orgEmail`nMot de passe : $orgPassword`n`nCes identifiants sont aussi enregistres dans :`n$credPath" "TCI - Vos identifiants de connexion"

Start-Sleep -Seconds 3
Start-Process $appUrl
