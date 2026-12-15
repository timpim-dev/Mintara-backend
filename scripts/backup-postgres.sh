#!/usr/bin/env bash
set -euo pipefail

# Self-hosted PostgreSQL backup script
OUT_FILE="${1:-mintara-pg-backup-$(date -u +%Y%m%dT%H%M%SZ).sql.gz}"
docker compose -f deploy/docker-compose.yml exec -T db \
  pg_dump -U "${MINTARA_DB_USER:-mintara}" -d mintara | gzip > "$OUT_FILE"
chmod 600 "$OUT_FILE"
echo "Backup written with 0600 permissions to: $OUT_FILE"
