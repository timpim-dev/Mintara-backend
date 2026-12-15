#!/usr/bin/env bash
set -euo pipefail

# Lightweight local secret-hygiene check for Mintara.
# CI additionally runs Gitleaks across full git history.

PATTERN='(sk_live_[0-9a-zA-Z]{16,}|rk_live_[0-9a-zA-Z]{16,}|AKIA[0-9A-Z]{16}|-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----|ghp_[0-9a-zA-Z]{30,}|xox[baprs]-[0-9a-zA-Z-]{10,})'

if git grep -I -E "$PATTERN" -- ':!scripts/check-secrets.sh' ':!docs/*' >/dev/null 2>&1; then
  echo "ERROR: Potential secret detected in tracked files!"
  git grep -I -n -E "$PATTERN" -- ':!scripts/check-secrets.sh' ':!docs/*'
  exit 1
fi

echo "PASS: No hardcoded secret patterns found in tracked source files."
