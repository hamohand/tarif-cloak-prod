# Installation locale de TCI (Intradia) sur Linux natif

Ce guide couvre l'installation de **TCI Édition Locale** sur un poste ou serveur Linux (Ubuntu, Debian, Fedora) équipé de **Docker Engine** et **Docker Compose V2**.

## 1. Prérequis

- Docker Engine + plugin `docker compose` V2 (`docker compose version`)
- 8 Go de RAM minimum (16 Go recommandés) et 15 Go d'espace disque libre
- Port `8088` disponible (`APP_PORT` modifiable dans `.env.local`)

## 2. Déploiement depuis le package client (`TCI-Installation.zip`)

```bash
unzip TCI-Installation.zip -d ~/TCI-Install
mkdir -p ~/TCI-Local
unzip ~/TCI-Install/tci-local.zip -d ~/TCI-Local
cd ~/TCI-Local

# Copier le script Linux ou utiliser deploy-linux.sh fourni
cp .env.client.template .env.local
# Editer .env.local (ou executer deploy-linux.sh) puis demarrer :
docker compose -f docker-compose.local.yml --env-file .env.local up -d --build
```

## 3. Déploiement direct depuis le dépôt Git

```bash
cd install-client/linux
chmod +x deploy-linux.sh
./deploy-linux.sh
```

Le script génère automatiquement `POSTGRES_PASSWORD`, `JWT_SECRET`, `ORG_PASSWORD` et `BOX_ID`, demande les champs manquants (`ORG_NAME`, `ORG_EMAIL`, formule IA, `LICENSE_PUBLIC_KEY`), enregistre `IDENTIFIANTS.txt` (`chmod 600`) et lance les 4 conteneurs.
