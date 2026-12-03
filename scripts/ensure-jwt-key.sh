#!/usr/bin/env bash
# Makes sure the access-token signing key exists: secrets/jwt-private.pem, a PKCS#8 RSA-2048 key (ADR-0010, ADR-0017).
# docker-compose.yml hands this one file, read-only, to the monolith and to identity-service, so both sign with the same key
# and publish the same kid (the thumbprint of the public half) and a token signed by either is accepted everywhere. It also
# keeps access tokens valid across restarts, which an in-memory key does not.
#
# Never overwrites an existing key: replacing it would end every session. The directory is gitignored. It is a development
# key; production gets its key from wherever its secrets live (INSTAKLON_JWT_PRIVATE_KEY / _FILE).
#
#   scripts/ensure-jwt-key.sh
set -euo pipefail
cd "$(dirname "$0")/.."

KEY="secrets/jwt-private.pem"
if [[ -s "$KEY" ]]; then
  exit 0
fi
command -v openssl >/dev/null || { echo "openssl is needed to generate $KEY" >&2; exit 1; }

mkdir -p secrets
TMP="$(mktemp "secrets/.jwt-private.XXXXXX")"
trap 'rm -f "$TMP"' EXIT
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$TMP" 2>/dev/null
# The containers run as another user than this one and only read the file: group/other read keeps the bind mount readable.
chmod 644 "$TMP"
# A rename, so a second run racing this one cannot leave a half-written key; the loser's file is discarded, the winner's kept.
if [[ -s "$KEY" ]]; then
  exit 0
fi
mv "$TMP" "$KEY"
echo "Generated the development signing key $KEY (gitignored; never replaced once it exists)."
