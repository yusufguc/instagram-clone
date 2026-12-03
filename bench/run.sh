#!/usr/bin/env bash
# Runs the fixed load test against the current commit, N times, and writes the results to
# bench/results/<version>/<UTC yyyymmdd-HHMM>-<sha7>/. See bench/README.md.
#
#   bench/run.sh <version> [--runs N] [--stress] [--smoke] [--traced] [--allow-dirty] [--keep]
#   bench/run.sh <version> --prepare-only [--pre-switch] [--allow-dirty]       (used by bench/switch-rehearsal.sh)
#
# Since ADR-0017 step 4b the stack starts already switched: the gateway sends /api/auth/** to identity-service (which takes the
# registrations and logins of the setup phase from the first request), the monolith is frozen for auth and every service
# verifies tokens against identity's key set. Every run resets identity's database (identity_bench: users, refresh_tokens,
# identity_import_runs, outbox) with the others.
#
# --prepare-only: build, start the infrastructure, reset the bench state, start the application, and stop there (no k6, no results
# folder, the stack is left running). --pre-switch adds bench/compose.pre-switch.yml, which restores the configuration BEFORE the
# switch (accounts at the monolith). Together they give bench/switch-rehearsal.sh its starting point, with the reset logic of this file.
set -euo pipefail
cd "$(dirname "$0")/.."

usage() {
  echo "usage: bench/run.sh <version> [--runs N] [--stress] [--smoke] [--traced] [--allow-dirty] [--keep] [--prepare-only [--pre-switch]]" >&2
  exit 2
}

VERSION=""
RUNS=3
MODE=full
TRACED=false
ALLOW_DIRTY=false
KEEP=false
PREPARE_ONLY=false
PRE_SWITCH=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --runs) RUNS="${2:?--runs needs a number}"; shift 2 ;;
    --stress) MODE=stress; shift ;;
    --smoke) MODE=smoke; shift ;;
    --traced) TRACED=true; shift ;;
    --allow-dirty) ALLOW_DIRTY=true; shift ;;
    --keep) KEEP=true; shift ;;
    --prepare-only) PREPARE_ONLY=true; shift ;;
    --pre-switch) PRE_SWITCH=true; shift ;;
    -*) usage ;;
    *) [[ -z "$VERSION" ]] || usage; VERSION="$1"; shift ;;
  esac
done
[[ -n "$VERSION" ]] || usage
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || usage
[[ "$PRE_SWITCH" == false || "$PREPARE_ONLY" == true ]] || { echo "--pre-switch is only for --prepare-only (a measured run is always of the switched stack)" >&2; exit 2; }

# Never the developer's database: these are the only names this script ever drops or flushes.
BENCH_DB="instaklon_bench"
BENCH_REDIS_DB=1
BENCH_BUCKET="instaklon-bench"
MOD_BENCH_DB="moderation_bench"
NOTIF_BENCH_DB="notification_bench"
MEDIA_BENCH_DB="media_bench"
# identity-service has a database user of its own (ADR-0017): the bench database is owned by it, like `identity` is in development.
IDENTITY_BENCH_DB="identity_bench"
IDENTITY_DB_USER="identity"

# Measured runs are untraced (sampling 0, no Jaeger) so they stay comparable with versions before tracing existed.
# --traced samples everything and starts Jaeger, to report what tracing costs; the compose overlay reads the variable.
DC=(docker compose -f docker-compose.yml -f bench/compose.bench.yml)
[[ "$PRE_SWITCH" != true ]] || DC+=(-f bench/compose.pre-switch.yml)
DC+=(--profile app --profile bench)
if [[ "$TRACED" == true ]]; then
  export BENCH_TRACING_SAMPLING=1.0
  DC+=(--profile tracing)
else
  export BENCH_TRACING_SAMPLING=0
fi
PROM_URL="http://localhost:9090"

# --- preconditions -----------------------------------------------------------------------------------------------

command -v docker >/dev/null || { echo "docker is not installed" >&2; exit 1; }
K6_VERSION="not used (--prepare-only)"
if [[ "$PREPARE_ONLY" != true ]]; then
  command -v k6 >/dev/null || { echo "k6 is not installed (brew install k6)" >&2; exit 1; }
  K6_VERSION="$(k6 version | head -n 1)"
