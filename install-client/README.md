# Kit d'installation client TCI (Intradia) — Édition Locale

Ce dossier regroupe tout le nécessaire pour livrer et installer **TCI (Intradia) Édition Locale** chez un client (PC Windows 10/11 via WSL2 Ubuntu + Docker, ou Linux natif), sur le modèle éprouvé du kit `frida/install-notaire`.

> **Procédure complète** : [documentation/PROCEDURE_INSTALLATION_POSTE.md](documentation/PROCEDURE_INSTALLATION_POSTE.md)

## Organisation

- `editeur/` : outils graphiques côté éditeur sans ligne de commande :
  - `Generer-Licence.bat` / `Generer-Licence.ps1` : initialise la clé maîtresse Ed25519 dans `%USERPROFILE%\.tci-editeur\` (hors Git), génère et vérifie les jetons `TCI1` (préréglages `50 / 200 / 500 / 2000 / Personnalisé / Illimité`), copie en 1 clic et alimente `registre-licences.csv`.
  - `Construire-Zip.bat` : double-clic pour produire `TCI-Installation.zip` sur le Bureau avec la clé publique maîtresse déjà injectée.
- `windows/` : installateur client automatisé Windows 10/11 (`Installer-TCI.bat`, `Installer-TCI.ps1` avec formulaire graphique WinForms au démarrage, pré-remplissage lors des mises à jour), maintenance (`sauvegarder.bat`, `restaurer.bat`, `desinstaller.bat`), modèle `.env.client.template` et notice client (`LISEZMOI.txt`).
- `linux/` : déploiement Linux natif (`deploy-linux.sh`, `INSTALLATION_LINUX.md`).
- `documentation/` : générateur d'archive livrable (`construire_package.ps1`) et procédure complète terrain (`PROCEDURE_INSTALLATION_POSTE.md`).

## Workflow recommandé (1 seul ZIP générique + formulaires graphiques)

1. **Côté éditeur — Générer les licences en double-cliquant sur `install-client\editeur\Generer-Licence.bat`** :
   - Au 1er lancement, initialisez la clé maîtresse Ed25519 (stockée dans `%USERPROFILE%\.tci-editeur\`, à sauvegarder hors-ligne).
   - Pour chaque client, saisissez le nom (ex. `MedImportExport` → `BOX_ID` `box-medimportexport` généré automatiquement), choisissez le pack, cliquez sur **Générer le jeton TCI1**.
2. **Construire l'unique archive universelle `TCI-Installation.zip`** :
   - Double-cliquez sur `install-client\editeur\Construire-Zip.bat` (ou lancez `install-client\documentation\construire_package.ps1`).
   - La clé publique maîtresse Ed25519 est automatiquement intégrée dans le ZIP ; aucune clé privée ni aucun secret client n'est embarqué.
3. **Sur le poste client — Double-cliquer sur `Installer-TCI.bat`** :
   - Un formulaire graphique demande le nom, l'email, la formule IA (+ clé/URL) et le jeton `TCI1` (avec section **Options avancées** repliée : `BOX_ID`, adresse, téléphone, port `8088`, nom d'instance).
   - Après validation, l'installation WSL2 + Docker démarre automatiquement sans autre interruption.

## Alternative CLI : archive pré-configurée par client

Vous pouvez toujours pré-remplir une archive dédiée en ligne de commande :
```powershell
powershell -ExecutionPolicy Bypass -File install-client\documentation\construire_package.ps1 `
  -ClientSlug "transitaire-alger" `
  -OrgName "Transitaire Alger SARL" `
  -OrgEmail "admin@transitaire-alger.dz" `
  -BoxId "box-transitaire-alger" `
  -AiProvider "openai" `
  -OpenAiApiKey "sk-proj-..." `
  -LicenseToken "TCI1...."
```
*(Si `-LicensePublicKey` est omis, la clé publique maîtresse de `%USERPROFILE%\.tci-editeur\master-ed25519.pub` est utilisée automatiquement.)*
