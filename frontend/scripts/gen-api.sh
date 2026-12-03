#!/bin/sh
# Generates src/api/schema.d.ts from the API documents of the running stack.
#
# The API is described by five documents, one per service that serves /api paths (ADR-0012, ADR-0013, ADR-0014, ADR-0017): the
# monolith's at /v3/api-docs, notification-service's at /v3/api-docs/notifications, moderation-service's at
# /v3/api-docs/moderation, media-service's at /v3/api-docs/media and identity-service's at /v3/api-docs/identity, all served
# by the gateway. They are fetched, joined into one document, and the types are generated from that.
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
curl -fsS "$BASE/v3/api-docs/identity" -o "$TMP/identity.json"

# Until ADR-0017 step 5 removes them, the monolith's document still lists its own /api/auth/* endpoints, the same four as
# identity-service's. The join would stop on the duplicate paths, and the gateway sends these URLs to identity-service, so
# the monolith's copies are dropped here and the auth types come from identity's document. Only the paths are dropped; the
# monolith's LoginRequest, RegisterRequest and AuthResponse schemas stay, identical to identity's (same source files; a test in
# identity-service holds its operation ids and required fields), which the join accepts. Delete this step with the endpoints in step 5.
node -e '
const fs = require("fs");
const file = process.argv[1];
const doc = JSON.parse(fs.readFileSync(file, "utf8"));
for (const path of Object.keys(doc.paths)) {
  if (path.startsWith("/api/auth/")) delete doc.paths[path];
}
fs.writeFileSync(file, JSON.stringify(doc));
' "$TMP/monolith.json"

# The documents share component names: bearerAuth in all five, PostResponse (the admin queue returns the monolith's post JSON)
# and, until step 5, LoginRequest, RegisterRequest and AuthResponse (the monolith's and identity's), and each is identical in
# every document that has it. join accepts that and stops with an error on a conflict instead of
# silently keeping one. Operation ids are unique across the five (the moderation ones are named approve_1 and reject_1
# on purpose, the monolith's follow-request endpoints are approve and reject; media-service's is uploadMedia; the auth ones
# are identity's, the monolith's having been dropped above).
npx --yes @redocly/cli@2.76.0 join "$TMP/monolith.json" "$TMP/notifications.json" "$TMP/moderation.json" "$TMP/media.json" "$TMP/identity.json" \
  --without-x-tag-groups -o "$TMP/joined.json"

npx --yes openapi-typescript@7.13.0 "$TMP/joined.json" -o src/api/schema.d.ts
