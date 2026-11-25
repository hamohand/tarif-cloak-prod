#!/usr/bin/env bash
# scripts/restore-local.sh
# Restaure une sauvegarde SQL dans le conteneur PostgreSQL tci-local-app-db.

set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <chemin/vers/tci-local-YYYYMMDD_HHMMSS.sql>" >&2
  exit 1
fi

DUMP_FILE="$1"
if [ ! -f "${DUMP_FILE}" ]; then
  echo "Fichier introuvable : ${DUMP_FILE}" >&2
  exit 1
fi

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

echo "=== Restauration TCI Local depuis ${DUMP_FILE} ==="
echo "Conteneur : ${DB_CONTAINER} (base ${PG_DB})"

docker exec -i "${DB_CONTAINER}" psql -v ON_ERROR_STOP=1 -U "${PG_USER}" -d "${PG_DB}" < "${DUMP_FILE}"

echo "Restauration terminée avec succès."
