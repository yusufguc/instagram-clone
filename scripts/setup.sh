#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

echo "Starting Postgres..."
docker compose up -d postgres

echo "Waiting for Postgres to accept connections..."
until docker compose exec -T postgres pg_isready -U instaklon -d instaklon >/dev/null 2>&1; do
  sleep 1
done

echo "Postgres is ready on localhost:5433"
echo "Next: ./scripts/seed.sh to populate fake data"
