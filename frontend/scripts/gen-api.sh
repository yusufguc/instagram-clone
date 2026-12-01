#!/bin/sh
# Generates src/api/schema.d.ts from the API documents of the running stack.
#
# The API is described by four documents, one per service that serves /api paths (ADR-0012, ADR-0013, ADR-0014): the
# monolith's at /v3/api-docs, notification-service's at /v3/api-docs/notifications, moderation-service's at
# /v3/api-docs/moderation and media-service's at /v3/api-docs/media, all served by the gateway. They are fetched, joined into one document, and the types are generated from that.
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
curl -fsS "$BASE/v3/api-docs/moderation" -o "$TMP/moderation.json"
curl -fsS "$BASE/v3/api-docs/media" -o "$TMP/media.json"

# The documents share two component names, bearerAuth and PostResponse (the admin queue returns the monolith's post JSON),
# and each is identical in every document that has it. join accepts that and stops with an error on a conflict instead of
# silently keeping one. Operation ids are unique across the four (the moderation ones are named approve_1 and reject_1
# on purpose, the monolith's follow-request endpoints are approve and reject; media-service's is uploadMedia).
npx --yes @redocly/cli@2.76.0 join "$TMP/monolith.json" "$TMP/notifications.json" "$TMP/moderation.json" "$TMP/media.json" \
  --without-x-tag-groups -o "$TMP/joined.json"

npx --yes openapi-typescript@7.13.0 "$TMP/joined.json" -o src/api/schema.d.ts
