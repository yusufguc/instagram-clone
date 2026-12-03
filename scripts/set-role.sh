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
# Accounts live in identity-service's database since ADR-0017 step 4b, and the role in the access token comes from there
# (the monolith's own users.role is only a copy of what it had before the switch and is no longer read for tokens).
DB="${IDENTITY_DB:-identity}"

# The email goes in as a psql variable, quoted by psql, never spliced into the SQL text.
UPDATED=$(printf '%s\n' "WITH changed AS (UPDATE users SET role = :'role' WHERE email = :'email' RETURNING 1) SELECT count(*) FROM changed;" |
  docker compose exec -T postgres psql -U instaklon -d "$DB" -tA -v email="$EMAIL" -v role="$ROLE")

if [ "$UPDATED" != "1" ]; then
  echo "no user with email $EMAIL" >&2
  exit 1
fi

echo "$EMAIL is now $ROLE"
# The role is a claim of the access token (ADR-0010): it applies to the next token, so it is live within 15 minutes
# (right away after the user signs in again or the frontend refreshes), not at once.
echo "Tokens already issued keep the old role until they expire (at most 15 minutes)."
