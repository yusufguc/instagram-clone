#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# Fixed dev-only credentials — Garage generates random ones by default,
# these are imported instead so `docker compose up` behaves the same way
# every time, like the Postgres/Kafka dev credentials.
BUCKET="instaklon-media"
KEY_ID="GKe81be038c656c93a3a01f83e"
SECRET_KEY="c3e8ccd20011251f5a73dcbe838af65043dd2c3c2497817c25859ba0aaa0e4fe"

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

echo "Garage ready: bucket=$BUCKET key=$KEY_ID"
