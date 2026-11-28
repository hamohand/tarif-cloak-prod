# Intradia — Tarif Commerce International

Application SaaS de recherche et de décodage de codes de nomenclature douanière (système harmonisé HS), alimentée par l'intelligence artificielle.

## 🚀 Démarrage rapide (commande unifiée)

Depuis la racine du projet (détecte automatiquement Docker natif ou **WSL Ubuntu**, vérifie `.env` / `.env.local` et affiche la branche Git active) :

```powershell
# Édition SaaS par défaut (docker-compose.yml + .env)
.\start.bat
# ou :
.\start.ps1

# Édition Locale 4 conteneurs sans Keycloak/RabbitMQ/Redis (docker-compose.local.yml + .env.local)
.\start.bat -Local -Build
# ou :
.\start.ps1 -Local -Build
```

| Option (`start.ps1` / `start.bat`) | Effet |
|---|---|
| *(aucune)* | Démarre la pile SaaS (`docker compose up -d`) |
| `-Local` (`--local`) | Utilise `docker-compose.local.yml` et `.env.local` (crée `.env.local` depuis `.env.local.example` si absent) |
| `-Ollama` (`--ollama`) | Avec `-Local`, active aussi le conteneur `--profile ollama` (recommandé sous Linux natif) |
| `-Wsl` (`--wsl`) | Force l'exécution Docker dans WSL Ubuntu (bascule déjà automatique en `-Local` si la pile est dans WSL) |
| `-Build` (`--build`) | Reconstruit les images avant démarrage (`up -d --build`) |
| `-Service <nom>` (`--service <nom>`) | Cible un seul service (`backend`, `search-service`, `frontend`...) |
| `-Profile <nom>` (`--profile <nom>`) | Active un profil Compose (`keycloak`, `mailpit`, `proxy`, `ollama`) |
| `-Stop` (`--stop`) | Arrête la pile (`docker compose down` ; ajouter `-Local` pour la pile locale) |
| `-Logs` (`--logs`) | Suit les logs en temps réel (`docker compose logs -f`) |
| `-Status` (`--status`) | Affiche l'état des conteneurs (`docker compose ps`) |
| `-Backup` (`--backup`) | Sauvegarde PostgreSQL locale dans `backups/` |
| `-Restore <fichier.sql>` (`--restore <fichier.sql>`) | Restaure une sauvegarde PostgreSQL locale |
| `-Menu` (`--menu`) | Affiche un menu interactif numéroté |
| `-Help` (`--help`, `-h`) | Affiche l'aide |

### Édition Locale (PC unique & réseau local LAN HTTP)

L'édition locale déploie **4 conteneurs** (`app-db`, `backend`, `search-service`, `frontend`) sans Keycloak, RabbitMQ ni Redis, avec authentification JWT HS256 locale, licences Ed25519 hors-ligne (`TCI1...`), packs de crédits prépayés cumulés (`totalQuota`), relevé de consommation exportable en CSV et polices WOFF2 embarquées (`http://localhost:8088` ou `http://<IP_DU_PC>:8088` sur le LAN). Les comptes utilisateurs et historiques restent 100 % stockés sur le poste client, selon deux formules configurables dans `.env.local` :
- **« Local + IA en ligne »** : PC standard, seules les désignations sortent (`AI_PROVIDER=openai` ou `anthropic`).
- **« Local souverain »** : une machine GPU sur le réseau du client, rien ne sort, ou bien un serveur GPU hébergé en Algérie (`AI_PROVIDER=ollama`, `OLLAMA_BASE_URL` LAN ou serveur `.dz` + `OLLAMA_API_KEY` optionnelle).

Barème local : Décodage P10 DGD = **0 crédit** (inclus dans le socle annuel) · Recherche IA = **2 crédits** · Batch = **1 crédit/article**.

- Guide complet : [docs/LOCAL_EDITION_GUIDE.md](docs/LOCAL_EDITION_GUIDE.md)
- Kit & formulaires d'installation chez un client (Windows WSL2 / Linux, modèle FRIDA) : [install-client/README.md](install-client/README.md) · [install-client/documentation/PROCEDURE_INSTALLATION_POSTE.md](install-client/documentation/PROCEDURE_INSTALLATION_POSTE.md)

```powershell
# Côté éditeur : générer une licence client TCI1 (formulaire graphique + coffre Ed25519)
.\install-client\editeur\Generer-Licence.bat

# Construire l'archive universelle TCI-Installation.zip (formulaire graphique client au lancement)
.\install-client\editeur\Construire-Zip.bat
# ou en CLI :
powershell -ExecutionPolicy Bypass -File install-client\documentation\construire_package.ps1
```

