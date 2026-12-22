#!/usr/bin/env bash
# ==============================================================================
# Mintara Backend One-Command Deployer
# Uses non-conflicting localhost port 18473 by default (database stays strictly
# internal on Docker bridge network — zero common ports exposed).
# ==============================================================================
set -euo pipefail

DEPLOY_DIR="${MINTARA_DEPLOY_DIR:-$HOME/mintara-cloud}"
DB_PROVIDER="${MINTARA_DB_PROVIDER:-postgres}"
HOST_PORT="${MINTARA_HOST_PORT:-18473}"
ADMIN_DOMAIN="${MINTARA_ADMIN_DOMAIN:-cloud-minitra.felixx.dev}"
IMAGE_REPO="${MINTARA_IMAGE:-felix74000/mintara-backend}"
IMAGE_TAG="${MINTARA_IMAGE_TAG:-official}"
RAW_BASE="https://raw.githubusercontent.com/timpim-dev/Mintara-backend/main"

command -v docker >/dev/null 2>&1 || { echo "Error: docker is required."; exit 1; }
command -v openssl >/dev/null 2>&1 || { echo "Error: openssl is required."; exit 1; }

mkdir -p "$DEPLOY_DIR/src/main/resources/db"
cd "$DEPLOY_DIR"

echo "[1/4] Downloading Mintara Compose & DB schemas into $DEPLOY_DIR..."
curl -fsSL "$RAW_BASE/docker-compose.yml" -o docker-compose.yml
curl -fsSL "$RAW_BASE/src/main/resources/db/V001__initial_postgres.sql" -o src/main/resources/db/V001__initial_postgres.sql
curl -fsSL "$RAW_BASE/src/main/resources/db/V001__initial_mysql.sql" -o src/main/resources/db/V001__initial_mysql.sql

case "$DB_PROVIDER" in
  postgres)
    PROFILES="postgres"
    DB_URL="${MINTARA_DB_URL:-jdbc:postgresql://postgres:5432/mintara}"
    ;;
  mysql)
    PROFILES="mysql"
    DB_URL="${MINTARA_DB_URL:-jdbc:mysql://mysql:3306/mintara}"
    ;;
  pocketbase)
    PROFILES="pocketbase"
    DB_URL=""
    ;;
  supabase|firebase)
    PROFILES=""
    DB_URL="${MINTARA_DB_URL:-}"
    ;;
  *)
    echo "Unsupported MINTARA_DB_PROVIDER='$DB_PROVIDER' (use postgres|mysql|pocketbase|supabase|firebase)"
    exit 1
    ;;
esac

if [ ! -f .env ]; then
  echo "[2/4] Generating secure .env (chmod 600)..."
  JWT_SECRET="${MINTARA_JWT_SECRET:-$(openssl rand -hex 32)}"
  DB_PASS="${MINTARA_DB_PASSWORD:-$(openssl rand -hex 24)}"
  ADMIN_TOKEN="${MINTARA_ADMIN_BOOTSTRAP_TOKEN:-$(openssl rand -hex 24)}"
  STATE_KEY="${MINTARA_STATE_ENCRYPTION_KEY:-$(openssl rand -hex 32)}"
  REQ_OFFICIAL="false"
  if [ -n "${MINTARA_OFFICIAL_KEY:-}" ] && [ -n "${MINTARA_OFFICIAL_ENVELOPE:-}" ] && [ -n "${MINTARA_OFFICIAL_TAG:-}" ]; then
    REQ_OFFICIAL="true"
  fi

  umask 077
  cat > .env <<EOF
MINTARA_IMAGE=${IMAGE_REPO}
MINTARA_IMAGE_TAG=${IMAGE_TAG}
MINTARA_HOST_PORT=${HOST_PORT}
MINTARA_ADMIN_DOMAIN=${ADMIN_DOMAIN}
MINTARA_STRICT_ADMIN_DOMAIN=true

