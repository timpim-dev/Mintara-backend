#!/usr/bin/env bash
set -euo pipefail

# Self-hosted PostgreSQL restore script
IN_FILE="${1:?Usage: ./scripts/restore-postgres.sh <backup.sql.gz>}"
COMPOSE_FILE="${MINTARA_COMPOSE_FILE:-deploy/docker-compose.yml}"
gunzip -c "$IN_FILE" | docker compose -f "$COMPOSE_FILE" exec -T postgres \
  psql -U "${MINTARA_DB_USER:-mintara}" -d "${MINTARA_DB_NAME:-mintara}"
echo "Restore completed from: $IN_FILE"
