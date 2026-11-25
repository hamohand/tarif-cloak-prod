# ==================================
# ÉTAPE 1: Construire l'application Angular
# ==================================
FROM node:20-alpine AS build
WORKDIR /app
# Copier les fichiers de dépendances et les installer
COPY package.json package-lock.json ./
RUN npm install
# Copier le reste du code source
COPY . .

# Accepter les variables de configuration comme arguments de build
ARG KEYCLOAK_EXTERNAL_URL=http://localhost:8080
ARG KEYCLOAK_REALM=hscode-realm
ARG KEYCLOAK_FRONTEND_CLIENT=frontend-client
ARG API_URL=/api
ARG MARKET_VERSION=DEFAULT
ARG BETA_MODE=false
ARG APP_EDITION=saas-dz-ue
ARG AUTH_MODE=keycloak
ARG AI_PROVIDER=openai

# Les rendre disponibles comme variables d'environnement pour le script generate-env.js
ENV KEYCLOAK_EXTERNAL_URL=${KEYCLOAK_EXTERNAL_URL}
ENV KEYCLOAK_REALM=${KEYCLOAK_REALM}
ENV KEYCLOAK_FRONTEND_CLIENT=${KEYCLOAK_FRONTEND_CLIENT}
ENV API_URL=${API_URL}
ENV MARKET_VERSION=${MARKET_VERSION}
ENV BETA_MODE=${BETA_MODE}
ENV APP_EDITION=${APP_EDITION}
ENV AUTH_MODE=${AUTH_MODE}
ENV AI_PROVIDER=${AI_PROVIDER}

# Construire l'application en mode production
# Le résultat sera dans /app/dist/frontend... (ou un nom similaire)
RUN npm run build

# ==================================
# ÉTAPE 2: Servir l'application avec Nginx
# ==================================
FROM nginx:stable-alpine

# Accepter un argument pour le fichier de configuration Nginx
ARG NGINX_CONF=nginx.conf

# Copier les fichiers statiques construits depuis l'étape précédente
# Assurez-vous que 'dist/frontend' correspond au chemin de sortie de votre build
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html

# --- CORRECTION DES PERMISSIONS ---
# S'assurer que l'utilisateur nginx peut lire les fichiers du site
RUN chmod -R 755 /usr/share/nginx/html

# Conserver les deux profils Nginx et sélectionner dynamiquement au démarrage selon APP_EDITION
COPY nginx.conf /etc/nginx/templates-tci/nginx.conf
COPY nginx.local.conf /etc/nginx/templates-tci/nginx.local.conf
COPY ${NGINX_CONF} /etc/nginx/conf.d/default.conf

RUN printf '%s\n' \
  '#!/bin/sh' \
  'set -eu' \
  'EDITION="${APP_EDITION:-saas-dz-ue}"' \
  'AUTH="${AUTH_MODE:-keycloak}"' \
  'AI="${AI_PROVIDER:-openai}"' \
  'printf "{\"edition\":\"%s\",\"authMode\":\"%s\",\"aiProvider\":\"%s\"}\n" "$EDITION" "$AUTH" "$AI" > /usr/share/nginx/html/edition.json' \
  'if [ "$EDITION" = "local" ]; then' \
  '  cp /etc/nginx/templates-tci/nginx.local.conf /etc/nginx/conf.d/default.conf' \
  'fi' \
  > /docker-entrypoint.d/40-edition.sh \
  && chmod +x /docker-entrypoint.d/40-edition.sh

# Exposer le port 80 du conteneur
EXPOSE 80
