# Procédure complète d'installation de TCI (Intradia) sur un poste client

Guide de référence pour préparer, facturer, livrer, installer et maintenir **TCI Édition Locale** chez un client (Windows 10/11 via WSL2 Ubuntu + Docker natif, ou Linux natif).

---

## 1. Préparation commerciale & sécurité IA (côté éditeur)

### A. Verrouillage des coûts OpenAI (Formule « Local + IA en ligne »)
1. Dans `platform.openai.com`, créez **un Projet dédié par client** avec une clé `sk-proj-...` exclusive.
2. Définissez un **Hard Limit mensuel/total** en USD adapté au pack acheté par le client : aucune fuite ou manipulation locale ne peut dépasser votre budget.

### B. Génération de la clé maîtresse Ed25519 et des jetons `TCI1` (via formulaire graphique)
1. Double-cliquez sur **`install-client\editeur\Generer-Licence.bat`** :
   - Au premier lancement, cliquez sur **Initialiser la clé** : votre paire maîtresse Ed25519 est créée dans `%USERPROFILE%\.tci-editeur\` (`master-ed25519.key` protégée par ACL Windows, à sauvegarder hors-ligne, et `master-ed25519.pub`).
2. Pour chaque nouveau client ou chaque recharge :
   - Saisissez le **Nom de l'entreprise** (ex. `MedImportExport` → `BOX_ID` auto-dérivé en `box-medimportexport`, modifiable),
   - Choisissez le **Pack de crédits** (`50`, `200`, `500`, `2000`, personnalisé ou illimité), la durée de validité et cliquez sur **Générer le jeton TCI1** :
     - le jeton est signé, vérifié par Ed25519, copié dans le presse-papiers et consigné dans `%USERPROFILE%\.tci-editeur\registre-licences.csv` ;
     - si l'ID licence est laissé vide, un identifiant horodaté unique (`LIC-YYYYMMDD-HHmmss`) est généré automatiquement (anti-rejeu assuré à chaque recharge).
   - **Barème appliqué en profil `local`** : Décodage P10 DGD = `0 crédit` (inclus dans le socle annuel), Recherche IA unitaire = `2 crédits`, Batch = `1 crédit / article`.
   - *(Équivalent CLI toujours disponible via `java scripts/GenerateLicense.java --gen-keys` / `--sign`.)*

---

## 2. Création du livrable client unique (`TCI-Installation.zip`)

- **Méthode recommandée — ZIP universel en 1 double-clic** :
  Double-cliquez sur **`install-client\editeur\Construire-Zip.bat`** (ou exécutez `install-client\documentation\construire_package.ps1`).
  - L'archive `TCI-Installation.zip` est créée sur le Bureau avec la **clé publique maîtresse Ed25519 déjà intégrée** (zéro clé publique à saisir chez le client, zéro secret embarqué).
- **Alternative — Archive pré-configurée dédiée en CLI** :
  ```powershell
  powershell -ExecutionPolicy Bypass -File install-client\documentation\construire_package.ps1 `
    -ClientSlug "medimportexport" `
    -OrgName "MedImportExport" `
    -OrgEmail "admin@medimportexport.dz" `
    -BoxId "box-medimportexport" `
    -AiProvider "openai" `
    -OpenAiApiKey "sk-proj-..." `
    -LicenseToken "TCI1...."
  ```
  *(Les secrets internes du poste `POSTGRES_PASSWORD`, `JWT_SECRET` et `ORG_PASSWORD` restent toujours générés aléatoirement sur le poste client.)*

---

## 3. Déroulement sur le poste client (Windows 10/11)

1. Décompresser `TCI-Installation.zip` dans `C:\TCI` ou sur le Bureau.
2. Double-cliquer sur **`Installer-TCI.bat`** et accepter l'élévation UAC.
3. Un **formulaire graphique** s'ouvre immédiatement :
   - **4 champs essentiels** : Nom de l'entreprise (`BOX_ID` `box-<slug>` généré et copiable en 1 clic), Email administrateur, Formule IA (OpenAI + clé API ou Ollama GPU + URL), Jeton `TCI1` *(optionnel ; synchronise `BOX_ID` et affiche un résumé de validité)*.
   - **Section « Options avancées » repliée** : `BOX_ID`, Adresse, Téléphone, Port HTTP (`8088`), Nom d'instance (`tci-local`).
   - En cas de mise à jour sur un poste déjà installé, `.env.local` pré-remplit le formulaire tout en conservant mots de passe et base de données.
4. Cliquer sur **Lancer l'installation** — les 5 phases s'enchaînent automatiquement :
   - **`[1/5]`** Vérification / installation de WSL Ubuntu (les paramètres saisis sont déjà sauvegardés avant un éventuel redémarrage Windows).
   - **`[2/5]`** Extraction vers `%USERPROFILE%\TCI-Local` (ou `TCI-Local-<instance>`), génération de `POSTGRES_PASSWORD`, `JWT_SECRET`, `ORG_PASSWORD`.
   - **`[3/5]`** Installation de Docker natif dans WSL Ubuntu (`Acquire::ForceIPv4=true`, journal `install-docker.log`, activation `systemd`).
   - **`[4/5]`** Build et lancement des 4 conteneurs (`docker compose -f docker-compose.local.yml --env-file .env.local up -d --build`) + ouverture du pare-feu TCP sur `APP_PORT`.
   - **`[5/5]`** Installation de l'ancre WSL2 (`tci-service.ps1`), des raccourcis Bureau `Demarrer-TCI.bat` / `Arreter-TCI.bat`, du démarrage automatique `TCI-Demarrage.vbs` et création de `IDENTIFIANTS.txt`.

---

## 4. Vérifications post-installation

1. Vérifier que les 4 conteneurs sont actifs (`Up` / `healthy`) :
   ```powershell
   wsl -u root -d Ubuntu -e bash -c "docker ps"
   ```
2. Se connecter avec le compte de `IDENTIFIANTS.txt` sur `http://localhost:8088`.
3. Aller dans **Mon organisation** : vérifier l'état de la licence, la jauge de crédits (`totalQuota`) et tester le décodage P10 (`0` crédit) puis une recherche IA (`2` crédits).
4. Vérifier `sauvegarder.bat` (génère `backups\tci_backup_<date>\database.sql`).

### Précaution : tester l'installeur sur le PC développeur

Si une autre pile locale `tci-local` tourne déjà sur ce PC (port `8088` et volume `tci-local-app-data`), générez le package de test avec un **`PROJECT_NAME` et un `APP_PORT` distincts** pour éviter un conflit de port ou de mot de passe PostgreSQL sur le volume existant :

```powershell
powershell -ExecutionPolicy Bypass -File install-client\documentation\construire_package.ps1 `
  -ClientSlug "test-poste" -ProjectName "tci-test" -AppPort "8089"
```
