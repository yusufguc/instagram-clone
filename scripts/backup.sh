#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

mkdir -p backups
timestamp=$(date +%Y%m%d-%H%M%S)
file="backups/instaklon-${timestamp}.sql"

docker compose exec -T postgres pg_dump -U instaklon instaklon > "$file"

echo "Backup written to $file"