## Table des matières

- [Fonctionnalités](#fonctionnalités)
- [Rôles et comptes](#rôles-et-comptes)
- [Architecture](#architecture)
- [Technologies](#technologies)
- [Prérequis](#prérequis)
- [Installation](#installation)
- [Configuration](#configuration)
- [Commandes utiles](#commandes-utiles)
- [Documentation](#documentation)
- [Troubleshooting](#troubleshooting)

---

## Fonctionnalités

- **Recherche HS-code** : saisie libre en toute langue, l'IA retourne la position tarifaire la plus pertinente avec justification (10 crédits)
- **Recherche Position10** : descente jusqu'au niveau sous-position avec titres hiérarchiques (15 crédits)
- **Décodage inverse HS** : à partir d'un code 2, 4 ou 6 chiffres, retourne la hiérarchie section → chapitre → position6 (2 crédits)
- **Décodage inverse P10** : à partir d'un code 2, 4, 6 ou 10 chiffres, retourne la hiérarchie complète avec titres (5 crédits)
- **Recherche par liste & par lots (batch)** : modes **P10 (DZ) / NC8 (UE)** et **HS-06**, réponses standardisées communes aux deux modes (code retenu ou SH6 / position 4 « À préciser » si aucune justification ne privilégie une sous-position), tableau commun, fichier n° 1 TSV et fichier n° 2 « Développer les codes à préciser » via `POST /api/decode-p10/batch` (gratuit, sans crédit IA) ; jusqu'à 1 000 articles en cloud / 300 en mode local Ollama
- **Comparer avec les codes voisins** (recherche par produit, comptes connectés, `CREDITS_COMPARE` = 5 en cloud / 1 en barème local) : contre-vérification IA à la demande en mode hybride sur 2 temps (`POST /api/recherche/comparer`, cache Redis 24 h) — Temps 1 sur modèle rapide (proposition ≤ 3 codes SH6 concurrents vérifiés en base), Temps 2 sur modèle principal (comparaison adossée aux libellés, notes légales et RGI), sans remplacement automatique (`À vérifier` si un voisin est aussi ou plus plausible), avec actions « Décoder » et « Relancer avec cette précision »
- **Organisations et collaborateurs** : chaque organisation invite ses collaborateurs (un collaborateur appartient à une seule organisation), suivi de l'utilisation par organisation
- **Plans tarifaires** : essai gratuit, plans mensuels avec quotas en crédits, paiement Chargily Pay (DZD)
- **Facturation** : factures, historique, alertes de quota
- **Authentification** OAuth2 / OpenID Connect via Keycloak (`auth.tarif.enclume-numerique.com`, realm `hscode-realm`)

---

## Rôles et comptes

| Rôle Keycloak | Qui | Droits |
| --- | --- | --- |
| `USER` + `COLLABORATOR` | Tout compte rattaché à une organisation | Recherches pour **son unique organisation**, crédits et historique |
| `ORGANIZATION` | Créateur de l'organisation (son email = email unique de l'organisation) | Administre son organisation : collaborateurs, plan, factures, paiements, devis |
| `ADMIN` | Attribué manuellement dans Keycloak (avec `USER` + `COLLABORATOR`) | Administration du site entier (`/admin/*`) |
| `DESACTIVE` | Compte qui n'a plus d'organisation | Connexion possible, page « Compte désactivé » uniquement |

**Cycle de vie d'un compte :**

- L'**inscription publique** crée le compte propriétaire et son organisation (`ORGANIZATION + USER + COLLABORATOR`).
- L'**invitation** d'un email inconnu crée un compte collaborateur (`USER + COLLABORATOR`, nom d'utilisateur = email).
- Quand l'ADMIN **supprime une organisation**, ou quand une organisation **supprime un collaborateur**, les comptes devenus orphelins perdent `ORGANIZATION`/`COLLABORATOR` et reçoivent `DESACTIVE`. Le compte Keycloak reste actif ; un compte `ADMIN` n'est jamais concerné.
- Un compte `DESACTIVE` est **réactivé** :
  - par l'invitation d'une organisation (lien email, mot de passe conservé) ;
  - ou par une inscription publique avec son email (il devient propriétaire, nouveau mot de passe).
- Inviter ou inscrire l'email d'un compte **actif dans une autre organisation** est refusé.
- Une organisation **désactivée** (et non supprimée) garde ses membres : les recherches sont bloquées jusqu'à sa réactivation.

Le rôle `DESACTIVE` est créé automatiquement au démarrage du backend s'il manque (voir [KEYCLOAK_ROLES_SETUP.md](KEYCLOAK_ROLES_SETUP.md)).

---

## Architecture

```plaintext
┌──────────────────────────────────────────────────────────────────┐
│                         CLIENT (Browser)                          │
└──────────────────────────────┬───────────────────────────────────┘
                               │
                               ▼
┌──────────────────────────────────────────────────────────────────┐
│                    Traefik (Reverse Proxy / TLS)                   │
└──────┬──────────────────┬──────────────────┬─────────────────────┘
       │                  │                  │
       ▼                  ▼                  ▼
┌─────────────┐  ┌──────────────────┐  ┌───────────────────┐
│  Frontend   │  │  Backend         │  │  Search-service   │
│  Angular    │  │  Spring Boot     │  │  Spring Boot + IA │
│  :80        │  │  :8081           │  │  :8082            │
└─────────────┘  └────────┬─────────┘  └────────┬──────────┘
                           │                     │
              ┌────────────┼─────────────────────┤
              ▼            ▼                     ▼
       ┌──────────┐  ┌──────────┐         ┌──────────┐
       │ Keycloak │  │PostgreSQL│         │ RabbitMQ │
       │  :8080   │  │  :5432   │         │  :5672   │
       └──────────┘  └──────────┘         └──────────┘
```

### Routage Traefik (production)

| Chemin                                   | Service        | Priorité |
| ---------------------------------------- | -------------- | -------- |
| `/`                                      | Frontend       | 1        |
| `/api`                                   | Backend        | 10       |
| `/api/recherche`, `/api/batch-search`    | Search-service | 20       |
| `/api/webhooks`                          | Backend        | 15       |

---

## Technologies

### Frontend

- Angular 20 — composants standalone
- TypeScript 5
- angular-oauth2-oidc (authentification Keycloak)

### Backend

- Spring Boot 3.5 / Java 21
- Spring Security OAuth2 Resource Server (JWT)
- Spring Data JPA / Hibernate + Flyway (migrations)
- RabbitMQ (communication avec search-service)
- SpringDoc OpenAPI (Swagger)

### Search-service

- Spring Boot / Java 21
- OpenAI API (gpt-4.1-mini par défaut), Anthropic, Ollama
- Architecture RAG en cascade : Sections → Chapitres → Positions4 → Positions6 → Positions10
- Batch API (traitement asynchrone jusqu'à 1 000 articles)

### Infrastructure

- Docker & Docker Compose
- Keycloak 22 (authentification)
- PostgreSQL 16
- RabbitMQ
- Traefik (reverse proxy, TLS Let's Encrypt)

---

## Prérequis

- Docker ≥ 20.10
- Docker Compose ≥ 2.0
- Git
- (Optionnel) Node.js 18+ pour le développement frontend
- (Optionnel) JDK 21+ et Maven pour le développement backend

---

## Installation

### 1. Cloner le projet

```bash
git clone https://github.com/hamohand/tarif-cloak-prod.git tci
cd tci
git checkout saas-dz-ue   # ou saas-conference / dz-localization
```

### 2. Créer le fichier `.env`

```bash
cp .env.example .env
```

Éditer `.env` avec vos secrets (`POSTGRES_PASSWORD`, `KEYCLOAK_BACKEND_CLIENT_SECRET`, `RABBITMQ_PASSWORD`, `OPENAI_API_KEY`, `FRONTEND_DOMAIN`, `SMTP_*`). Consultez [`.env.example`](.env.example) et [CONFIGURATION.md](CONFIGURATION.md).

### 3. Démarrer les services

```powershell
# Recommandé sous Windows (bascule automatiquement sur WSL Ubuntu si besoin)
.\start.bat -Build
# ou :
.\start.ps1 -Build
```

Équivalent direct Linux / WSL :

```bash
docker compose up -d --build
# Profils optionnels : --profile keycloak | --profile mailpit | --profile proxy
```

Branches actives du dépôt : `saas-dz-ue` (SaaS DZ+UE), `saas-conference` (démo conférence), `dz-localization` (Box locale sur site).

### 4. Accéder à l'application

- Frontend : `https://votre-domaine.com`
- Swagger backend : `https://votre-domaine.com/api/swagger-ui/index.html`
- Keycloak admin : `https://auth.tarif.enclume-numerique.com`

---

## Configuration

Toutes les variables sont centralisées dans `.env`. Voir [CONFIGURATION.md](CONFIGURATION.md) pour le détail complet.

Variables sensibles à changer impérativement en production :

```env
POSTGRES_PASSWORD
KEYCLOAK_BACKEND_CLIENT_SECRET
OPENAI_API_KEY          # ou ANTHROPIC_API_KEY
CHARGILY_SECRET_KEY
CHARGILY_WEBHOOK_SECRET
SMTP_PASSWORD
```

Activation par virement bancaire (en attente de Chargily / Stripe) :

- `ACTIVATION_NOTIFICATION_EMAIL` (défaut `notifications@enclume-numerique.com`) : adresse destinataire des demandes structurées d'activation (1 mois / 1 an) avec bloc automatisable (`KEY=VALUE` + JSON + endpoints API).
- Coordonnées bancaires optionnelles à afficher au client après soumission (`BANK_TRANSFER_DZ_ACCOUNT_HOLDER`, `BANK_TRANSFER_DZ_BANK_NAME`, `BANK_TRANSFER_DZ_RIB`, `BANK_TRANSFER_DZ_CCP`, `BANK_TRANSFER_DZ_INSTRUCTIONS` et `BANK_TRANSFER_EU_ACCOUNT_HOLDER`, `BANK_TRANSFER_EU_BANK_NAME`, `BANK_TRANSFER_EU_IBAN`, `BANK_TRANSFER_EU_BIC`, `BANK_TRANSFER_EU_INSTRUCTIONS`).
- Validation admin en 1 clic sur `/admin/quote-requests` ou par API (`POST /api/quote-requests/{id}/activate`, `POST /api/admin/organizations/{id}/activate-plan`).

---

## Commandes utiles

```bash
# Rebuild d'un seul service
docker compose up -d --build backend
docker compose up -d --build search-service
docker compose up -d --build frontend

# Logs en temps réel
docker compose logs -f backend
docker compose logs -f search-service

# Sauvegarde PostgreSQL
./scripts/backup-db.sh
```

---

## Documentation

| Fichier | Contenu |
| --- | --- |
| [docs/LOCAL_EDITION_GUIDE.md](docs/LOCAL_EDITION_GUIDE.md) | Guide complet de l'édition locale 4 conteneurs (WSL2, LAN, Ollama, backup) |
| [docs/PRODUCT_EDITIONS_ROADMAP.md](docs/PRODUCT_EDITIONS_ROADMAP.md) | Organisation des éditions SaaS et Locale |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Architecture détaillée, modèle de données, flux |
| [CONFIGURATION.md](CONFIGURATION.md) | Toutes les variables d'environnement |
| [search-service/BATCH_API_GUIDE.md](search-service/BATCH_API_GUIDE.md) | Guide de l'API batch |
| [docs/PLAN_FACTURATION.md](docs/PLAN_FACTURATION.md) | Système de facturation, plans, crédits |
| [docs/MARKET_PROFILE.md](docs/MARKET_PROFILE.md) | Profils de marché (devises, langues) |
| [CLAUDE.md](CLAUDE.md) | Contexte technique pour Claude Code |

---

## Troubleshooting

### Le backend ne démarre pas

```bash
docker compose logs backend
docker compose ps
```

### Erreur 403 à l'inscription

Le service account `backend-client` manque de rôles Keycloak :

1. Keycloak Admin → realm `hscode-realm` → **Clients** → `backend-client` → **Service Account Roles**
2. Ajouter : `manage-users`, `view-users`, `query-users`

### Log « Impossible de vérifier/créer le realm role DESACTIVE »

Le service account `backend-client` n'a pas le droit de créer des rôles (`manage-realm`). Créez le realm role `DESACTIVE` manuellement : Keycloak Admin → realm `hscode-realm` → **Realm roles** → **Create role**.

### Webhook Chargily non reçu

- Vérifier que l'URL `https://votre-domaine.com/api/webhooks/chargily` est configurée dans le dashboard Chargily
- Vérifier `CHARGILY_WEBHOOK_SECRET` dans `.env`
- Consulter les logs : `docker compose logs -f backend | grep webhook`

### Quota non décompté correctement

Le calcul des crédits se fait dans `OrganizationService.computeCredits()` selon l'endpoint appelé.
Valeurs configurables dans `.env` : `CREDITS_POSITIONS10`, `CREDITS_POSITIONS6`, `CREDITS_DECODE_P10`, `CREDITS_DECODE`.

---

Intradia — Enclume Numérique
