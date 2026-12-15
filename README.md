# Mintara Backend

Tenant-isolated Ktor 3 backend for [Mintara](https://github.com/timpim-dev/Mintara-app), supporting **PostgreSQL**, **MySQL**, **Supabase**, **Firebase**, and **PocketBase**, plus a cryptographically secured **64-bit encrypted official image tag** (`:official`).

## Database Providers (Configured via `docker-compose.yml` + `.env`)

Copy `.env.example` to `.env` (`chmod 600 .env`) and choose your database backend:

| Provider | `MINTARA_DB_PROVIDER` | `COMPOSE_PROFILES` |
| --- | --- | --- |
| PostgreSQL (default) | `postgres` | `postgres` |
| MySQL 8 | `mysql` | `mysql` |
| PocketBase | `pocketbase` | `pocketbase` |
| Supabase | `supabase` | *(empty)* |
| Firebase / Firestore | `firebase` | *(empty)* |

```bash
docker compose --env-file .env up -d --build
```

## Official Docker Image (`:official`) & 64-Bit Encrypted Tag

Mint your unique AES-256-GCM authenticated 64-bit official tag locally (never commit keys):

```bash
./scripts/generate-official-tag.sh
```

Build with the `:official` tag and public 64-bit label:

```bash
docker build \
  --build-arg MINTARA_IMAGE_TAG=official \
  --build-arg MINTARA_OFFICIAL_TAG="MINTARA-OFFICIAL-XXXXXXXXXXXXXXXX" \
  -t ghcr.io/timpim-dev/mintara-backend:official .
```

Set `MINTARA_REQUIRE_OFFICIAL=true` alongside `MINTARA_OFFICIAL_KEY`, `MINTARA_OFFICIAL_TAG`, and `MINTARA_OFFICIAL_ENVELOPE` in your server `.env` so official deployments verify the 64-bit tag in constant time and expose `X-Mintara-Official-Tag` + `officialVerified: true` on `/health` and `/api/v1/capabilities`.

## Local Tests

```bash
./gradlew detekt test
./scripts/check-secrets.sh
```
