#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if docker compose exec -T postgres pg_isready -U instaklon -d instaklon >/dev/null 2>&1; then
  echo "postgres: healthy"
else
  echo "postgres: unreachable"
  exit 1
fi
