#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# Fixed dev-only credentials — Garage generates random ones by default,
# these are imported instead so `docker compose up` behaves the same way
# every time, like the Postgres/Kafka dev credentials.
BUCKET="instaklon-media"
KEY_ID="GKe81be038c656c93a3a01f83e"
SECRET_KEY="c3e8ccd20011251f5a73dcbe838af65043dd2c3c2497817c25859ba0aaa0e4fe"

# moderation-service used to download the photos with a read-only key of its own (ADR-0007). Since ADR-0014 step 3 it gets
# them from media-service over gRPC and has no Garage key: this script no longer creates one. A key that an earlier run
# created (named moderation-service, GK2f1b0a7c9d3e5a6b8c4d7e1f) is deliberately NOT deleted, so going back to the
# previous version of the service still works; remove it by hand when that is no longer wanted:
#   docker compose exec garage /garage key delete --yes GK2f1b0a7c9d3e5a6b8c4d7e1f

# media-service has a key of its own that can READ and WRITE the bucket but does not own it (ADR-0014). Write permission is
# given now because the upload moved into media-service in step 5: it writes the photo and its thumbnail. The monolith
# keeps its own key until step 6 deletes the monolith's media code. The same values are the defaults in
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

if ! docker compose exec -T garage /garage key list 2>/dev/null | grep -q "$MEDIA_KEY_ID"; then
  echo "Importing access key for media-service..."
  docker compose exec -T garage /garage key import "$MEDIA_KEY_ID" "$MEDIA_SECRET_KEY" -n media-service --yes
fi
# Idempotent. Read and write, never owner: it cannot change the bucket's settings or delete the bucket (also repairs a key
# that was ever given owner permission, or that still has the read-only grant of steps 1 to 4).
docker compose exec -T garage /garage bucket deny --owner "$BUCKET" --key "$MEDIA_KEY_ID" >/dev/null
docker compose exec -T garage /garage bucket allow --read --write "$BUCKET" --key "$MEDIA_KEY_ID" >/dev/null

echo "Garage ready: bucket=$BUCKET key=$KEY_ID (read/write), media-service=$MEDIA_KEY_ID (read/write)"
