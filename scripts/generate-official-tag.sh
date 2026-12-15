#!/usr/bin/env bash
# Mints a fresh 256-bit MINTARA_OFFICIAL_KEY and an AES-256-GCM authenticated
# unique 64-bit official image tag (`MINTARA-OFFICIAL-<16-HEX>`).
# Never commit the generated output to git; place it in `.env` or CI secrets.
set -euo pipefail

KEY="${MINTARA_OFFICIAL_KEY:-$(openssl rand -hex 32)}"
echo "MINTARA_OFFICIAL_KEY=${KEY}"
MINTARA_OFFICIAL_KEY="${KEY}" ./gradlew -q run --args="--mint-official-tag"
