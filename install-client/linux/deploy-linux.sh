#!/bin/bash
# =====================================================================
# TCI (Intradia) - Deploiement local sur Linux natif
# Aligne sur docker-compose.local.yml et .env.local
# =====================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

echo "============================================"
echo "  Installation TCI Edition Locale (Linux)"
echo "============================================"

if ! command -v docker >/dev/null 2>&1; then
    echo "ERREUR : Docker n'est pas installe. Installez Docker Engine et Compose V2 puis relancez."
    exit 1
fi
if ! docker compose version >/dev/null 2>&1; then
    echo "ERREUR : le plugin 'docker compose' (V2) est requis."
    exit 1
fi

if [ -f "./docker-compose.local.yml" ]; then
    COMPOSE_FILE="./docker-compose.local.yml"
    ENV_TEMPLATE="./.env.client.template"
    [ -f "$ENV_TEMPLATE" ] || ENV_TEMPLATE="./.env.local.example"
elif [ -f "../../docker-compose.local.yml" ]; then
    COMPOSE_FILE="../../docker-compose.local.yml"
    ENV_TEMPLATE="../windows/.env.client.template"
    cp "$COMPOSE_FILE" ./docker-compose.local.yml
    COMPOSE_FILE="./docker-compose.local.yml"
    [ -d ./backend ] || ln -s ../../backend ./backend
    [ -d ./frontend ] || ln -s ../../frontend ./frontend
    [ -d ./search-service ] || ln -s ../../search-service ./search-service
else
    echo "ERREUR : impossible de trouver docker-compose.local.yml."
    exit 1
fi

if [ ! -f ".env.local" ]; then
    if [ ! -f "$ENV_TEMPLATE" ]; then
        echo "ERREUR : modele $ENV_TEMPLATE introuvable."
        exit 1
    fi
    cp "$ENV_TEMPLATE" .env.local
    echo "Fichier .env.local cree depuis $ENV_TEMPLATE."
fi

mkdir -p ./backups

gen_secret() {
    local bytes="$1"
    if command -v openssl >/dev/null 2>&1; then
        openssl rand -base64 "$bytes" | tr '+/' '-_' | tr -d '=\n'
    elif command -v python3 >/dev/null 2>&1; then
        python3 -c "import secrets; print(secrets.token_urlsafe($bytes))"
    else
        tr -dc 'A-Za-z0-9' < /dev/urandom | head -c "$bytes"
    fi
}

get_env() {
    local key="$1"
    grep -E "^[[:space:]]*${key}=" .env.local | head -n1 | cut -d= -f2- | tr -d '\r' || true
}

set_env() {
    local key="$1"
    local val="$2"
    if grep -Eq "^[[:space:]]*${key}=" .env.local; then
        python3 - "$key" "$val" <<'PY' 2>/dev/null || sed -i "s|^[[:space:]]*${key}=.*|${key}=${val}|" .env.local
import sys
key, val = sys.argv[1], sys.argv[2]
with open(".env.local", "r", encoding="utf-8") as f:
    lines = f.readlines()
out = []
replaced = False
for line in lines:
    if not line.lstrip().startswith("#") and line.lstrip().startswith(key + "="):
        out.append(f"{key}={val}\n")
        replaced = True
    else:
        out.append(line)
if not replaced:
    out.append(f"{key}={val}\n")
with open(".env.local", "w", encoding="utf-8", newline="\n") as f:
    f.writelines(out)
PY
    else
        printf '\n%s=%s\n' "$key" "$val" >> .env.local
    fi
}

[ -n "$(get_env POSTGRES_PASSWORD)" ] || set_env POSTGRES_PASSWORD "$(gen_secret 18)"
[ -n "$(get_env JWT_SECRET)" ] || set_env JWT_SECRET "$(gen_secret 48)"
[ -n "$(get_env ORG_PASSWORD)" ] || set_env ORG_PASSWORD "$(gen_secret 10)"
if [ -z "$(get_env BOX_ID)" ]; then
    SUFFIX="$(od -An -N4 -tx1 /dev/urandom 2>/dev/null | tr -d ' \n' || echo '0001')"
    set_env BOX_ID "box-tci-${SUFFIX}"
fi

ORG_NAME="$(get_env ORG_NAME)"
if [ -z "$ORG_NAME" ]; then
    read -r -p "Nom de l'entreprise [Entreprise DZ] : " input_name
    ORG_NAME="${input_name:-Entreprise DZ}"
    set_env ORG_NAME "$ORG_NAME"
fi