fi

# A laptop that goes to sleep mid-run breaks every open connection and stretches a 5-minute run over the sleep:
# the first v0 attempt lost a whole run that way. caffeinate keeps the machine awake for as long as this script runs.
if command -v caffeinate >/dev/null; then
  caffeinate -i -w $$ &
fi
# Low Power Mode lowers CPU performance, so results taken with it are not comparable; battery alone is not a problem
# on Apple silicon. Record both and refuse Low Power Mode.
# awk reads the whole output: with head, pmset can get SIGPIPE when it prints more lines (a low-battery warning), and
# under pipefail that ended the script silently with status 141.
POWER_SOURCE="$(pmset -g batt 2>/dev/null | awk 'NR == 1' | sed -E "s/.*'(.*)'.*/\1/")"
LOW_POWER_MODE="$(pmset -g 2>/dev/null | awk '/lowpowermode/ {print $2}')"
if [[ "$LOW_POWER_MODE" == "1" ]]; then
  echo "Low Power Mode is on; it slows the CPU and makes results incomparable. Turn it off first." >&2
  exit 1
fi

# The harness owns the application containers; stop leftovers first so they are not mistaken for something else on their ports.
APP_SERVICES=(api-gateway app moderation-service notification-service media-service identity-service)
"${DC[@]}" stop "${APP_SERVICES[@]}" >/dev/null 2>&1 || true
for port in 8080 8081 8082 8083 8084 8090 8091 8094 8095 8085 9085 8086 8096; do
  if lsof -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "Something else is listening on :$port (a dev service started with mvnw?). Stop it first." >&2
    exit 1
  fi
done

# Results are untracked files too, so they must not make the tree look dirty for the next run.
if [[ -n "$(git status --porcelain -- . ':(exclude)bench/results')" ]]; then
  DIRTY=true
  if [[ "$ALLOW_DIRTY" != true ]]; then
    echo "The git tree is dirty; commit first so the measurement names an exact commit (or pass --allow-dirty)." >&2
    exit 1
  fi
else
  DIRTY=false
fi
SHA="$(git rev-parse HEAD)"
SHA7="${SHA:0:7}"

SUFFIX=""
[[ "$MODE" == stress ]] && SUFFIX="-stress"
[[ "$MODE" == smoke ]] && SUFFIX="-smoke"
[[ "$TRACED" == true ]] && SUFFIX="${SUFFIX}-traced"
OUT="bench/results/${VERSION}/$(date -u +%Y%m%d-%H%M)-${SHA7}${SUFFIX}"
# --prepare-only leaves no results folder; meta.json below goes to a scratch directory that is removed at the end.
if [[ "$PREPARE_ONLY" == true ]]; then OUT="$(mktemp -d)"; fi
mkdir -p "$OUT"
echo "Results: $OUT (mode=$MODE, traced=$TRACED, runs=$RUNS, sha=$SHA7, dirty=$DIRTY)"

# --- infrastructure ----------------------------------------------------------------------------------------------

# The monolith and identity-service sign with one key (ADR-0017): a file in secrets/, made once and never replaced, mounted by
# the compose files (docker-compose.yml, `secrets:`). Without it compose would refuse to start them.
./scripts/ensure-jwt-key.sh

echo "Building the app image from the working tree..."
"${DC[@]}" build "${APP_SERVICES[@]}"

echo "Starting infrastructure..."
"${DC[@]}" up -d postgres kafka redis garage nsfw-model
"${DC[@]}" up -d --no-deps prometheus grafana
[[ "$TRACED" != true ]] || "${DC[@]}" up -d --no-deps jaeger

until "${DC[@]}" exec -T postgres pg_isready -U instaklon -d postgres >/dev/null 2>&1; do sleep 1; done

# identity-service's database user: scripts/setup.sh makes it for the development database, and the bench database is owned by
# it too, so the role has to exist here even on a Postgres volume that never saw setup.sh. Created only when missing.
if ! "${DC[@]}" exec -T postgres psql -U instaklon -d postgres -tAc "SELECT 1 FROM pg_roles WHERE rolname = '${IDENTITY_DB_USER}'" | grep -q 1; then
  "${DC[@]}" exec -T postgres psql -U instaklon -d postgres -v ON_ERROR_STOP=1 -c "CREATE ROLE ${IDENTITY_DB_USER} LOGIN PASSWORD 'identity'" >/dev/null
