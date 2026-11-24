# Intradia — Tarif Commerce International

Application SaaS de recherche et de décodage de codes de nomenclature douanière (système harmonisé HS), alimentée par l'intelligence artificielle.

## 🚀 Démarrage rapide (commande unifiée)

Depuis la racine du projet (détecte automatiquement Docker natif ou **WSL Ubuntu**, vérifie `.env` et affiche la branche Git active — `saas-dz-ue`, `saas-conference` ou `dz-localization`) :

```powershell
.\start.bat
# ou :
.\start.ps1
```

| Option (`start.ps1` / `start.bat`) | Effet |
|---|---|
| *(aucune)* | Démarre la pile (`docker compose up -d`) |
| `-Build` (`--build`) | Reconstruit les images avant démarrage (`up -d --build`) |
| `-Service <nom>` (`--service <nom>`) | Cible un seul service (`backend`, `search-service`, `frontend`...) |
| `-Profile <nom>` (`--profile <nom>`) | Active un profil Compose (`keycloak`, `mailpit`, `proxy`) |
| `-Stop` (`--stop`) | Arrête la pile (`docker compose down`) |
| `-Logs` (`--logs`) | Suit les logs en temps réel (`docker compose logs -f`) |
| `-Status` (`--status`) | Affiche l'état des conteneurs (`docker compose ps`) |
| `-Menu` (`--menu`) | Affiche un menu interactif numéroté |
| `-Help` (`--help`, `-h`) | Affiche l'aide |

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
- **Recherche par liste** : traitement simultané de plusieurs produits
- **Recherche par lots** : jusqu'à 1 000 articles en traitement asynchrone (API batch OpenAI / Anthropic)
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