ORG_EMAIL="$(get_env ORG_EMAIL)"
if [ -z "$ORG_EMAIL" ]; then
    read -r -p "Email administrateur [admin@local.dz] : " input_email
    ORG_EMAIL="${input_email:-admin@local.dz}"
    set_env ORG_EMAIL "$ORG_EMAIL"
fi

AI_PROVIDER="$(get_env AI_PROVIDER)"
if [ -z "$AI_PROVIDER" ]; then
    echo "Formule IA : [1] openai (Local + IA en ligne) | [2] ollama (Local souverain)"
    read -r -p "Votre choix [1] : " ai_choice
    if [ "$ai_choice" = "2" ]; then
        AI_PROVIDER="ollama"
    else
        AI_PROVIDER="openai"
    fi
    set_env AI_PROVIDER "$AI_PROVIDER"
fi

if [ "$AI_PROVIDER" = "openai" ] && [ -z "$(get_env OPENAI_API_KEY)" ]; then
    read -r -p "Cle API OpenAI (sk-proj-...) : " input_key
    [ -n "$input_key" ] && set_env OPENAI_API_KEY "$input_key"
elif [ "$AI_PROVIDER" = "ollama" ] && [ -z "$(get_env OLLAMA_BASE_URL)" ]; then
    read -r -p "URL Ollama [http://host.docker.internal:11434] : " input_url
    set_env OLLAMA_BASE_URL "${input_url:-http://host.docker.internal:11434}"
fi

while [ -z "$(get_env LICENSE_PUBLIC_KEY)" ]; do
    read -r -p "Cle publique Ed25519 LICENSE_PUBLIC_KEY (ou DEMO) : " input_pub
    if [ "$input_pub" = "DEMO" ] || [ "$input_pub" = "demo" ]; then
        set_env LICENSE_PUBLIC_KEY "MCowBQYDK2VwAyEAUDscHKOh0aetNUIVtgMBxnO8/M7pInDiFsU9PjOAiLo="
        set_env BOX_ID "box-local-dz"
        if [ -z "$(get_env LICENSE_TOKEN)" ]; then
            set_env LICENSE_TOKEN "TCI1.eyJsaWNlbnNlSWQiOiJMSUMtREVNTy1MT0NBTC1EWiIsImJveElkIjoiYm94LWxvY2FsLWR6Iiwib3JnYW5pemF0aW9uTmFtZSI6IkVudHJlcHJpc2UgTG9jYWxlIERaIiwicGxhbk5hbWUiOiJMaWNlbmNlIExvY2FsZSBQb3N0ZSBEWiIsIm1heFVzZXJzIjoxMCwibW9udGhseVF1b3RhIjoxMDAwMCwiaXNzdWVkQXQiOiIyMDI2LTAxLTAxIiwiZXhwaXJlc0F0IjoiMjAzMC0xMi0zMSIsImdyYWNlRGF5cyI6MzY1fQ.C7OElO_VEzG2EflFrVkMxwrkbWR56Hb6LZuqwUpUoEx1Zn2-0ew8e2mt8uRaFeypJ_oWtyZFhPt9SYdF92xqCg"
        fi
    elif [ -n "$input_pub" ]; then
        set_env LICENSE_PUBLIC_KEY "$input_pub"
    fi
done

if [ -z "$(get_env LICENSE_TOKEN)" ]; then
    read -r -p "Jeton de licence TCI1... (Entree pour activer ensuite dans Mon organisation) : " input_tok
    [ -n "$input_tok" ] && set_env LICENSE_TOKEN "$input_tok"
fi

ORG_PASS="$(get_env ORG_PASSWORD)"
BOX_ID="$(get_env BOX_ID)"
APP_PORT="$(get_env APP_PORT)"
APP_PORT="${APP_PORT:-8088}"
APP_URL="http://localhost:${APP_PORT}"

cat > IDENTIFIANTS.txt <<EOF
TCI (Intradia) Edition Locale - Identifiants du poste
======================================================

Adresse locale   : ${APP_URL}
Organisation     : ${ORG_NAME}
Boitier (BOX_ID) : ${BOX_ID}
Formule IA       : ${AI_PROVIDER}
Email / Login    : ${ORG_EMAIL}
Mot de passe     : ${ORG_PASS}
EOF
chmod 600 IDENTIFIANTS.txt

echo "Construction et demarrage des conteneurs ($COMPOSE_FILE)..."
docker compose -f "$COMPOSE_FILE" --env-file .env.local up -d --build

echo ""
echo "============================================"
echo "  Installation TCI terminee !"
echo "============================================"
echo "  URL locale   : ${APP_URL}"
echo "  Identifiants : ${SCRIPT_DIR}/IDENTIFIANTS.txt"
echo ""