fi

echo "Preparing the Garage bucket $BENCH_BUCKET..."
until "${DC[@]}" exec -T garage /garage status >/dev/null 2>&1; do sleep 1; done
if "${DC[@]}" exec -T garage /garage status 2>/dev/null | grep -q "NO ROLE ASSIGNED"; then
  NODE_ID="$("${DC[@]}" exec -T garage /garage status 2>/dev/null | grep -E '^[0-9a-f]{16}\s' | awk '{print $1}')"
  "${DC[@]}" exec -T garage /garage layout assign -z dc1 -c 1G "$NODE_ID"
  "${DC[@]}" exec -T garage /garage layout apply --version 1
fi
if ! "${DC[@]}" exec -T garage /garage bucket list 2>/dev/null | grep -q "$BENCH_BUCKET"; then
  "${DC[@]}" exec -T garage /garage bucket create "$BENCH_BUCKET"
fi
# Only media-service has a Garage key (ADR-0014): the monolith has none since step 6 and moderation-service none since step 3.
# media-service's key is imported by scripts/setup-garage.sh, here only when missing.
MEDIA_KEY_ID="$(sed -n 's/^MEDIA_SERVICE_MEDIA_ACCESS_KEY=//p' .env.example)"
MEDIA_SECRET_KEY="$(sed -n 's/^MEDIA_SERVICE_MEDIA_SECRET_KEY=//p' .env.example)"
[[ -n "$MEDIA_KEY_ID" && -n "$MEDIA_SECRET_KEY" ]] || { echo "media-service key not found in .env.example" >&2; exit 1; }
if ! "${DC[@]}" exec -T garage /garage key list 2>/dev/null | grep -q "$MEDIA_KEY_ID"; then
  "${DC[@]}" exec -T garage /garage key import "$MEDIA_KEY_ID" "$MEDIA_SECRET_KEY" -n media-service --yes
fi
# Granting again is harmless, so it is not guarded. Read and write, not owner: media-service writes the uploads and deletes
# orphans (ADR-0014 steps 5 and 6).
"${DC[@]}" exec -T garage /garage bucket deny --owner "$BENCH_BUCKET" --key "$MEDIA_KEY_ID" >/dev/null
"${DC[@]}" exec -T garage /garage bucket allow --read --write "$BENCH_BUCKET" --key "$MEDIA_KEY_ID" >/dev/null

# --- meta.json ---------------------------------------------------------------------------------------------------

# The budget is read from the running containers, so meta.json records what was really enforced.
META_OUT="$OUT" META_VERSION="$VERSION" META_SHA="$SHA" META_DIRTY="$DIRTY" META_MODE="$MODE" META_RUNS="$RUNS" \
META_K6="$K6_VERSION" META_DOCKER="$(docker --version)" \
META_HOST_MODEL="$(sysctl -n hw.model)" META_HOST_CPU="$(sysctl -n machdep.cpu.brand_string)" \
META_HOST_NCPU="$(sysctl -n hw.ncpu)" META_HOST_MEM="$(sysctl -n hw.memsize)" \
META_VM_NCPU="$(docker info --format '{{.NCPU}}')" META_VM_MEM="$(docker info --format '{{.MemTotal}}')" \
META_TRACED="$TRACED" META_POWER="$POWER_SOURCE" META_LOW_POWER="${LOW_POWER_MODE:-unknown}" \
python3 - <<'EOF'
import json, os, subprocess, datetime
e = os.environ
budget = {}
names = subprocess.run(["docker", "ps", "--format", "{{.Names}}", "--filter", "name=instaklon-"],
                       capture_output=True, text=True).stdout.split()