MINTARA_OFFICIAL_TAG=${MINTARA_OFFICIAL_TAG:-}
MINTARA_OFFICIAL_ENVELOPE=${MINTARA_OFFICIAL_ENVELOPE:-}
MINTARA_OFFICIAL_KEY=${MINTARA_OFFICIAL_KEY:-}
MINTARA_REQUIRE_OFFICIAL=${REQ_OFFICIAL}

MINTARA_DB_PROVIDER=${DB_PROVIDER}
COMPOSE_PROFILES=${PROFILES}
MINTARA_DB_NAME=mintara
MINTARA_DB_URL=${DB_URL}
MINTARA_DB_USER=mintara
MINTARA_DB_PASSWORD=${DB_PASS}

SUPABASE_URL=${SUPABASE_URL:-}
SUPABASE_SERVICE_ROLE_KEY=${SUPABASE_SERVICE_ROLE_KEY:-}
FIREBASE_PROJECT_ID=${FIREBASE_PROJECT_ID:-}
GOOGLE_APPLICATION_CREDENTIALS=${GOOGLE_APPLICATION_CREDENTIALS:-}
FIREBASE_SERVICE_ACCOUNT_JSON=${FIREBASE_SERVICE_ACCOUNT_JSON:-}
POCKETBASE_URL=${POCKETBASE_URL:-http://pocketbase:8090}
POCKETBASE_AUTH_TOKEN=${POCKETBASE_AUTH_TOKEN:-}

MINTARA_JWT_SECRET=${JWT_SECRET}
MINTARA_ADMIN_BOOTSTRAP_TOKEN=${ADMIN_TOKEN}
MINTARA_STATE_ENCRYPTION_KEY=${STATE_KEY}
CLAMAV_HOST=${CLAMAV_HOST:-}
CLAMAV_PORT=${CLAMAV_PORT:-3310}
MINTARA_ALLOW_UNSCANNED_QUARANTINE=${MINTARA_ALLOW_UNSCANNED_QUARANTINE:-false}
MINTARA_REQUIRE_EMAIL_2FA=${MINTARA_REQUIRE_EMAIL_2FA:-true}
MINTARA_ADMIN_EMAIL=${MINTARA_ADMIN_EMAIL:-}
SMTP_HOST=${SMTP_HOST:-}
SMTP_PORT=${SMTP_PORT:-587}
SMTP_USER=${SMTP_USER:-}
SMTP_PASS=${SMTP_PASS:-}
SMTP_FROM=${SMTP_FROM:-}
SMTP_USE_TLS=${SMTP_USE_TLS:-true}
EOF
  chmod 600 .env
  GENERATED_NEW_ENV="true"
else
  echo "[2/4] Existing .env found — preserving secrets."
  GENERATED_NEW_ENV="false"
fi

echo "[3/4] Pulling ${IMAGE_REPO}:${IMAGE_TAG} and starting services..."
docker compose --env-file .env pull
docker compose --env-file .env up -d --no-build

echo "[4/4] Checking health on http://127.0.0.1:${HOST_PORT}/health ..."
for i in $(seq 1 20); do
  if curl -fsS "http://127.0.0.1:${HOST_PORT}/health" >/dev/null 2>&1; then
    echo ""
    curl -fsS "http://127.0.0.1:${HOST_PORT}/health"
    echo ""
    echo ""
    echo "Mintara Backend is LIVE on 127.0.0.1:${HOST_PORT} (DB: ${DB_PROVIDER})"
    echo "Point your reverse proxy (Caddy/Nginx/Traefik) for https://${ADMIN_DOMAIN} -> http://127.0.0.1:${HOST_PORT}"
    if [ "$GENERATED_NEW_ENV" = "true" ]; then
      echo "Admin Token saved in $DEPLOY_DIR/.env (MINTARA_ADMIN_BOOTSTRAP_TOKEN)."
    fi
    exit 0
  fi
  sleep 2
done

echo "Container started; check logs with: cd $DEPLOY_DIR && docker compose logs -f backend"
