# Guide Édition Locale TCI (On-Premise — 4 conteneurs)

Ce guide explique comment installer, configurer, sauvegarder et exploiter l'édition locale de **TCI (Intradia)** sur un poste Windows (Docker sous WSL2 Ubuntu) ou Linux, avec accès depuis le PC local (`localhost`) et les autres postes du réseau local (`LAN` HTTP).

---

## 1. Architecture en 4 conteneurs

| Service Compose | Conteneur | Rôle |
|---|---|---|
| `app-db` | `tci-local-app-db` | PostgreSQL 16 (nomenclatures DZ + UE + `local_users` + `local_batch_jobs` + `onprem_license_state`) |
| `backend` | `tci-local-backend` | API Spring Boot 3.5, authentification JWT HS256 locale, licence Ed25519 hors-ligne, bootstrap organisation |
| `search-service` | `tci-local-search-service` | Recherche IA (`ollama` / `openai` / `anthropic`) + files batch persistées en PostgreSQL |
| `frontend` | `tci-local-frontend` | Angular 20 + Nginx (`/edition.json`, polices WOFF2 locales embarquées, seul port exposé) |
| `ollama` *(optionnel, `--profile ollama`)* | `tci-local-ollama` | Serveur Ollama en conteneur (recommandé sous Linux natif ; sous Windows, préférer Ollama natif) |

En mode local (`SPRING_PROFILES_ACTIVE=local`, `AUTH_MODE=local`, `MESSAGING_MODE=http`), **Keycloak**, **RabbitMQ** et **Redis** ne sont pas utilisés ni déployés.

---

## 2. Prérequis & choix de la formule IA

Dans les deux formules ci-dessous, **tous les comptes utilisateurs, collaborateurs, mots de passe et historiques restent stockés localement** dans le PostgreSQL du client en Algérie (aucune donnée personnelle ne quitte le réseau client).

