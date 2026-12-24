# Mintara Official Cloud & Self-Hosting Deployment Guide

## 1. Prerequisites
- Docker Engine 24+ and Docker Compose v2.
- A TLS-terminating reverse proxy (Caddy, Nginx, or Traefik) in front of `127.0.0.1:8080`. **Never expose Mintara over plain HTTP on the public internet.**

## 2. Select Your Database Provider (5 Supported Backends)
Copy [deploy/.env.example](../deploy/.env.example) to `deploy/.env` (`chmod 600 deploy/.env`) and set `MINTARA_DB_PROVIDER` (plus `COMPOSE_PROFILES` for bundled local containers):

| Provider | `MINTARA_DB_PROVIDER` | `COMPOSE_PROFILES` | Required Env Variables |
| --- | --- | --- | --- |
| **PostgreSQL** (default) | `postgres` | `postgres` | `MINTARA_DB_URL`, `MINTARA_DB_USER`, `MINTARA_DB_PASSWORD` |
| **MySQL 8** | `mysql` | `mysql` | `MINTARA_DB_URL=jdbc:mysql://mysql:3306/mintara`, `MINTARA_DB_USER`, `MINTARA_DB_PASSWORD` |
| **Supabase** | `supabase` | *(empty)* | `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` |
| **Firebase / Firestore** | `firebase` | *(empty)* | `FIREBASE_PROJECT_ID`, and `GOOGLE_APPLICATION_CREDENTIALS` or `FIREBASE_SERVICE_ACCOUNT_JSON` |
| **PocketBase** | `pocketbase` | `pocketbase` | `POCKETBASE_URL`, and `POCKETBASE_AUTH_TOKEN` (or `POCKETBASE_ADMIN_EMAIL` + `POCKETBASE_ADMIN_PASSWORD`) |

Generate strong random secrets for `MINTARA_JWT_SECRET` (32+ chars, `openssl rand -hex 32`) and `MINTARA_ADMIN_BOOTSTRAP_TOKEN`. The backend **fails fast** on startup if secrets or provider credentials are missing or left at placeholder values.

## 3. Official Docker Image (`:official`) & Secured 64-Bit Encrypted Tag
To distinguish official Mintara Cloud images from third-party forks:
1. Mint your unique AES-256-GCM authenticated 64-bit tag locally (never commit keys to Git):
   ```bash
   ./scripts/generate-official-tag.sh
   ```
   This outputs:
   - `MINTARA_OFFICIAL_KEY` (256-bit secret kept in runtime `.env` / CI secrets only)
   - `MINTARA_OFFICIAL_TAG=MINTARA-OFFICIAL-<16-HEX-64BIT>` (recognizable encrypted 64-bit identifier)
   - `MINTARA_OFFICIAL_ENVELOPE=v1:<iv>:<cipher+gcm-tag>` (tamper-proof AES-256-GCM verification envelope)
2. Build your official image with the `:official` tag and public 64-bit label (without baking the secret key into image layers):
   ```bash
   docker build -f backend/Dockerfile \
     --build-arg MINTARA_IMAGE_TAG=official \
     --build-arg MINTARA_OFFICIAL_TAG="MINTARA-OFFICIAL-XXXXXXXXXXXXXXXX" \
     -t ghcr.io/timpim-dev/mintara-backend:official .
   ```
3. Set `MINTARA_REQUIRE_OFFICIAL=true` on your official deployment. At startup, the backend decrypts and verifies `MINTARA_OFFICIAL_ENVELOPE` with `MINTARA_OFFICIAL_KEY` in constant time, exposing `X-Mintara-Official-Tag` and `officialVerified: true` on `/health` and `/api/v1/capabilities`.

## 4. Running Full vs. Lite Profiles
- **Multi-DB Compose (Postgres / MySQL / PocketBase / Supabase / Firebase):**
  ```bash
  docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --build
  ```
- **Lite PostgreSQL Profile** (256MB Postgres + 384MB Backend, full security preserved):
  ```bash
  docker compose -f deploy/docker-compose.lite.yml --env-file deploy/.env up -d --build
  ```
- Verify health: `curl -fsS http://127.0.0.1:8080/health` and `curl -fsS http://127.0.0.1:8080/api/v1/capabilities`.

## 5. Backup, Restore & Updates
- **Backup PostgreSQL (0600 permissions):** `./scripts/backup-postgres.sh`
- **Restore PostgreSQL:** `./scripts/restore-postgres.sh <backup.sql.gz>`
- **Updates:** Pull latest release, back up your database first, then run `docker compose -f deploy/docker-compose.yml --env-file deploy/.env up -d --build`.
