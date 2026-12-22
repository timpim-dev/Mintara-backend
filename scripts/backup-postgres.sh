#!/usr/bin/env bash
set -euo pipefail

# Self-hosted PostgreSQL backup script
OUT_FILE="${1:-mintara-pg-backup-$(date -u +%Y%m%dT%H%M%SZ).sql.gz}"
COMPOSE_FILE="${MINTARA_COMPOSE_FILE:-deploy/docker-compose.yml}"
docker compose -f "$COMPOSE_FILE" exec -T postgres \
  pg_dump -U "${MINTARA_DB_USER:-mintara}" -d "${MINTARA_DB_NAME:-mintara}" | gzip > "$OUT_FILE"
chmod 600 "$OUT_FILE"
echo "Backup written with 0600 permissions to: $OUT_FILE"
