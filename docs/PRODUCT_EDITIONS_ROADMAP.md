# Architecture des Éditions Git — `saas-dz-ue` · `saas-conference` · `dz-localization`

Ce document décrit l'organisation unifiée du dépôt autour de **3 branches actives**, sans aucune distinction `prod` / `staging` (dont l'historique passé reste conservé sous les tags `archive/*` et `main`).

---

## 1. Règle commune aux 3 branches

Chaque branche possède à sa racine **exactement les mêmes points d'entrée** :

| Fichier | Rôle | Suivi Git |
| :--- | :--- | :--- |
| **`docker-compose.yml`** | Orchestration unique de la branche active (`docker compose up -d --build`) | Versionné |
| **`.env.example`** | Gabarit complet des variables attendues par la branche active | Versionné |
| **`.env`** | Configuration réelle et secrets de la machine (VPS ou Box locale) | **Ignoré** (`.gitignore`) |

Pour passer d'une édition à l'autre dans un répertoire propre :
```bash
git checkout <branche>
docker compose up -d --build
```

---

## 2. Les éditions unifiées sur la base de code

Le mode d'exécution est piloté par configuration (profil Spring `prod` vs `local`, fichier Compose et variables d'environnement), avec une séquence linéaire commune de migrations Flyway (`V0_1` → `V44`) :

| Mode / Branche | Édition | Cible & Fonctionnement | Migrations Flyway |
| :--- | :--- | :--- | :--- |
| **`saas-dz-ue`** (`docker-compose.yml` + `.env`) | **SaaS Cloud (`DZ` + `UE`)** | Nomenclatures officielles Algérie (P10 DGD enrichie : droits, taxes, formalités) et Union Européenne 2026 (NC8), comparateur `DZ ↔ UE`, double marché `DA` (Chargily) / `EUR` (Stripe) + repli virement/facture, devis publics, authentification Keycloak OIDC, RabbitMQ + Redis. | `V0_1` → `V44` *(tables locales inactives en SaaS)* |
| **`saas-conference`** | **SaaS Conférence / Démo** | Dérivée de `saas-dz-ue`, quotas visiteurs et limites de débit relevés par défaut pour absorber le Wi-Fi NAT partagé d'une salle de conférence. | `V0_1` → `V44` |
| **Édition Locale** (`docker-compose.local.yml` + `.env.local`, lancée via `.\start.bat -Local`) | **Installation Locale / LAN HTTP (4 conteneurs)** | Exécution sur poste Windows (Docker WSL2 Ubuntu) ou Linux (`localhost:8088` et LAN `http://<IP_PC>:8088`). Zéro Keycloak, zéro RabbitMQ, zéro Redis : JWT HS256 local (`local_users`), création directe de collaborateurs sans SMTP, licence `Ed25519` hors-ligne `TCI1...` (`onprem_license_state`), batch PostgreSQL (`local_batch_jobs`), polices WOFF2 embarquées et backup PostgreSQL CLI. Deux formules IA : **« Local + IA en ligne »** (PC standard, seules les désignations sortent) ou **« Local souverain »** (machine GPU sur le réseau du client, rien ne sort, ou serveur GPU hébergé en Algérie). | `V0_1` → `V44` |

---

## 3. Conformité & trajectoire Algérie / UE

1. **Europe & International (immédiat)** : `saas-dz-ue` sur VPS européen conforme RGPD.
2. **Entreprises algériennes (immédiat — conformité Loi n° 18-07 & Loi n° 25-11)** : `dz-localization` déployée sur boîtier physique dans les locaux du client (zéro donnée personnelle ni description de marchandise transmise hors du LAN).
3. **SaaS `.dz` hébergé en Algérie (moyen terme)** : déploiement direct de `saas-dz-ue` sur infrastructure souveraine algérienne dès que l'hébergement `.dz` cible est retenu.
