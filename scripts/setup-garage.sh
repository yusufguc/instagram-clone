#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# Fixed dev-only credentials — Garage generates random ones by default,
# these are imported instead so `docker compose up` behaves the same way
# every time, like the Postgres/Kafka dev credentials.
BUCKET="instaklon-media"
KEY_ID="GKe81be038c656c93a3a01f83e"
SECRET_KEY="c3e8ccd20011251f5a73dcbe838af65043dd2c3c2497817c25859ba0aaa0e4fe"

# moderation-service downloads the photos it scores with a key of its own that can only READ the bucket (ADR-0007;
# temporary, until media-service owns the photos). The same values are the defaults in
# services/moderation-service/src/main/resources/application.yml.
RO_KEY_ID="GK2f1b0a7c9d3e5a6b8c4d7e1f"
RO_SECRET_KEY="5d7a2c91e4b83f60a1c9d2e7b4f8036a5c1e9d7b3a2f4c6e8d0b1a3c5e7f9d2b"

# media-service reads the photos with a key of its own that can only READ the bucket (ADR-0014). Write permission is
# added when the upload moves into it (step 5), not before. The same values are the defaults in
# services/media-service/src/main/resources/application.yml.
MEDIA_KEY_ID="GK7d3c91ab5e20f48a6b1c9e3d"
MEDIA_SECRET_KEY="8f2b6c0a4e19d7358b3a5f1c9e72d04b6a8c3e5f7192b4d6083a1c5e7f9b2d4a"

echo "Waiting for Garage to accept connections..."
until docker compose exec -T garage /garage status >/dev/null 2>&1; do
  sleep 1
done

if docker compose exec -T garage /garage status 2>/dev/null | grep -q "NO ROLE ASSIGNED"; then
  echo "Assigning single-node cluster layout..."
  NODE_ID=$(docker compose exec -T garage /garage status 2>/dev/null | grep -E '^[0-9a-f]{16}\s' | awk '{print $1}')
  docker compose exec -T garage /garage layout assign -z dc1 -c 1G "$NODE_ID"
  docker compose exec -T garage /garage layout apply --version 1
fi

if ! docker compose exec -T garage /garage bucket list 2>/dev/null | grep -q "$BUCKET"; then
  echo "Creating bucket $BUCKET..."
  docker compose exec -T garage /garage bucket create "$BUCKET"
fi

if ! docker compose exec -T garage /garage key list 2>/dev/null | grep -q "$KEY_ID"; then
  echo "Importing dev access key..."
  docker compose exec -T garage /garage key import "$KEY_ID" "$SECRET_KEY" -n instaklon-app --yes
  docker compose exec -T garage /garage bucket allow --read --write "$BUCKET" --key "$KEY_ID"
fi

if ! docker compose exec -T garage /garage key list 2>/dev/null | grep -q "$RO_KEY_ID"; then
  echo "Importing read-only access key for moderation-service..."
  docker compose exec -T garage /garage key import "$RO_KEY_ID" "$RO_SECRET_KEY" -n moderation-service --yes
fi
# Idempotent, and also repairs a key that was ever given more than read access.
docker compose exec -T garage /garage bucket deny --write --owner "$BUCKET" --key "$RO_KEY_ID" >/dev/null
docker compose exec -T garage /garage bucket allow --read "$BUCKET" --key "$RO_KEY_ID" >/dev/null

if ! docker compose exec -T garage /garage key list 2>/dev/null | grep -q "$MEDIA_KEY_ID"; then
  echo "Importing read-only access key for media-service..."
  docker compose exec -T garage /garage key import "$MEDIA_KEY_ID" "$MEDIA_SECRET_KEY" -n media-service --yes
fi
# Idempotent, and also repairs a key that was ever given more than read access.
docker compose exec -T garage /garage bucket deny --write --owner "$BUCKET" --key "$MEDIA_KEY_ID" >/dev/null
docker compose exec -T garage /garage bucket allow --read "$BUCKET" --key "$MEDIA_KEY_ID" >/dev/null

echo "Garage ready: bucket=$BUCKET key=$KEY_ID (read/write), read-only keys: moderation-service=$RO_KEY_ID, media-service=$MEDIA_KEY_ID"
