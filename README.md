# Mintara Backend

Tenant-isolated Ktor 3 backend for [Mintara](https://github.com/timpim-dev/Mintara-app), supporting **PostgreSQL**, **MySQL**, **Supabase**, **Firebase**, and **PocketBase**, plus a cryptographically secured **64-bit encrypted official image tag** (`:official`) and a lite M3 Expressive **Admin Dashboard** at `/` (`cloud-minitra.felixx.dev`).

## One-Command Deploy (Safe Non-Conflicting Port `18473`)

Pulls `felix74000/mintara-backend:official`, generates strong secrets (`chmod 600 .env`), keeps the database strictly internal to the Docker network (zero common ports opened), and binds the backend only to `127.0.0.1:18473` for your reverse proxy:

```bash
curl -fsSL https://raw.githubusercontent.com/timpim-dev/Mintara-backend/main/scripts/deploy-mintara.sh | bash
```

Optional environment overrides (pass before `bash`):
- `MINTARA_DB_PROVIDER=postgres` (default — recommended) | `mysql` | `pocketbase` | `supabase` | `firebase`
- `MINTARA_HOST_PORT=18473` (change to any free localhost port)
- `MINTARA_ADMIN_DOMAIN=cloud-minitra.felixx.dev`
- `MINTARA_OFFICIAL_TAG`, `MINTARA_OFFICIAL_ENVELOPE`, `MINTARA_OFFICIAL_KEY` (enables strict AES-256-GCM 64-bit official verification)

## Database Providers

| Provider | `MINTARA_DB_PROVIDER` | `COMPOSE_PROFILES` | Best For |
| --- | --- | --- | --- |
| **PostgreSQL** *(Recommended)* | `postgres` | `postgres` | ACID financial ledgers, `JSONB` sync, zero vendor lock-in |
| MySQL 8 | `mysql` | `mysql` | Teams already operating MySQL |
| PocketBase | `pocketbase` | `pocketbase` | Ultra-light single-file SQLite + built-in admin |
| Supabase | `supabase` | *(empty)* | Managed Postgres without hosting a DB container |
| Firebase / Firestore | `firebase` | *(empty)* | Google Cloud / Firestore environments |

## Local Tests

```bash
./gradlew detekt test
./scripts/check-secrets.sh
```
