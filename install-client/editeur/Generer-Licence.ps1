# =====================================================================
#   TCI (Intradia) - Generateur de Licences Ed25519 (Cote Editeur)
#   Coffre hors Git : %USERPROFILE%\.tci-editeur\
# =====================================================================
param(
    [switch]$InitMasterKey,
    [switch]$Force
)

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Stop"

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$genJava = Join-Path $repoRoot "scripts\GenerateLicense.java"
$pkgScript = Join-Path $repoRoot "install-client\documentation\construire_package.ps1"

$vaultDir = Join-Path $env:USERPROFILE ".tci-editeur"
$privPath = Join-Path $vaultDir "master-ed25519.key"
$pubPath = Join-Path $vaultDir "master-ed25519.pub"
$csvPath = Join-Path $vaultDir "registre-licences.csv"

if (-not (Test-Path -LiteralPath $genJava)) {
    throw "Script GenerateLicense.java introuvable : $genJava"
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

function ConvertTo-CsvField([string]$value) {
    if ($null -eq $value) { return '""' }
    $clean = $value -replace "`r?`n", " "
    $escaped = $clean.Replace('"', '""')
    return "`"$escaped`""
}

function Assert-JavaAvailable {
    if (-not (Get-Command java -ErrorAction SilentlyContinue)) {
        throw "Java (JDK 21+) introuvable dans PATH. Installez un JDK avant de generer des licences Ed25519."
    }
}

function Initialize-MasterKeyPair([bool]$forceOverwrite) {
    Assert-JavaAvailable
    if (-not (Test-Path -LiteralPath $vaultDir)) {
        New-Item -ItemType Directory -Path $vaultDir -Force | Out-Null
    }
    if ((Test-Path -LiteralPath $privPath) -and (Test-Path -LiteralPath $pubPath) -and (-not $forceOverwrite)) {
        $existingPub = (Get-Content -LiteralPath $pubPath -Raw -Encoding UTF8).Trim()
        return @{
            AlreadyExists = $true
            PublicKey = $existingPub
        }
    }

    $keysOut = (& java $genJava --gen-keys) -join "`n"
    if ($LASTEXITCODE -ne 0) {
        throw "Echec de generation Ed25519 via GenerateLicense.java."
    }
    $pub = (($keysOut -split "`r?`n" | Where-Object { $_ -match '^LICENSE_PUBLIC_KEY=' } | Select-Object -First 1) -replace '^LICENSE_PUBLIC_KEY=', '').Trim()
    $priv = (($keysOut -split "`r?`n" | Where-Object { $_ -match '^TCI_LICENSE_PRIVATE_KEY=' } | Select-Object -First 1) -replace '^TCI_LICENSE_PRIVATE_KEY=', '').Trim()
    if ([string]::IsNullOrWhiteSpace($pub) -or [string]::IsNullOrWhiteSpace($priv)) {
        throw "Sortie inattendue de --gen-keys : impossible d'extraire la paire de cles."
    }

    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText($privPath, $priv + "`n", $utf8NoBom)
    [System.IO.File]::WriteAllText($pubPath, $pub + "`n", $utf8NoBom)

    try {
        & icacls $privPath /inheritance:r /grant:r "$($env:USERNAME):(R,W)" 2>&1 | Out-Null
    } catch {
        Write-Warning "Impossible d'appliquer icacls sur $privPath : $($_.Exception.Message)"
    }

    return @{
        AlreadyExists = $false
        PublicKey = $pub
    }
}

function Append-LicenseRegistry(
    [string]$licenseId,
    [string]$orgName,
    [string]$boxId,
    [string]$planName,
    [string]$quotaMode,
    [string]$totalQuotaValue,
    [string]$maxUsers,
    [string]$expiresAt,
    [string]$graceDays
) {
    if (-not (Test-Path -LiteralPath $vaultDir)) {
        New-Item -ItemType Directory -Path $vaultDir -Force | Out-Null
    }
    $utf8Bom = [System.Text.UTF8Encoding]::new($true)
    if (-not (Test-Path -LiteralPath $csvPath)) {
        $header = "DateEmission;LicenseId;Organisation;BoxId;Plan;QuotaMode;TotalQuota;MaxUsers;DateExpiration;JoursGrace`r`n"
        [System.IO.File]::WriteAllText($csvPath, $header, $utf8Bom)
    }
    $nowStr = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
    $fields = @(
        (ConvertTo-CsvField $nowStr),
        (ConvertTo-CsvField $licenseId),
        (ConvertTo-CsvField $orgName),
        (ConvertTo-CsvField $boxId),
        (ConvertTo-CsvField $planName),
        (ConvertTo-CsvField $quotaMode),
        (ConvertTo-CsvField $totalQuotaValue),
        (ConvertTo-CsvField $maxUsers),
        (ConvertTo-CsvField $expiresAt),
        (ConvertTo-CsvField $graceDays)
    )
    $row = ($fields -join ";") + "`r`n"
    [System.IO.File]::AppendAllText($csvPath, $row, $utf8Bom)
}

if ($InitMasterKey) {
    $res = Initialize-MasterKeyPair $Force.IsPresent
    Write-Output "VAULT_DIR=$vaultDir"
    Write-Output "PUBLIC_KEY_FILE=$pubPath"
    Write-Output "ALREADY_EXISTS=$($res.AlreadyExists)"
    Write-Output "LICENSE_PUBLIC_KEY=$($res.PublicKey)"
    exit 0
}

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()

$uiState = @{
    BoxIdManual = $false
    PlanManual = $false
    SyncingBox = $false
    SyncingPlan = $false
    LastToken = ""
}

$form = New-Object System.Windows.Forms.Form
$form.Text = "TCI (Intradia) - Generateur de Licences Ed25519 (Editeur)"
$form.Size = New-Object System.Drawing.Size(740, 690)
$form.MinimumSize = New-Object System.Drawing.Size(740, 690)
$form.StartPosition = "CenterScreen"
$form.FormBorderStyle = "FixedDialog"
$form.MaximizeBox = $false
$form.AutoScaleMode = "Dpi"
$form.Font = New-Object System.Drawing.Font("Segoe UI", 9.5)
$form.BackColor = [System.Drawing.Color]::FromArgb(248, 250, 252)

$headerPanel = New-Object System.Windows.Forms.Panel
$headerPanel.Location = New-Object System.Drawing.Point(0, 0)
$headerPanel.Size = New-Object System.Drawing.Size(740, 62)
$headerPanel.BackColor = [System.Drawing.Color]::FromArgb(15, 23, 42)
$form.Controls.Add($headerPanel)

$titleLbl = New-Object System.Windows.Forms.Label
$titleLbl.Text = "TCI (Intradia) - Espace Editeur de Licences Ed25519"
$titleLbl.ForeColor = [System.Drawing.Color]::White
$titleLbl.Font = New-Object System.Drawing.Font("Segoe UI", 12, [System.Drawing.FontStyle]::Bold)
$titleLbl.Location = New-Object System.Drawing.Point(18, 10)
$titleLbl.AutoSize = $true
$headerPanel.Controls.Add($titleLbl)

$subLbl = New-Object System.Windows.Forms.Label
$subLbl.Text = "Coffre local hors Git : $vaultDir"
$subLbl.ForeColor = [System.Drawing.Color]::FromArgb(148, 163, 184)
$subLbl.Location = New-Object System.Drawing.Point(20, 36)
$subLbl.AutoSize = $true
$headerPanel.Controls.Add($subLbl)

# Bandeau etat cle maitresse
$keyBanner = New-Object System.Windows.Forms.Panel
$keyBanner.Location = New-Object System.Drawing.Point(18, 74)
$keyBanner.Size = New-Object System.Drawing.Size(688, 52)
$keyBanner.BorderStyle = "FixedSingle"
$form.Controls.Add($keyBanner)

$keyStatusLbl = New-Object System.Windows.Forms.Label
$keyStatusLbl.Location = New-Object System.Drawing.Point(12, 8)
$keyStatusLbl.Size = New-Object System.Drawing.Size(410, 36)
$keyBanner.Controls.Add($keyStatusLbl)

$btnKeyAction = New-Object System.Windows.Forms.Button
$btnKeyAction.Location = New-Object System.Drawing.Point(432, 11)
$btnKeyAction.Size = New-Object System.Drawing.Size(136, 30)
$btnKeyAction.FlatStyle = "Flat"
$keyBanner.Controls.Add($btnKeyAction)

$btnOpenVault = New-Object System.Windows.Forms.Button
$btnOpenVault.Text = "Ouvrir coffre"
$btnOpenVault.Location = New-Object System.Drawing.Point(574, 11)
$btnOpenVault.Size = New-Object System.Drawing.Size(102, 30)
$btnOpenVault.FlatStyle = "Flat"
$btnOpenVault.BackColor = [System.Drawing.Color]::White
$keyBanner.Controls.Add($btnOpenVault)

# Groupbox parametres licence
$grp = New-Object System.Windows.Forms.GroupBox
$grp.Text = "Parametres de la licence client (TCI1)"
$grp.Location = New-Object System.Drawing.Point(18, 138)
$grp.Size = New-Object System.Drawing.Size(688, 256)
$grp.BackColor = [System.Drawing.Color]::White
$form.Controls.Add($grp)

function New-FieldLabel([string]$text, [int]$x, [int]$y) {
    $l = New-Object System.Windows.Forms.Label
    $l.Text = $text
    $l.Location = New-Object System.Drawing.Point($x, $y)
    $l.AutoSize = $true
    return $l
}

# Ligne 1 : Nom entreprise
$grp.Controls.Add((New-FieldLabel "Nom de l'entreprise *" 16 28))
$txtOrg = New-Object System.Windows.Forms.TextBox
$txtOrg.Location = New-Object System.Drawing.Point(185, 25)
$txtOrg.Size = New-Object System.Drawing.Size(482, 24)
$grp.Controls.Add($txtOrg)

# Ligne 2 : BOX_ID + toute machine
$grp.Controls.Add((New-FieldLabel "Boitier (BOX_ID) *" 16 64))
$txtBox = New-Object System.Windows.Forms.TextBox
$txtBox.Location = New-Object System.Drawing.Point(185, 61)
$txtBox.Size = New-Object System.Drawing.Size(320, 24)
$txtBox.Text = "box-client"
$grp.Controls.Add($txtBox)

$chkAnyBox = New-Object System.Windows.Forms.CheckBox
$chkAnyBox.Text = "Toute machine (*)"
$chkAnyBox.Location = New-Object System.Drawing.Point(516, 63)
$chkAnyBox.AutoSize = $true
$grp.Controls.Add($chkAnyBox)

# Ligne 3 : Pack de credits + quota personnalise
$grp.Controls.Add((New-FieldLabel "Pack de credits *" 16 100))
$cmbPack = New-Object System.Windows.Forms.ComboBox
$cmbPack.DropDownStyle = "DropDownList"
$cmbPack.Location = New-Object System.Drawing.Point(185, 97)
$cmbPack.Size = New-Object System.Drawing.Size(270, 24)
[void]$cmbPack.Items.AddRange(@(
    "Pack 50 credits (test)",
    "Pack 200 credits",
    "Pack 500 credits",
    "Pack 2000 credits",
    "Pack personnalise",
    "Illimite"
))
$cmbPack.SelectedIndex = 0
$grp.Controls.Add($cmbPack)

$grp.Controls.Add((New-FieldLabel "Credits :" 468 100))
$numQuota = New-Object System.Windows.Forms.NumericUpDown
$numQuota.Location = New-Object System.Drawing.Point(532, 97)
$numQuota.Size = New-Object System.Drawing.Size(135, 24)
$numQuota.Minimum = 1
$numQuota.Maximum = 1000000
$numQuota.Value = 50
$numQuota.Enabled = $false
$grp.Controls.Add($numQuota)

# Ligne 4 : Libelle du plan
$grp.Controls.Add((New-FieldLabel "Libelle du plan *" 16 136))
$txtPlan = New-Object System.Windows.Forms.TextBox
$txtPlan.Location = New-Object System.Drawing.Point(185, 133)
$txtPlan.Size = New-Object System.Drawing.Size(482, 24)
$txtPlan.Text = "Pack 50 Credits IA"
$grp.Controls.Add($txtPlan)

# Ligne 5 : Utilisateurs max, grace, expiration
$grp.Controls.Add((New-FieldLabel "Utilisateurs max" 16 174))
$numUsers = New-Object System.Windows.Forms.NumericUpDown
$numUsers.Location = New-Object System.Drawing.Point(185, 171)
$numUsers.Size = New-Object System.Drawing.Size(78, 24)
$numUsers.Minimum = 1
$numUsers.Maximum = 500
$numUsers.Value = 10
$grp.Controls.Add($numUsers)

$grp.Controls.Add((New-FieldLabel "Grace (j)" 282 174))
$numGrace = New-Object System.Windows.Forms.NumericUpDown
$numGrace.Location = New-Object System.Drawing.Point(346, 171)
$numGrace.Size = New-Object System.Drawing.Size(78, 24)
$numGrace.Minimum = 0
$numGrace.Maximum = 365
$numGrace.Value = 30
$grp.Controls.Add($numGrace)

$grp.Controls.Add((New-FieldLabel "Expiration" 442 174))
$dtExpires = New-Object System.Windows.Forms.DateTimePicker
$dtExpires.Location = New-Object System.Drawing.Point(515, 171)
$dtExpires.Size = New-Object System.Drawing.Size(152, 24)
$dtExpires.Format = [System.Windows.Forms.DateTimePickerFormat]::Custom
$dtExpires.CustomFormat = "yyyy-MM-dd"
$dtExpires.Value = (Get-Date).AddYears(1)
$grp.Controls.Add($dtExpires)

# Ligne 6 : License ID optionnel
$grp.Controls.Add((New-FieldLabel "ID licence (optionnel)" 16 212))
$txtLicId = New-Object System.Windows.Forms.TextBox
$txtLicId.Location = New-Object System.Drawing.Point(185, 209)
$txtLicId.Size = New-Object System.Drawing.Size(220, 24)
$grp.Controls.Add($txtLicId)

$licHint = New-Object System.Windows.Forms.Label
$licHint.Text = "Laisser vide = auto (LIC-YYYYMMDD-HHmmss)"
$licHint.ForeColor = [System.Drawing.Color]::FromArgb(100, 116, 139)
$licHint.Location = New-Object System.Drawing.Point(412, 212)
$licHint.AutoSize = $true
$grp.Controls.Add($licHint)

# Barre d'actions
$btnGenerate = New-Object System.Windows.Forms.Button
$btnGenerate.Text = "Generer le jeton TCI1"
$btnGenerate.Location = New-Object System.Drawing.Point(18, 408)
$btnGenerate.Size = New-Object System.Drawing.Size(200, 36)
$btnGenerate.BackColor = [System.Drawing.Color]::FromArgb(37, 99, 235)
$btnGenerate.ForeColor = [System.Drawing.Color]::White
$btnGenerate.Font = New-Object System.Drawing.Font("Segoe UI", 9.5, [System.Drawing.FontStyle]::Bold)
$btnGenerate.FlatStyle = "Flat"
$form.Controls.Add($btnGenerate)

$btnCopyToken = New-Object System.Windows.Forms.Button
$btnCopyToken.Text = "Copier le jeton"
$btnCopyToken.Location = New-Object System.Drawing.Point(228, 408)
$btnCopyToken.Size = New-Object System.Drawing.Size(130, 36)
$btnCopyToken.FlatStyle = "Flat"
$btnCopyToken.BackColor = [System.Drawing.Color]::White
$btnCopyToken.Enabled = $false
$form.Controls.Add($btnCopyToken)

$btnOpenCsv = New-Object System.Windows.Forms.Button
$btnOpenCsv.Text = "Ouvrir registre CSV"
$btnOpenCsv.Location = New-Object System.Drawing.Point(368, 408)
$btnOpenCsv.Size = New-Object System.Drawing.Size(144, 36)
$btnOpenCsv.FlatStyle = "Flat"
$btnOpenCsv.BackColor = [System.Drawing.Color]::White
$form.Controls.Add($btnOpenCsv)

$btnBuildZip = New-Object System.Windows.Forms.Button
$btnBuildZip.Text = "Construire TCI-Installation.zip"
$btnBuildZip.Location = New-Object System.Drawing.Point(522, 408)
$btnBuildZip.Size = New-Object System.Drawing.Size(184, 36)
$btnBuildZip.FlatStyle = "Flat"
$btnBuildZip.BackColor = [System.Drawing.Color]::FromArgb(15, 118, 110)
$btnBuildZip.ForeColor = [System.Drawing.Color]::White
$form.Controls.Add($btnBuildZip)

# Resultat
$lblResultStatus = New-Object System.Windows.Forms.Label
$lblResultStatus.Text = "Remplissez les informations du client puis cliquez sur 'Generer le jeton TCI1'."
$lblResultStatus.Location = New-Object System.Drawing.Point(18, 456)
$lblResultStatus.Size = New-Object System.Drawing.Size(688, 36)
$lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(71, 85, 105)
$form.Controls.Add($lblResultStatus)

$txtTokenOut = New-Object System.Windows.Forms.TextBox
$txtTokenOut.Location = New-Object System.Drawing.Point(18, 496)
$txtTokenOut.Size = New-Object System.Drawing.Size(688, 134)
$txtTokenOut.Multiline = $true
$txtTokenOut.ReadOnly = $true
$txtTokenOut.ScrollBars = "Vertical"
$txtTokenOut.Font = New-Object System.Drawing.Font("Consolas", 9.5)
$txtTokenOut.BackColor = [System.Drawing.Color]::White
$form.Controls.Add($txtTokenOut)

$refreshKeyBanner = {
    $hasKeys = (Test-Path -LiteralPath $privPath) -and (Test-Path -LiteralPath $pubPath)
    if ($hasKeys) {
        $pubVal = (Get-Content -LiteralPath $pubPath -Raw -Encoding UTF8).Trim()
        $shortPub = if ($pubVal.Length -gt 24) { $pubVal.Substring(0, 24) + "..." } else { $pubVal }
        $keyBanner.BackColor = [System.Drawing.Color]::FromArgb(236, 253, 245)
        $keyStatusLbl.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $keyStatusLbl.Text = "Cle maitresse Ed25519 active (cle privee protegee hors Git)`nCle publique : $shortPub"
        $btnKeyAction.Text = "Copier cle publique"
        $btnKeyAction.BackColor = [System.Drawing.Color]::White
        $btnKeyAction.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $btnGenerate.Enabled = $true
    } else {
        $keyBanner.BackColor = [System.Drawing.Color]::FromArgb(255, 251, 235)
        $keyStatusLbl.ForeColor = [System.Drawing.Color]::FromArgb(146, 64, 14)
        $keyStatusLbl.Text = "Aucune cle maitresse detectee dans $vaultDir.`nInitialisez la paire Ed25519 avant de signer ou construire le ZIP."
        $btnKeyAction.Text = "Initialiser la cle"
        $btnKeyAction.BackColor = [System.Drawing.Color]::FromArgb(217, 119, 6)
        $btnKeyAction.ForeColor = [System.Drawing.Color]::White
        $btnGenerate.Enabled = $false
    }
}

$btnKeyAction.Add_Click({
    if ((Test-Path -LiteralPath $privPath) -and (Test-Path -LiteralPath $pubPath)) {
        $pubVal = (Get-Content -LiteralPath $pubPath -Raw -Encoding UTF8).Trim()
        [System.Windows.Forms.Clipboard]::SetText($pubVal)
        $lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $lblResultStatus.Text = "Cle publique maitresse Ed25519 copiee dans le presse-papiers."
    } else {
        try {
            $initRes = Initialize-MasterKeyPair $false
            & $refreshKeyBanner
            $lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
            $lblResultStatus.Text = "Cle maitresse Ed25519 initialisee dans $vaultDir. Sauvegardez master-ed25519.key hors ligne !"
        } catch {
            [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, "Erreur initialisation", "OK", "Error") | Out-Null
        }
    }
})

$btnOpenVault.Add_Click({
    if (-not (Test-Path -LiteralPath $vaultDir)) {
        New-Item -ItemType Directory -Path $vaultDir -Force | Out-Null
    }
    Start-Process "explorer.exe" -ArgumentList $vaultDir
})

$txtOrg.Add_TextChanged({
    if (-not $uiState.BoxIdManual -and -not $chkAnyBox.Checked) {
        $uiState.SyncingBox = $true
        $txtBox.Text = ConvertTo-BoxSlug $txtOrg.Text
        $uiState.SyncingBox = $false
    }
})

$txtBox.Add_TextChanged({
    if (-not $uiState.SyncingBox) {
        $uiState.BoxIdManual = $true
    }
})

$chkAnyBox.Add_CheckedChanged({
    if ($chkAnyBox.Checked) {
        $uiState.SyncingBox = $true
        $txtBox.Text = "*"
        $txtBox.Enabled = $false
        $uiState.SyncingBox = $false
    } else {
        $txtBox.Enabled = $true
        $uiState.SyncingBox = $true
        $txtBox.Text = ConvertTo-BoxSlug $txtOrg.Text
        $uiState.SyncingBox = $false
        $uiState.BoxIdManual = $false
    }
})

$txtPlan.Add_TextChanged({
    if (-not $uiState.SyncingPlan) {
        $uiState.PlanManual = $true
    }
})

$updateQuotaSelection = {
    $sel = [string]$cmbPack.SelectedItem
    $numQuota.Enabled = ($sel -eq "Pack personnalise")
    $defaultPlan = $sel
    switch ($sel) {
        "Pack 50 credits (test)" { $numQuota.Value = 50; $defaultPlan = "Pack 50 Credits IA" }
        "Pack 200 credits"       { $numQuota.Value = 200; $defaultPlan = "Pack 200 Credits IA" }
        "Pack 500 credits"       { $numQuota.Value = 500; $defaultPlan = "Pack 500 Credits IA" }
        "Pack 2000 credits"      { $numQuota.Value = 2000; $defaultPlan = "Pack 2000 Credits IA" }
        "Pack personnalise"      { $defaultPlan = "Pack $($numQuota.Value) Credits IA" }
        "Illimite"               { $defaultPlan = "Licence Locale Illimitee" }
    }
    if (-not $uiState.PlanManual) {
        $uiState.SyncingPlan = $true
        $txtPlan.Text = $defaultPlan
        $uiState.SyncingPlan = $false
    }
}

$cmbPack.Add_SelectedIndexChanged($updateQuotaSelection)
$numQuota.Add_ValueChanged({
    if ($cmbPack.SelectedItem -eq "Pack personnalise" -and -not $uiState.PlanManual) {
        $uiState.SyncingPlan = $true
        $txtPlan.Text = "Pack $($numQuota.Value) Credits IA"
        $uiState.SyncingPlan = $false
    }
})

$btnGenerate.Add_Click({
    $orgVal = $txtOrg.Text.Trim()
    $boxVal = if ($chkAnyBox.Checked) { "*" } else { $txtBox.Text.Trim() }
    $planVal = $txtPlan.Text.Trim()
    $licIdVal = $txtLicId.Text.Trim()
    $expVal = $dtExpires.Value.ToString("yyyy-MM-dd")
    $usersVal = [int]$numUsers.Value
    $graceVal = [int]$numGrace.Value
    $packChoice = [string]$cmbPack.SelectedItem

    if ([string]::IsNullOrWhiteSpace($orgVal)) {
        [System.Windows.Forms.MessageBox]::Show("Veuillez saisir le nom de l'entreprise.", "Champ requis", "OK", "Warning") | Out-Null
        return
    }
    if ($boxVal -ne "*" -and ($boxVal -notmatch '^[a-zA-Z0-9._-]+$')) {
        [System.Windows.Forms.MessageBox]::Show("BOX_ID invalide (caracteres autorises : lettres, chiffres, '.', '_' et '-').", "Champ invalide", "OK", "Warning") | Out-Null
        return
    }
    if ([string]::IsNullOrWhiteSpace($planVal)) {
        [System.Windows.Forms.MessageBox]::Show("Veuillez saisir un libelle de plan.", "Champ requis", "OK", "Warning") | Out-Null
        return
    }
    if (-not (Test-Path -LiteralPath $privPath) -or -not (Test-Path -LiteralPath $pubPath)) {
        [System.Windows.Forms.MessageBox]::Show("Initialisez d'abord la cle maitresse Ed25519.", "Cle manquante", "OK", "Warning") | Out-Null
        return
    }

    try {
        Assert-JavaAvailable
        $privSecret = (Get-Content -LiteralPath $privPath -Raw -Encoding UTF8).Trim()
        $pubVal = (Get-Content -LiteralPath $pubPath -Raw -Encoding UTF8).Trim()

        $signArgs = @(
            $genJava, "--sign",
            "--private-key", $privSecret,
            "--box-id", $boxVal,
            "--org", $orgVal,
            "--plan", $planVal,
            "--max-users", "$usersVal",
            "--expires", $expVal,
            "--grace-days", "$graceVal"
        )
        $quotaMode = "UNLIMITED"
        $quotaCsv = "ILLIMITE"
        if ($packChoice -ne "Illimite") {
            $qVal = [int]$numQuota.Value
            $signArgs += @("--total-quota", "$qVal")
            $quotaMode = "PACK"
            $quotaCsv = "$qVal"
        }
        if (-not [string]::IsNullOrWhiteSpace($licIdVal)) {
            $signArgs += @("--license-id", $licIdVal)
        }

        $tok = ((& java @signArgs) -join "").Trim()
        $privSecret = $null
        if ($LASTEXITCODE -ne 0 -or -not $tok.StartsWith("TCI1.")) {
            throw "Echec lors de la signature du jeton TCI1."
        }

        $verifyOut = & java $genJava --verify --public-key $pubVal --token $tok
        if ($LASTEXITCODE -ne 0) {
            throw "La verification cryptographique du jeton genere a echoue."
        }
        $payloadLine = ($verifyOut | Where-Object { $_ -match '^Payload\s*:' } | Select-Object -First 1) -replace '^Payload\s*:\s*', ''
        $payloadObj = $payloadLine | ConvertFrom-Json
        $resolvedLicId = [string]$payloadObj.licenseId

        Append-LicenseRegistry $resolvedLicId $orgVal $boxVal $planVal $quotaMode $quotaCsv "$usersVal" $expVal "$graceVal"

        $uiState.LastToken = $tok
        $txtTokenOut.Text = $tok
        $btnCopyToken.Enabled = $true
        [System.Windows.Forms.Clipboard]::SetText($tok)

        $lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $lblResultStatus.Text = "Jeton TCI1 signe, verifie (Ed25519 OK), copie dans le presse-papiers et enregistre dans le registre CSV.`nID : $resolvedLicId | Entreprise : $orgVal | Boitier : $boxVal | Pack : $quotaCsv | Expire : $expVal"
    } catch {
        $lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(185, 28, 28)
        $lblResultStatus.Text = "Erreur : $($_.Exception.Message)"
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, "Erreur signature", "OK", "Error") | Out-Null
    }
})

$btnCopyToken.Add_Click({
    if ($uiState.LastToken) {
        [System.Windows.Forms.Clipboard]::SetText($uiState.LastToken)
        $lblResultStatus.ForeColor = [System.Drawing.Color]::FromArgb(6, 95, 70)
        $lblResultStatus.Text = "Jeton TCI1 copie a nouveau dans le presse-papiers."
    }
})

$btnOpenCsv.Add_Click({
    if (-not (Test-Path -LiteralPath $csvPath)) {
        [System.Windows.Forms.MessageBox]::Show("Aucune licence emise pour l'instant (le fichier CSV sera cree a la premiere generation).", "Registre vide", "OK", "Information") | Out-Null
        return
    }
    Start-Process $csvPath
})

$btnBuildZip.Add_Click({
    if (-not (Test-Path -LiteralPath $pkgScript)) {
        [System.Windows.Forms.MessageBox]::Show("Script introuvable : $pkgScript", "Erreur", "OK", "Error") | Out-Null
        return
    }
    Start-Process "powershell.exe" -ArgumentList "-NoExit", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$pkgScript`""
})

& $refreshKeyBanner
$form.Add_Shown({ $form.Activate() })
[void]$form.ShowDialog()
