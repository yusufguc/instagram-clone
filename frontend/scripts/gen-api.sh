#!/bin/sh
# Generates src/api/schema.d.ts from the API documents of the running stack.
#
# The API is described by two documents, since the notification URLs moved to notification-service (ADR-0013): the
# monolith's at /v3/api-docs and notification-service's at /v3/api-docs/notifications, both served by the gateway. They
# are fetched, joined into one document, and the types are generated from that.
#
# API_DOCS_URL is the base URL of the gateway (default http://localhost:8080), not of a document.
set -eu

BASE="${API_DOCS_URL:-http://localhost:8080}"
BASE="${BASE%/}"
cd "$(dirname "$0")/.."

# Ignored by git (see .gitignore).
TMP=.tmp/openapi
mkdir -p "$TMP"
trap 'rm -rf "$TMP"' EXIT

curl -fsS "$BASE/v3/api-docs" -o "$TMP/monolith.json"
curl -fsS "$BASE/v3/api-docs/notifications" -o "$TMP/notifications.json"

# Both documents declare the same bearerAuth scheme and no other component name is shared (checked by join, which stops
# with an error on a conflict instead of silently keeping one).
npx --yes @redocly/cli@2.76.0 join "$TMP/monolith.json" "$TMP/notifications.json" \
  --without-x-tag-groups -o "$TMP/joined.json"

npx --yes openapi-typescript@7.13.0 "$TMP/joined.json" -o src/api/schema.d.ts
