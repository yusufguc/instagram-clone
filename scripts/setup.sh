#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

# One signing key for the monolith and identity-service (ADR-0017): generated once, never replaced.
./scripts/ensure-jwt-key.sh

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

# notification-service likewise (ADR-0013).
echo "Ensuring database 'notification' exists..."
if ! docker compose exec -T postgres psql -U instaklon -d instaklon -tAc "SELECT 1 FROM pg_database WHERE datname = 'notification'" | grep -q 1; then
  docker compose exec -T postgres psql -U instaklon -d instaklon -c "CREATE DATABASE notification"
fi

# media-service likewise (ADR-0014).
echo "Ensuring database 'media' exists..."
if ! docker compose exec -T postgres psql -U instaklon -d instaklon -tAc "SELECT 1 FROM pg_database WHERE datname = 'media'" | grep -q 1; then
  docker compose exec -T postgres psql -U instaklon -d instaklon -c "CREATE DATABASE media"
fi

# identity-service likewise, with a database user of its own (ADR-0017).
echo "Ensuring database 'identity' exists..."
if ! docker compose exec -T postgres psql -U instaklon -d instaklon -tAc "SELECT 1 FROM pg_roles WHERE rolname = 'identity'" | grep -q 1; then
  docker compose exec -T postgres psql -U instaklon -d instaklon -c "CREATE ROLE identity LOGIN PASSWORD 'identity'"
fi
if ! docker compose exec -T postgres psql -U instaklon -d instaklon -tAc "SELECT 1 FROM pg_database WHERE datname = 'identity'" | grep -q 1; then
  docker compose exec -T postgres psql -U instaklon -d instaklon -c "CREATE DATABASE identity OWNER identity"
fi

./scripts/setup-garage.sh

if [[ "${1:-}" == "--with-app" ]]; then
  echo "Starting the gateway, API, moderation-service, notification-service, media-service and identity-service containers (built from services/*/Dockerfile; first build is slow)..."
  docker compose --profile app up -d --build app moderation-service notification-service media-service identity-service api-gateway
  echo "API through the gateway on http://localhost:8080 (docs: /swagger-ui.html), monolith itself on 127.0.0.1:8082 (actuator on 127.0.0.1:8083), moderation-service health on http://localhost:8091/actuator/health, notification-service health on http://localhost:8094/actuator/health, media-service health on http://localhost:8095/actuator/health (gRPC on 127.0.0.1:9085), identity-service health on http://localhost:8096/actuator/health"
  # Accounts are served by identity-service (ADR-0017 step 4b), which answers 503 on /api/auth/** until the monolith's accounts have
  # been copied to it. On a fresh clone there are none, and the script copies 0 of them, which opens it; on an existing database it
  # copies the real ones. It is the one-time switch and is safe to run again.
  ./scripts/switch-to-identity.sh --no-build
else
  echo "Accounts live in identity-service since ADR-0017 step 4b, which stays closed (503 on /api/auth/**) until the one-time copy: after the app containers are up, run scripts/switch-to-identity.sh once (setup.sh --with-app does it)."
fi

echo "Postgres on localhost:5433, Kafka on localhost:9092, Redis on localhost:6380, Garage (S3) on localhost:3900, NSFW model on localhost:8001, Jaeger UI on http://localhost:16686 (OTLP on 4318)"
echo "Next: ./mvnw -pl services/monolith -am spring-boot:run (API, :8082), ./mvnw -pl services/api-gateway spring-boot:run (gateway, :8080)"
echo "and ./mvnw -pl services/moderation-service -am spring-boot:run for moderation (without it uploaded posts stay PENDING), ./mvnw -pl services/notification-service -am spring-boot:run for notification-service, ./mvnw -pl services/media-service -am spring-boot:run for media-service (reads Garage, answers gRPC on :9085 to moderation-service), ./mvnw -pl services/identity-service -am spring-boot:run for identity-service (shadow, serves only its actuator on :8096), or ./scripts/seed.sh for fake data"
