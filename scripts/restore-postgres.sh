#!/usr/bin/env bash
set -euo pipefail

# Self-hosted PostgreSQL restore script
IN_FILE="${1:?Usage: ./scripts/restore-postgres.sh <backup.sql.gz>}"
gunzip -c "$IN_FILE" | docker compose -f deploy/docker-compose.yml exec -T db \
  psql -U "${MINTARA_DB_USER:-mintara}" -d mintara
echo "Restore completed from: $IN_FILE"