1. **Docker** (natif ou via **WSL2 Ubuntu** sur Windows).
2. **Deux formules d'exécution de la recherche IA** (configurables dans `.env.local`) :
   - **« Local + IA en ligne »** *(PC standard sans GPU dédié)* : seules les désignations de marchandises sortent vers l'API IA. Définir `AI_PROVIDER=openai` (`OPENAI_API_KEY=...`) ou `AI_PROVIDER=anthropic` (`ANTHROPIC_API_KEY=...`).
   - **« Local souverain »** : une machine GPU sur le réseau du client (rien ne sort), ou bien un serveur GPU hébergé en Algérie (`AI_PROVIDER=ollama`) :
     - **Machine GPU locale / LAN** (ex. NVIDIA ≥ 12 Go VRAM ou Mac Apple Silicon ≥ 16 Go) : installer [Ollama](https://ollama.com), exécuter `ollama pull qwen2.5:7b`, définir `OLLAMA_HOST=0.0.0.0:11434` (sous Windows + WSL2, `start.ps1 -Local` détecte automatiquement l'IP hôte Windows ; sur un autre poste du LAN, définir `OLLAMA_BASE_URL=http://<IP_POSTE_GPU>:11434`).
     - **Serveur GPU hébergé en Algérie** : définir `OLLAMA_BASE_URL=https://<SERVEUR_GPU_DZ>` et, si l'accès est protégé par jeton Bearer, `OLLAMA_API_KEY=<jeton>`.

---

## 3. Démarrage rapide

Depuis la racine du projet :

```powershell
.\start.bat -Local -Build
```

Au premier lancement :
1. Si `.env.local` n'existe pas, `start.ps1 -Local` le crée automatiquement depuis `.env.local.example`.
2. PostgreSQL applique les migrations Flyway (`V0_1` → `V45`), initialise l'organisation bootstrappée et active la licence de démonstration.
3. L'interface est accessible sur :
   - Poste local : `http://localhost:8088`
   - Autres postes du LAN (`BIND_ADDRESS=0.0.0.0`) : `http://<IP_DU_PC>:8088`

> Pour toute mise en production chez un client, modifiez impérativement `JWT_SECRET` (minimum 32 caractères aléatoires), `POSTGRES_PASSWORD`, `ORG_PASSWORD` et les clés de licence dans `.env.local`, ou générez un package client avec `install-client\documentation\construire_package.ps1`.

---

## 4. Comptes, connexion & collaborateurs

- **Connexion obligatoire** (`/auth/login`) sur toutes les routes en mode local (aucun accès anonyme).
- **Premier compte** : défini par `ORG_NAME`, `ORG_EMAIL` et `ORG_PASSWORD` dans `.env.local`.
- **Collaborateurs directs (sans SMTP)** : depuis **Mon organisation** (`/organization/account`), le propriétaire crée un collaborateur (email, prénom, nom). Un mot de passe temporaire copiable s'affiche à l'écran et le collaborateur doit obligatoirement le changer à sa première connexion (`/auth/change-password`).

---

## 5. Facturation par packs de crédits prépayés & Licences Ed25519 (`TCI1...`)

L'édition locale vérifie hors-ligne une signature Ed25519 avec la clé publique `LICENSE_PUBLIC_KEY` et applique en profil `local` le barème suivant :
- **Décodage inverse P10 DGD / HS (`/decode`, `/decode-p10`)** : **0 crédit** (inclus dans le socle annuel, utilisable même lorsque le pack IA est épuisé).
- **Recherche IA unitaire** : **2 crédits**.
- **Recherche par lots (Batch)** : **1 crédit par article**.

Deux modes de quota sont supportés dans `TCI1` :
- `--total-quota <N>` *(recommandé)* : **pack prépayé cumulé** sur toute la durée du pack (jauge et relevé CSV dans **Mon organisation**, réinitialisation propre uniquement lors de l'activation d'un nouveau `--license-id`, protection anti-rejeu contre la réutilisation d'anciennes clés).
- `--monthly-quota <N>` : quota calendaire mensuel.

Générer une paire de clés et signer un pack client :

```bash
java scripts/GenerateLicense.java --gen-keys
java scripts/GenerateLicense.java --sign \
  --private-key "<CLE_PRIVEE_BASE64>" \
  --license-id "LIC-DZ-2026-001" \
  --box-id "box-client-dz" \
  --org "Nom Client" \
  --plan "Pack 2000 Crédits IA + Socle 2026" \
  --max-users 15 \
  --total-quota 2000 \
  --expires "2027-12-31" \
  --grace-days 30
```

Ne jamais stocker la clé privée Ed25519 sur le poste client ni dans le dépôt Git. Une nouvelle clé de recharge (`--license-id` incrémenté) peut être collée à chaud depuis `/organization/account` sans toucher à `.env.local`.

Pour livrer l'application sur le poste d'un client (Windows WSL2 ou Linux), utilisez le kit [`install-client/`](../install-client/README.md) et la [procédure complète d'installation client](../install-client/documentation/PROCEDURE_INSTALLATION_POSTE.md).

---

## 6. Sauvegardes et restauration PostgreSQL

### Sauvegarde

```powershell
.\start.ps1 -Backup
# ou :
.\scripts\backup-local.ps1
```

Crée un dump complet horodaté dans `backups/tci-local-YYYYMMDD_HHMMSS.sql`.

### Restauration

```powershell
.\start.ps1 -Restore .\backups\tci-local-20261124_170000.sql
# ou :
.\scripts\restore-local.ps1 -DumpFile .\backups\tci-local-20261124_170000.sql
```

---

## 7. Commandes de gestion

```powershell
.\start.ps1 -Local               # Démarrer sans rebuild
.\start.ps1 -Local -Build        # Reconstruire et démarrer
.\start.ps1 -Local -Ollama       # Activer aussi le conteneur ollama (Linux)
.\start.ps1 -Local -Status       # État des conteneurs
.\start.ps1 -Local -Logs         # Logs en direct
.\start.ps1 -Local -Stop         # Arrêter les conteneurs
```
