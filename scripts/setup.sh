#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

echo "Starting Postgres, Kafka, Redis, Garage, and the NSFW model (first run builds its image)..."
docker compose up -d

echo "Waiting for Postgres to accept connections..."
until docker compose exec -T postgres pg_isready -U instaklon -d instaklon >/dev/null 2>&1; do
  sleep 1
done

./scripts/setup-garage.sh

if [[ "${1:-}" == "--with-app" ]]; then
  echo "Starting the API container (built from services/monolith/Dockerfile; first build is slow)..."
  docker compose --profile app up -d --build app
  echo "API on http://localhost:8080 (docs: /swagger-ui.html)"
fi

echo "Postgres on localhost:5433, Kafka on localhost:9092, Redis on localhost:6380, Garage (S3) on localhost:3900, NSFW model on localhost:8001"
echo "Next: ./mvnw -pl services/monolith -am spring-boot:run to start the API, or ./scripts/seed.sh for fake data"
