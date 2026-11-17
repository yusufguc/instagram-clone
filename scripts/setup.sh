#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

echo "Starting Postgres, Kafka, Redis, Garage, Jaeger, and the NSFW model (first run builds its image)..."
docker compose up -d

echo "Waiting for Postgres to accept connections..."
until docker compose exec -T postgres pg_isready -U instaklon -d instaklon >/dev/null 2>&1; do
  sleep 1
done

# moderation-service has a database of its own on the same server. The init script only runs on a new volume, so an
# existing one gets it here.
echo "Ensuring database 'moderation' exists..."
if ! docker compose exec -T postgres psql -U instaklon -d instaklon -tAc "SELECT 1 FROM pg_database WHERE datname = 'moderation'" | grep -q 1; then
  docker compose exec -T postgres psql -U instaklon -d instaklon -c "CREATE DATABASE moderation"
fi

./scripts/setup-garage.sh

if [[ "${1:-}" == "--with-app" ]]; then
  echo "Starting the API and moderation-service containers (built from services/*/Dockerfile; first build is slow)..."
  docker compose --profile app up -d --build app moderation-service
  echo "API on http://localhost:8080 (docs: /swagger-ui.html), moderation-service health on http://localhost:8081/actuator/health"
fi

echo "Postgres on localhost:5433, Kafka on localhost:9092, Redis on localhost:6380, Garage (S3) on localhost:3900, NSFW model on localhost:8001, Jaeger UI on http://localhost:16686 (OTLP on 4318)"
echo "Next: ./mvnw -pl services/monolith -am spring-boot:run to start the API and ./mvnw -pl services/moderation-service -am spring-boot:run"
echo "for moderation (without it uploaded posts stay PENDING), or ./scripts/seed.sh for fake data"
