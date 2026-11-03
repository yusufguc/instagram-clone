#!/usr/bin/env bash
# Usage: scripts/set-role.sh <email> <USER|ADMIN>
# The only way to make an admin: there is deliberately no API for it.
set -euo pipefail
cd "$(dirname "$0")/.."

if [ $# -ne 2 ] || [[ ! "$2" =~ ^(USER|ADMIN)$ ]]; then
  echo "usage: $0 <email> <USER|ADMIN>" >&2
  exit 2
fi
EMAIL="$1"
ROLE="$2"

# The email goes in as a psql variable, quoted by psql, never spliced into the SQL text.
UPDATED=$(printf '%s\n' "WITH changed AS (UPDATE users SET role = :'role' WHERE email = :'email' RETURNING 1) SELECT count(*) FROM changed;" |
  docker compose exec -T postgres psql -U instaklon -d instaklon -tA -v email="$EMAIL" -v role="$ROLE")

if [ "$UPDATED" != "1" ]; then
  echo "no user with email $EMAIL" >&2
  exit 1
fi

# The API caches users for a minute (and reads the role from that copy); drop it so the change applies at once.
docker compose exec -T redis redis-cli DEL "authUsersByEmail::$EMAIL" >/dev/null
echo "$EMAIL is now $ROLE"