for name in sorted(names):
    cfg = json.loads(subprocess.run(["docker", "inspect", name], capture_output=True, text=True).stdout)[0]["HostConfig"]
    budget[name] = {"cpus": cfg["NanoCpus"] / 1e9, "memory_mib": cfg["Memory"] // (1024 * 1024)}
meta = {
    "version": e["META_VERSION"], "git_sha": e["META_SHA"], "dirty": e["META_DIRTY"] == "true",
    "mode": e["META_MODE"], "traced": e["META_TRACED"] == "true", "runs": int(e["META_RUNS"]),
    "date_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
    "k6": e["META_K6"], "docker": e["META_DOCKER"],
    "host": {"model": e["META_HOST_MODEL"], "cpu": e["META_HOST_CPU"], "ncpu": int(e["META_HOST_NCPU"]),
             "memory_bytes": int(e["META_HOST_MEM"])},
    "docker_vm": {"ncpu": int(e["META_VM_NCPU"]), "memory_bytes": int(e["META_VM_MEM"])},
    "power_source": e["META_POWER"],
    "low_power_mode": e["META_LOW_POWER"],
    "resource_budget": budget,
}
with open(os.path.join(e["META_OUT"], "meta.json"), "w") as f:
    json.dump(meta, f, indent=2)
EOF

# --- one run -----------------------------------------------------------------------------------------------------

STATS_PID=""
cleanup() {
  [[ -z "$STATS_PID" ]] || kill "$STATS_PID" 2>/dev/null || true
}
trap cleanup EXIT

KAFKA_BIN="/opt/kafka/bin"
# Topics and consumer groups of the application, spelled out ONCE: the delete loop and the wait loop below are both built
# from these two lists, so they cannot drift apart (v0 to v2 listed six topics in two places, and post-reviewed and
# review-item-seeded were in neither). The names are those of libs/events Topics.java; every topic the services declare
# has a .DLT sibling in the list too, whether or not a service creates it (deleting a missing topic is harmless).
# The groups are the ones the services use: instaklon-moderation is the monolith's default group (post-moderated,
# post-reviewed), instaklon-core-users (user-events, ADR-0017 step 3), moderation-service, notification-service, media-service and
# identity-service (its default group; identity-service-import reads identity-imports) name theirs.
BASE_TOPICS=(post-uploaded post-moderated notifications post-reviewed review-item-seeded user-events notification-imports media-imports identity-imports)
KAFKA_TOPICS=("${BASE_TOPICS[@]}")
for t in "${BASE_TOPICS[@]}"; do KAFKA_TOPICS+=("$t.DLT"); done   # 18 in all
KAFKA_GROUPS=(instaklon-moderation instaklon-core-users moderation-service notification-service media-service identity-service identity-service-import)
# Kafka keeps them across runs, so a message a service had not read when the previous run ended (or a group's old
# offset) would otherwise leak into the next run: the moderation-service would score photos of a database that no longer
# exists. Deleting both makes every run start from an empty log; the services declare the topics again when they start.
reset_kafka() {
  for g in "${KAFKA_GROUPS[@]}"; do
    "${DC[@]}" exec -T kafka "$KAFKA_BIN/kafka-consumer-groups.sh" --bootstrap-server localhost:9092 --delete --group "$g" >/dev/null 2>&1 || true
  done
  for t in "${KAFKA_TOPICS[@]}"; do
    "${DC[@]}" exec -T kafka "$KAFKA_BIN/kafka-topics.sh" --bootstrap-server localhost:9092 --delete --topic "$t" >/dev/null 2>&1 || true
  done
  local pattern
  pattern="^($(IFS='|'; echo "${KAFKA_TOPICS[*]//./\\.}"))\$"
  local deadline=$((SECONDS + 60))
  while "${DC[@]}" exec -T kafka "$KAFKA_BIN/kafka-topics.sh" --bootstrap-server localhost:9092 --list 2>/dev/null \
      | grep -qE "$pattern"; do
    ((SECONDS < deadline)) || { echo "Kafka topics were not deleted in 60 s" >&2; exit 1; }
    sleep 1
  done
}

reset_state() {
  echo "Resetting state: databases $BENCH_DB, $MOD_BENCH_DB, $NOTIF_BENCH_DB, $MEDIA_BENCH_DB and $IDENTITY_BENCH_DB, Redis db $BENCH_REDIS_DB, Kafka topics and groups..."
  # The gateway too: it keeps the address it resolved for the monolith and its cached token keys, so a gateway left
  # over from the previous run answered 503 (connection refused) in the second run of the first v2 attempt.
  "${DC[@]}" stop "${APP_SERVICES[@]}" >/dev/null
  # FORCE ends any connection still open (a leftover app); the database names are the constants above, never a
  # variable from outside.
  "${DC[@]}" exec -T postgres psql -U instaklon -d postgres -v ON_ERROR_STOP=1 \
    -c "DROP DATABASE IF EXISTS ${BENCH_DB} WITH (FORCE)" -c "CREATE DATABASE ${BENCH_DB}" \
    -c "DROP DATABASE IF EXISTS ${MOD_BENCH_DB} WITH (FORCE)" -c "CREATE DATABASE ${MOD_BENCH_DB}" \
    -c "DROP DATABASE IF EXISTS ${NOTIF_BENCH_DB} WITH (FORCE)" -c "CREATE DATABASE ${NOTIF_BENCH_DB}" \
    -c "DROP DATABASE IF EXISTS ${MEDIA_BENCH_DB} WITH (FORCE)" -c "CREATE DATABASE ${MEDIA_BENCH_DB}" \
    -c "DROP DATABASE IF EXISTS ${IDENTITY_BENCH_DB} WITH (FORCE)" -c "CREATE DATABASE ${IDENTITY_BENCH_DB} OWNER ${IDENTITY_DB_USER}" >/dev/null
  "${DC[@]}" exec -T redis redis-cli -n "$BENCH_REDIS_DB" FLUSHDB >/dev/null
  reset_kafka
}

wait_ready() {
  local name="$1" port="$2"
  echo "Waiting for $name to be ready..."
  local deadline=$((SECONDS + 240))
  until curl -fs "http://localhost:${port}/actuator/health/readiness" 2>/dev/null | grep -q '"UP"'; do
    if ((SECONDS > deadline)); then
      echo "$name was not ready after 240 s; last logs:" >&2
      "${DC[@]}" logs --tail 30 "$name" >&2
      exit 1
    fi
    sleep 2
  done
}

start_app() {
  "${DC[@]}" up -d --no-deps app moderation-service notification-service media-service identity-service api-gateway >/dev/null
  wait_ready app 8083
  wait_ready moderation-service 8091
  wait_ready notification-service 8094
  wait_ready media-service 8095
  wait_ready identity-service 8096
  wait_ready api-gateway 8090
}

# CPU and memory of every container, every ~5 s (docker stats itself takes about 2 s per call).
sample_stats() {
  echo "time,container,cpu_percent,mem_used" > "$1"
  while true; do
    local now
    now="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' 2>/dev/null \
      | grep '^instaklon-' | sed -e "s/^/${now},/" -e 's/ \/ [^ ]*$//' -e 's/%//' >> "$1" || true
    sleep 3
  done
}

# Maxima from Prometheus over the run's time window, saved as prometheus.json.
query_prometheus() {
  local dir="$1" start="$2" end="$3"
  local window=$((end - start + 10))
  PROM_URL="$PROM_URL" END="$end" WINDOW="$window" OUTFILE="$dir/prometheus.json" python3 - <<'EOF'
import json, os, urllib.parse, urllib.request
base, end, w = os.environ["PROM_URL"], os.environ["END"], os.environ["WINDOW"]
queries = {
    "max_outbox_unsent_events": f'max_over_time(sum(instaklon_outbox_unsent_events{{job="instaklon"}})[{w}s:5s])',
    "max_moderation_outbox_unsent_events": f'max_over_time(sum(instaklon_outbox_unsent_events{{job="moderation-service"}})[{w}s:5s])',
    "max_posts_pending_moderation": f"max_over_time(sum(instaklon_posts_pending_moderation)[{w}s:5s])",
    "max_hikari_pending_connections": f"max_over_time(sum(hikaricp_connections_pending)[{w}s:5s])",
    "max_jvm_heap_used_bytes": f'max_over_time(sum(jvm_memory_used_bytes{{area="heap",job="instaklon"}})[{w}s:5s])',
    "max_moderation_jvm_heap_used_bytes": f'max_over_time(sum(jvm_memory_used_bytes{{area="heap",job="moderation-service"}})[{w}s:5s])',
    "max_notification_jvm_heap_used_bytes": f'max_over_time(sum(jvm_memory_used_bytes{{area="heap",job="notification-service"}})[{w}s:5s])',
    "max_notification_process_cpu_usage": f'max_over_time(max(process_cpu_usage{{job="notification-service"}})[{w}s:5s])',
    "app_target_up": f"max_over_time(max(up{{job=\"instaklon\"}})[{w}s:5s])",
    "moderation_target_up": f"max_over_time(max(up{{job=\"moderation-service\"}})[{w}s:5s])",
    "notification_target_up": f"max_over_time(max(up{{job=\"notification-service\"}})[{w}s:5s])",
}
result = {}
for name, q in queries.items():
    url = base + "/api/v1/query?" + urllib.parse.urlencode({"query": q, "time": end})
    try:
        data = json.load(urllib.request.urlopen(url, timeout=20))["data"]["result"]
        result[name] = float(data[0]["value"][1]) if data else None
    except Exception as exc:  # a missing number must not lose the whole run
        result[name] = None
        result[name + "_error"] = str(exc)
with open(os.environ["OUTFILE"], "w") as f:
    json.dump(result, f, indent=2)
EOF
}

if [[ "$PREPARE_ONLY" == true ]]; then
  reset_state
  start_app
  rm -rf "$OUT"
  echo "Prepared (pre-switch=$PRE_SWITCH): the stack is up and left running."
  exit 0
fi

for ((i = 1; i <= RUNS; i++)); do
  RUN_DIR="$OUT/run-$i"
  mkdir -p "$RUN_DIR"
  echo "=== run $i of $RUNS ==="
  reset_state
  start_app
  if ((i == 1)); then
    # meta.json is written before the app starts, so its budget is added once the container exists.
    META_FILE="$OUT/meta.json" python3 - <<'EOF'
import json, os, subprocess
path = os.environ["META_FILE"]
meta = json.load(open(path))
names = subprocess.run(["docker", "ps", "--format", "{{.Names}}", "--filter", "name=instaklon-"],
                       capture_output=True, text=True).stdout.split()
for name in sorted(names):
    if name not in meta["resource_budget"]:
        cfg = json.loads(subprocess.run(["docker", "inspect", name], capture_output=True, text=True).stdout)[0]["HostConfig"]
        meta["resource_budget"][name] = {"cpus": cfg["NanoCpus"] / 1e9, "memory_mib": cfg["Memory"] // (1024 * 1024)}
with open(path, "w") as f:
    json.dump(meta, f, indent=2)
EOF
  fi
  echo "Warm-up (output discarded)..."
  if ! k6 run -e MODE=warmup bench/load-test.js > "$RUN_DIR/warmup.log" 2>&1; then
    echo "Warm-up failed:" >&2
    tail -n 30 "$RUN_DIR/warmup.log" >&2
    exit 1
  fi
  rm -f "$RUN_DIR/warmup.log"

  echo "Measured run (mode=$MODE)..."
  sample_stats "$RUN_DIR/stats.csv" &
  STATS_PID=$!
  START="$(date +%s)"
  # Exit code 99 means a threshold failed: the run still produced numbers, so it is recorded, not fatal.
  set +e
  K6_WEB_DASHBOARD=true K6_WEB_DASHBOARD_EXPORT="$RUN_DIR/report.html" \
    k6 run -e MODE="$MODE" --summary-export "$RUN_DIR/summary-k6.json" bench/load-test.js 2>&1 | tee "$RUN_DIR/k6.log"
  K6_EXIT="${PIPESTATUS[0]}"
  set -e
  END="$(date +%s)"
  kill "$STATS_PID" 2>/dev/null || true
  wait "$STATS_PID" 2>/dev/null || true
  STATS_PID=""
  echo "$K6_EXIT" > "$RUN_DIR/k6-exit-code"
  echo "k6 exit code: $K6_EXIT (0 = ok, 99 = a threshold failed)"
  if [[ ! -s "$RUN_DIR/summary-k6.json" ]]; then
    echo "k6 wrote no summary; the run is invalid." >&2
    exit 1
  fi

  # Let the last scrape land before asking Prometheus.
  sleep 6
  query_prometheus "$RUN_DIR" "$START" "$(date +%s)"
done

# --- wrap up -----------------------------------------------------------------------------------------------------

python3 bench/aggregate.py "$OUT"

if [[ "$KEEP" == true ]]; then
  echo "Leaving the stack running (--keep). Grafana http://localhost:3000, Prometheus http://localhost:9090"
else
  # stop, never down -v: the volumes hold the developer's data too.
  "${DC[@]}" stop
fi
echo "Done: $OUT/summary.md"
