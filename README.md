<h1 align="center">Mintara Backend</h1>

<p align="center">
  <strong>Tenant-isolated Ktor 3 backend for <a href="https://github.com/timpim-dev/Mintara-app">Mintara</a> — supporting 5 database providers, a secured 64-bit encrypted official image tag, and a lite M3 Expressive Admin Dashboard.</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Docker_Hub-felix74000%2Fmintara--backend%3Aofficial-064C8C?style=for-the-badge" alt="Docker Hub" />
  <img src="https://img.shields.io/badge/Ktor_3-Kotlin_JVM_17-7F52FF?style=for-the-badge" alt="Ktor 3" />
  <img src="https://img.shields.io/badge/DBs-Postgres_%7C_MySQL_%7C_PocketBase_%7C_Supabase_%7C_Firebase-235205?style=for-the-badge" alt="5 Databases" />
</p>

---

## Architecture Highlights

- **API + Admin Split:** REST API served under `/api/v1/*` (and `/health`, `/api/health`, `/public/r/{token}`), while the base domain `/` serves a zero-framework, lite **M3 Expressive Admin Control Panel** behind strict `Host` domain checking and constant-time token login (`HttpOnly; SameSite=Strict` cookie).
- **Account &amp; Plan Enforcement:** Salted PBKDF2-HMAC-SHA256 account auth (`/api/v1/auth/register`, `/login`, `/me`) with server-side enforcement of **Free** vs **Pro (Monthly/Yearly) / Self-Hosted** quotas plus per-account custom overrides (storage MB, link limits, message length, AI Trade, commission images, suspend/unsuspend).
- **Secured 64-Bit Official Image Attestation:** AES-256-GCM authenticated 64-bit tag (`MINTARA-OFFICIAL-<16-HEX>`) verified at runtime against your private `MINTARA_OFFICIAL_KEY` (never stored in Git or image layers) and exposed via `X-Mintara-Official-Tag` and `/health`.
- **Safe Non-Conflicting Ports:** Binds only to `127.0.0.1:18473` (configurable via `MINTARA_HOST_PORT`), and keeps bundled databases strictly inside a private Docker bridge network with **zero exposed database host ports**.

---

## Quick Install (One-Command Deployer)

Prerequisites: **Docker Engine 24+** (`docker compose` v2) and **OpenSSL**.

### 1. Standard Self-Hosted Deploy (PostgreSQL — Recommended)
```bash
curl -fsSL https://raw.githubusercontent.com/timpim-dev/Mintara-backend/main/scripts/deploy-mintara.sh | env \
  MINTARA_DB_PROVIDER=postgres \
  MINTARA_HOST_PORT=18473 \
  MINTARA_ADMIN_DOMAIN=your-domain.example.com \
  bash
```

*(On ARM64 servers such as Oracle ARM or Raspberry Pi, add `MINTARA_IMAGE_TAG=official-arm64 \` before `bash`.)*

The installer automatically:
1. Creates `~/mintara-cloud` and downloads `docker-compose.yml` + SQL schemas.
2. Generates cryptographically random `MINTARA_JWT_SECRET`, `MINTARA_DB_PASSWORD`, and `MINTARA_ADMIN_BOOTSTRAP_TOKEN` into a `chmod 600 .env` file.
3. Pulls `felix74000/mintara-backend:official` and starts the stack on `127.0.0.1:18473`.
4. Verifies `http://127.0.0.1:18473/health`.

### 2. Retrieve Your Admin Dashboard Login Token
```bash
grep MINTARA_ADMIN_BOOTSTRAP_TOKEN ~/mintara-cloud/.env
```

---

## Choosing a Database Provider (5 Supported)

Set `MINTARA_DB_PROVIDER` (and `COMPOSE_PROFILES` in `.env` when editing manually):

| Provider | `MINTARA_DB_PROVIDER` | `COMPOSE_PROFILES` | Required Env Variables | Recommended When |
| --- | --- | --- | --- | --- |
| **PostgreSQL** *(Recommended)* | `postgres` | `postgres` | `MINTARA_DB_URL`, `MINTARA_DB_USER`, `MINTARA_DB_PASSWORD` | Best all-around: ACID ledgers, `JSONB`, zero lock-in, ~120 MB RAM |
| **MySQL 8** | `mysql` | `mysql` | `MINTARA_DB_URL=jdbc:mysql://mysql:3306/mintara`, `MINTARA_DB_USER`, `MINTARA_DB_PASSWORD` | You already operate MySQL |
| **PocketBase** | `pocketbase` | `pocketbase` | `POCKETBASE_URL`, `POCKETBASE_AUTH_TOKEN` *(or admin email/password)* | Ultra-low-RAM single-file SQLite setups |
| **Supabase** | `supabase` | *(empty)* | `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` | Managed hosted Postgres with no local DB container |
| **Firebase / Firestore** | `firebase` | *(empty)* | `FIREBASE_PROJECT_ID`, `GOOGLE_APPLICATION_CREDENTIALS` *(or `FIREBASE_SERVICE_ACCOUNT_JSON`)* | Google Cloud / Firestore environments |

---

## Reverse Proxy / Tunnel Setup (HTTPS Required)

Never expose `127.0.0.1:18473` directly over plain HTTP on the public internet.

### Option A: Cloudflare Tunnel (`cloudflared`) — Zero Open Firewall Ports
In **Cloudflare Zero Trust → Networks → Tunnels → Public Hostname**:
- **Hostname:** `cloud-minitra.felixx.dev` *(or your domain)*
- **Service:** `HTTP` → `127.0.0.1:18473`
- Leave **HTTP Host Header** untouched so `Host` and `X-Forwarded-Proto: https` pass through to Mintara's domain check and secure cookie flags.

Or via `config.yml`:
```yaml
ingress:
  - hostname: cloud-minitra.felixx.dev
    service: http://127.0.0.1:18473
```

### Option B: Caddy
```caddyfile
your-domain.example.com {
    reverse_proxy 127.0.0.1:18473
}
```

### Option C: Nginx
```nginx
location / {
    proxy_pass http://127.0.0.1:18473;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
}
```

---

## Official Docker Image (`:official`) &amp; 64-Bit Encrypted Tag

To mint a fresh AES-256-GCM 64-bit official attestation keypair locally (never commit the key!):

```bash
./scripts/generate-official-tag.sh
```

Pass the generated `MINTARA_OFFICIAL_TAG`, `MINTARA_OFFICIAL_ENVELOPE`, and `MINTARA_OFFICIAL_KEY` into your server `.env` and set `MINTARA_REQUIRE_OFFICIAL=true`.

---

## Backup, Restore &amp; Local Development

```bash
# Run Detekt static analysis & security/integration tests
./gradlew detekt test
./scripts/check-secrets.sh

# Build Docker image from source
docker build --build-arg MINTARA_IMAGE_TAG=self-hosted -t mintara-backend:local .

# PostgreSQL backup & restore
./scripts/backup-postgres.sh
./scripts/restore-postgres.sh <backup.sql.gz>
```

---

## Related

- Mobile App (Android + iOS): [timpim-dev/Mintara-app](https://github.com/timpim-dev/Mintara-app)
- Created by **7_starred_wix**
