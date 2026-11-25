#!/usr/bin/env bash
# scripts/backup-local.sh
# Sauvegarde PostgreSQL de l'édition locale TCI (conteneur tci-local-app-db).

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${PROJECT_DIR}"

if [ -f ".env.local" ]; then
  set -a
  # shellcheck disable=SC1091
  source ".env.local"
  set +a
fi

PROJECT_NAME="${PROJECT_NAME:-tci-local}"
DB_CONTAINER="${PROJECT_NAME}-app-db"
PG_USER="${POSTGRES_USER:-postgres}"
PG_DB="${POSTGRES_DB:-tci_db}"
BACKUP_DIR="${PROJECT_DIR}/backups"
DATE="$(date +%Y%m%d_%H%M%S)"
DUMP_FILE="${BACKUP_DIR}/tci-local-${DATE}.sql"

mkdir -p "${BACKUP_DIR}"
echo "=== Sauvegarde TCI Local (${DATE}) ==="
echo "Conteneur : ${DB_CONTAINER} (base ${PG_DB})"

docker exec "${DB_CONTAINER}" pg_dump -U "${PG_USER}" -d "${PG_DB}" -c > "${DUMP_FILE}"

echo "Sauvegarde créée : ${DUMP_FILE}"
ls -lh "${DUMP_FILE}"
