# Intradia — Tarif Commerce International

Application SaaS de recherche et de décodage de codes de nomenclature douanière (système harmonisé HS), alimentée par l'intelligence artificielle.

## Table des matières

- [Fonctionnalités](#fonctionnalités)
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

L'espace **Recherche** (`/recherche`) est organisé en 3 niveaux : catégorie → référentiel → mode.

- **Recherche de code tarifaire** (`/recherche/code/{hs6|dz|ue|comparateur}/{produit|liste|batch}`) : à partir d'une désignation libre, l'IA retourne la position tarifaire avec justification
  - Référentiels : **HScode international** (HS6, 10 crédits), **DZ Algérie - P10** (15 crédits), **UE Europe - NC8** (15 crédits), **Comparateur DZ - UE** (P10 + NC8 côte à côte avec badge de concordance HS6, 2 recherches = 30 crédits)
  - Modes : **par produit**, **liste en temps réel** (import de fichier, coût par ligne), **liste en batch** (jusqu'à 1 000 articles en traitement asynchrone, API batch OpenAI / Anthropic)
  - **Comparer avec les codes voisins** (recherche par produit, comptes connectés, **5 crédits** configurables via `CREDITS_COMPARE`) : contre-vérification IA à la demande en mode hybride sur 2 temps (`POST /api/recherche/comparer`, cache Redis 24 h) — Temps 1 sur modèle rapide (proposition ≤ 3 codes SH6 concurrents vérifiés en base), Temps 2 sur modèle principal (comparaison adossée aux libellés, notes légales de chapitres/sections et RGI) avec verdict (`Écarté` / `Aussi plausible` / `Plus plausible`), raison, source, question discriminante et actions « Décoder » / « Relancer avec cette précision ». Le code retenu n'est jamais remplacé automatiquement (passage au statut `À vérifier` si un voisin est aussi ou plus plausible)
  - **Réponses standardisées des listes** (temps réel et batch : même règle serveur, même tableau, mêmes fichiers TSV) :
    - une ligne par article : `N°`, `Article`, `Code` (notation officielle), `Niveau`, `Statut`, `Désignation officielle`, `Codes nationaux possibles`, `Commentaire`, `Justification IA`, `Autres propositions` ;
    - **Code national** quand le code est unique ou clairement désigné par la justification de l'IA ; sinon le plus petit niveau commun (`SH6`, ou `Position 4` si plusieurs SH6) au statut **À préciser**, avec le nombre de codes possibles (ex. tournesol → `1206.00`, 5 codes P10). Aucun code national n'est choisi arbitrairement ;
    - **Fichier n° 1** « Télécharger les réponses » ; **fichier n° 2** « Développer les codes à préciser » : une ligne par sous-position (code, désignation, titres, taxes), produit via le décodage par liste (`POST /api/decode-p10/batch`, gratuit, sans crédit IA) ;
    - API : paramètre `format=liste` sur `GET /api/recherche/positions6` et `/positions10` ; appliqué automatiquement aux résultats `/api/batch-search/results`
- **Recherche de désignation - décodage** (`/recherche/decodage/{hs6|dz|ue|comparateur}/{code|liste}`) : à partir d'un code, hiérarchie section → chapitre → position → ligne tarifaire et données réglementaires ; gratuit pour les comptes connectés, aperçu limité pour les visiteurs
  - Modes : **par code** et **par liste de codes** (collage ou import CSV, 200 codes max, export CSV — endpoint `POST /api/decode-p10/batch`, comptes connectés)
- Les anciennes URL (`/recherche/search-position10`, `/recherche/search`, `/recherche/searchListLots`, `/recherche/batch-search`, `/recherche/decode-p10?mode=…`) redirigent vers les nouvelles
- **Gestion multi-organisations** : invitation de collaborateurs, suivi de l'utilisation par organisation
- **Plans tarifaires** : essai gratuit, plans mensuels avec quotas en crédits, paiement Chargily Pay (DZD)
- **Facturation** : factures, historique, alertes de quota
- **Authentification** OAuth2 / OpenID Connect via Keycloak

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

```bash
docker compose up -d --build
```

### 4. Accéder à l'application

- Frontend : `https://votre-domaine.com`
- Swagger backend : `https://votre-domaine.com/api/swagger-ui/index.html`
- Keycloak admin : `https://auth.votre-domaine.com`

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

### Webhook Chargily non reçu

- Vérifier que l'URL `https://votre-domaine.com/api/webhooks/chargily` est configurée dans le dashboard Chargily
- Vérifier `CHARGILY_WEBHOOK_SECRET` dans `.env`
- Consulter les logs : `docker compose logs -f backend | grep webhook`

### Quota non décompté correctement

Le calcul des crédits se fait dans `OrganizationService.computeCredits()` selon l'endpoint appelé.
Valeurs configurables dans `.env` : `CREDITS_POSITIONS10`, `CREDITS_POSITIONS6`, `CREDITS_DECODE_P10`, `CREDITS_DECODE`.

---

Intradia — Enclume Numérique
