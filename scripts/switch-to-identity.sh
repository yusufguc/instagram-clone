#!/usr/bin/env bash
# The one-time switch of an existing stack from "the monolith serves accounts" to "identity-service serves accounts"
# (ADR-0017 step 4b). Run it ONCE after pulling the 4b version, and also on a fresh clone (setup.sh --with-app does). Both starting
# points work:
#   (i)  the stack still runs the 4a values (the normal path): the gateway routes /api/auth/** to the monolith until step 5 below;
#   (ii) the stack was already started with the 4b compose files without running this script: the monolith is frozen by its setting,
#        the gateway already routes to identity-service, which answers 503 on /api/auth/** (IDENTITY_REQUIRE_IMPORT) until a run is DONE.
#        Freezing again is harmless, the export works, and the DONE run opens identity-service; the redeploy steps then change nothing.
#        The outage printed at step 5 counts from this script's freeze, but in (ii) people have been unable to sign in since the start.
# On a monolith with no accounts (a fresh clone) the export is 0 users / 0 tokens / 0 links, which identity-service finishes as DONE.
#
#   scripts/switch-to-identity.sh [-f COMPOSE_FILE ...] [--no-build] [--help]
#
# BEFORE YOU RUN IT: check out the 4b version (this branch, or main after 4b was merged). The compose files must already be the
# 4b ones (GATEWAY_IDENTITY_URI, every *_JWKS_URI pointing at identity-service, INSTAKLON_AUTH_FROZEN=true on the monolith):
# the script does not edit configuration, it builds the 4b images and recreates the running containers from the files it is given.
#
# Which compose files: -f FILE (repeatable) or the COMPOSE_FILES variable (space separated), default docker-compose.yml. The
# benchmark rehearsal (bench/switch-rehearsal.sh) uses "docker-compose.yml bench/compose.bench.yml". Always with --profile app.
# Other settings (all optional): IDENTITY_DB (name of identity's database, only used in the recovery text; default identity,
# bench/switch-rehearsal.sh sets identity_bench), IMPORT_TIMEOUT (seconds to wait for the copy, default 120), HEALTH_TIMEOUT (seconds
# to wait for a container, default 240), GATEWAY_URL (default http://localhost:8080).
#
# What it does, in order. Loud: every step prints what it does, and any failure stops the script with what state the stack is in.
#   1. Preconditions: identity-service's management port (:8096) answers, and its import runs (GET /actuator/identityimport) are read.
#        a run DONE   -> the copy already happened: steps 2 to 4 (freeze, export, wait) are skipped, the rest (the redeploy) is done again, which is
#                        harmless (compose recreates only what differs). Other runs (a REFUSED second export) are ignored.
#        RUNNING, MISMATCH or REFUSED and none DONE -> STOP, with the recovery below.
#      The 4b images are built and identity-service is recreated from the 4b image (idle, it has no accounts yet), before the
#      freeze, so building does not count as outage. --no-build skips the build.
#   2. Freeze:  POST :8083/actuator/authfreeze {"frozen":true}. From now on /api/auth/** answers 503 + Retry-After 5 (the frontend
#      keeps the session on that), everything else works.
#   3. Export:  POST :8083/actuator/identityexport. Prints the counts (users, refresh tokens, links).
#   4. Wait until identity-service marks that run DONE (GET :8096/actuator/identityimport) and its counts equal the export's;
#      MISMATCH, REFUSED or the timeout stop the script (recovery below), the monolith STAYS frozen.
#   5. Recreate the gateway (docker compose up -d --no-deps api-gateway): /api/auth/** goes to identity-service, tokens are
#      verified against its key set. Then wait until the gateway answers /api/auth/login from identity-service and print the time
#      from the freeze to that moment (the outage).
#   6. Recreate the monolith (it comes back frozen, by its setting), then moderation-service, notification-service and
#      media-service, one at a time, each until healthy. No hurry: all of them verify the same key, so tokens stay valid meanwhile.
#   7. Final check that identity-service answered: see "How it tells" below.
#   8. Delete the identity-imports topic (and its .DLT). The services declare it again when they start, and its one-hour
#      retention empties it anyway; it is deleted so the password hashes do not wait around in Kafka for an hour.
#
# How it tells that identity-service (and not the monolith) answers: after the gateway is recreated it sends a login with
# an empty JSON body through the gateway until the answer is 400 (the monolith, frozen, would answer 503: its freeze filter
# comes before the validation), then one login with a wrong password (401). It also reads identity-service's own metric
# http.server.requests for /api/auth/login (management port :8096) before the gateway is recreated and again at the end, and
# requires the count to have risen. A 400/401 from the gateway can only come from identity-service, and the count proves it.
#
# RECOVERY when the copy failed (a RUNNING run that never ends, MISMATCH, REFUSED, or the timeout). The monolith stays frozen, no
# account is lost: the monolith's tables were never touched. identity-service holds a half copy, which makes every new export
# REFUSED (its users table is not empty). So: empty identity's tables and export again:
#     docker compose exec -T postgres psql -U instaklon -d <identity database> \
#       -c 'TRUNCATE refresh_tokens, users, identity_import_runs RESTART IDENTITY'
#   then run this script again (the monolith is still frozen; it freezes again, harmlessly, and exports).
#
# ROLLBACK (not scripted; only possible before step 5 of ADR-0017 removes the monolith's auth code). Rule (b), in this order:
#   1. Stop identity-service taking registrations: route /api/auth/** back to the monolith (GATEWAY_IDENTITY_URI=http://app:8082,
#      or the 4a compose files) and recreate the gateway. Never let both services accept registrations at the same time.
#   2. Move the monolith's sequences past its highest id, because the accounts identity created meanwhile exist in core as copy rows
#      (user-events) with ids the monolith's sequences do not know:
#        SELECT setval(pg_get_serial_sequence('users','id'), (SELECT max(id) FROM users) + 1, false);
#        SELECT setval(pg_get_serial_sequence('refresh_tokens','id'), (SELECT coalesce(max(id),0) FROM refresh_tokens) + 1, false);
#   3. Only then unfreeze the monolith: POST :8083/actuator/authfreeze {"frozen":false}, set INSTAKLON_AUTH_FROZEN=false, and put every
#      *_JWKS_URI back (the 4a compose files do all of it) and recreate those services.
#   People who registered at identity after the switch exist in core without credentials and must register again; sessions rotated
#   at identity are not in the monolith, so those people sign in again.
set -euo pipefail
# Numbers are printed and parsed by awk, python and sed: a locale with a decimal comma ("12,9") breaks the parsing.
export LC_ALL=C
cd "$(dirname "$0")/.."

usage() { sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; }

FILES=()
BUILD=true
while [[ $# -gt 0 ]]; do
  case "$1" in
    -f) FILES+=("${2:?-f needs a file}"); shift 2 ;;
    --no-build) BUILD=false; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "unknown argument: $1 (see --help)" >&2; exit 2 ;;
  esac
done
if [[ ${#FILES[@]} -eq 0 ]]; then
  # shellcheck disable=SC2206 # word splitting of the list is the point
  FILES=(${COMPOSE_FILES:-docker-compose.yml})
fi
DC=(docker compose)
for f in "${FILES[@]}"; do DC+=(-f "$f"); done
DC+=(--profile app)

MONOLITH_MGMT="http://localhost:8083"
IDENTITY_MGMT="http://localhost:8096"
GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
IDENTITY_DB="${IDENTITY_DB:-identity}"
IMPORT_TIMEOUT="${IMPORT_TIMEOUT:-120}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-240}"

for tool in curl jq docker python3; do
  command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 2; }
done

say() { printf '[switch %s] %s\n' "$(date +%H:%M:%S)" "$*"; }
now() { python3 -c 'import time; print("%.3f" % time.time())'; }
elapsed() { awk -v a="$1" -v b="$2" 'BEGIN { printf "%.1f", b - a }'; }

STEP="starting"
FROZEN_BY_US=false
recovery_text() {
  cat >&2 <<EOF

RECOVERY. The monolith is frozen (/api/auth/** answers 503) and stays frozen; its data was not touched and no account is lost.
identity-service may hold a half copy, and then every new export is REFUSED. Empty its tables and run this script again:

  ${DC[*]} exec -T postgres psql -U instaklon -d ${IDENTITY_DB} \\
    -c 'TRUNCATE refresh_tokens, users, identity_import_runs RESTART IDENTITY'

(then: scripts/switch-to-identity.sh with the same arguments). Look first at: curl -s ${IDENTITY_MGMT}/actuator/identityimport | jq
and ${DC[*]} logs --tail 50 identity-service
EOF
}
on_error() {
  local code=$?
  trap - ERR
  say "STOPPED at: $STEP (exit $code)" >&2
  if [[ "$FROZEN_BY_US" == true ]]; then
    say "The monolith is FROZEN: logins, registrations and refreshes answer 503 until this is finished or rolled back (see --help)." >&2
  fi
  exit "$code"
}
trap on_error ERR

die() { say "STOP: $*" >&2; [[ "${2:-}" == recovery ]] && recovery_text; trap - ERR; exit 1; }

wait_ready() { # name port
  local name="$1" port="$2" deadline=$((SECONDS + HEALTH_TIMEOUT))
  say "waiting for $name to be ready (:$port)..."
  until curl -fs "http://localhost:${port}/actuator/health/readiness" 2>/dev/null | grep -q '"UP"'; do
    if ((SECONDS > deadline)); then
      "${DC[@]}" logs --tail 30 "$name" >&2 || true
      die "$name was not ready after ${HEALTH_TIMEOUT} s"
    fi
    sleep 1
  done
  say "$name is ready"
}

import_runs() { curl -fsS "${IDENTITY_MGMT}/actuator/identityimport"; }
login_count() { # how many login requests identity-service has served (its own meter), 0 when there is none yet
  local v
  v="$(curl -fs "${IDENTITY_MGMT}/actuator/metrics/http.server.requests?tag=uri:/api/auth/login" 2>/dev/null \
      | jq -r '[.measurements[] | select(.statistic == "COUNT") | .value][0] // 0')" || v=0
  echo "${v:-0}"
}
gateway_code() { # status of a login with the given JSON body through the gateway (max time $2, default 3 s), 000 when nothing answers
  curl -s -o /dev/null -w '%{http_code}' --max-time "${2:-3}" -X POST -H 'Content-Type: application/json' -d "$1" "${GATEWAY_URL}/api/auth/login" || true
}

# --- 1. preconditions -------------------------------------------------------------------------------------------------

STEP="1 preconditions"
say "1/8 preconditions"
# (right after setup.sh started the containers they may still be starting: wait for them)
wait_ready identity-service 8096
wait_ready app 8083
curl -fs "${MONOLITH_MGMT}/actuator/authfreeze" >/dev/null 2>&1 \
  || die "the monolith's management port ${MONOLITH_MGMT}/actuator/authfreeze does not answer (is this the 4a or 4b version, running?)"

if [[ "$BUILD" == true ]]; then
  say "building the images from the working tree (this is not outage time)"
  "${DC[@]}" build api-gateway app moderation-service notification-service media-service identity-service
fi
# identity-service is idle (no accounts): recreating it from the 4b image costs nothing; compose does nothing when it is current.
"${DC[@]}" up -d --no-deps identity-service
wait_ready identity-service 8096

RUNS="$(import_runs)"
if jq -e '[.runs[] | select(.state == "DONE")] | length > 0' <<<"$RUNS" >/dev/null; then
  say "identity-service already holds a DONE import run: the switch's copy happened before."
  say "Skipping freeze, export and wait; only the redeploy (gateway, monolith, other services) is done again."
  say "$(jq -c '.runs[] | select(.state == "DONE") | {runId, state, actualUsers, actualTokens, actualLinks}' <<<"$RUNS" | head -n 1)"
  ALREADY_DONE=true
else
  ALREADY_DONE=false
  BAD="$(jq -r '.runs[] | select(.state != "DONE") | "\(.runId) \(.state) \(.detail // "")"' <<<"$RUNS")"
  if [[ -n "$BAD" ]]; then
    printf '%s\n' "$BAD" >&2
    die "identity-service has an import run that is not DONE (above)" recovery
  fi
  say "no import run yet: identity-service is empty and ready"
fi

if [[ "$ALREADY_DONE" == false ]]; then
  # --- 2. freeze ------------------------------------------------------------------------------------------------------
  STEP="2 freeze"
  say "2/8 freezing the monolith's /api/auth/** (503 + Retry-After 5 from now on)"
  T_FREEZE="$(now)"
  FROZEN_BY_US=true
  curl -fsS -X POST -H 'Content-Type: application/json' -d '{"frozen":true}' "${MONOLITH_MGMT}/actuator/authfreeze" | jq -c .

  # --- 3. export ------------------------------------------------------------------------------------------------------
  STEP="3 export"
  say "3/8 exporting accounts and refresh tokens to the identity-imports topic"
  EXPORT="$(curl -fsS -X POST "${MONOLITH_MGMT}/actuator/identityexport")" \
    || die "the export was refused or failed (the monolith stays frozen)" recovery
  say "exported: $(jq -c . <<<"$EXPORT")"
  RUN_ID="$(jq -r .runId <<<"$EXPORT")"

  # --- 4. wait for the copy ---------------------------------------------------------------------------------------------
  STEP="4 wait for the copy"
  say "4/8 waiting for identity-service to finish run $RUN_ID (at most ${IMPORT_TIMEOUT} s)"
  DEADLINE=$((SECONDS + IMPORT_TIMEOUT))
  while true; do
    RUN="$(import_runs | jq -c --arg id "$RUN_ID" '[.runs[] | select(.runId == $id)][0] // {}')"
    STATE="$(jq -r '.state // "NOT_SEEN_YET"' <<<"$RUN")"
    case "$STATE" in
      DONE) break ;;
      MISMATCH|REFUSED) say "run: $RUN" >&2; die "the import run is $STATE" recovery ;;
    esac
    ((SECONDS < DEADLINE)) || { say "last state: $RUN" >&2; die "the import run is still $STATE after ${IMPORT_TIMEOUT} s" recovery; }
    sleep 1
  done
  say "run $RUN_ID is DONE: $(jq -c '{actualUsers, actualTokens, actualLinks}' <<<"$RUN")"
  for pair in "users:actualUsers" "refreshTokens:actualTokens" "links:actualLinks"; do
    sent="$(jq -r ".${pair%%:*}" <<<"$EXPORT")"; found="$(jq -r ".${pair##*:}" <<<"$RUN")"
    [[ "$sent" == "$found" ]] || die "counts differ for ${pair%%:*}: exported $sent, identity-service found $found" recovery
  done
  say "counts match what the monolith exported"
fi

# --- 5. the gateway -----------------------------------------------------------------------------------------------------

STEP="5 gateway"
say "5/8 recreating the gateway: /api/auth/** now goes to identity-service"
BEFORE="$(login_count)"
"${DC[@]}" up -d --no-deps api-gateway
GW_DEADLINE=$((SECONDS + HEALTH_TIMEOUT))
# 400 for an empty body can only come from identity-service: the frozen monolith answers 503 before it validates anything.
until code="$(gateway_code '{}')"; [[ "$code" == "400" ]]; do
  ((SECONDS < GW_DEADLINE)) || { "${DC[@]}" logs --tail 30 api-gateway >&2 || true; die "the gateway did not answer /api/auth/login from identity-service within ${HEALTH_TIMEOUT} s (last code $code)"; }
  sleep 0.2
done
T_ANSWER="$(now)"
if [[ "$ALREADY_DONE" == false ]]; then
  say "the gateway answers /api/auth/login from identity-service: $(elapsed "$T_FREEZE" "$T_ANSWER") s after the freeze (the outage of logins, registrations and refreshes)"
else
  say "the gateway answers /api/auth/login from identity-service"
fi
wait_ready api-gateway 8090

# --- 6. the other services ----------------------------------------------------------------------------------------------

STEP="6 services"
say "6/8 recreating the monolith (it comes back frozen by its setting), then the other services one at a time"
"${DC[@]}" up -d --no-deps app
wait_ready app 8083
FROZEN_NOW="$(curl -fsS "${MONOLITH_MGMT}/actuator/authfreeze" | jq -r .frozen)"
[[ "$FROZEN_NOW" == "true" ]] || die "the monolith came back NOT frozen (INSTAKLON_AUTH_FROZEN is not set in the compose files you gave?)"
say "the monolith is frozen after its restart, as intended"
for pair in "moderation-service:8091" "notification-service:8094" "media-service:8095"; do
  name="${pair%%:*}"; port="${pair##*:}"
  "${DC[@]}" up -d --no-deps "$name"
  wait_ready "$name" "$port"
done

# --- 7. final check -----------------------------------------------------------------------------------------------------

STEP="7 final check"
say "7/8 final check: a login through the gateway must be answered by identity-service"
# The first BCrypt login on a freshly started identity-service (0.25 CPU) can take longer than a few seconds, and the gateway or
# identity may still answer 503 or nothing (000): retry those for up to 30 s, 10 s per try. Anything else that is not 401 is a
# definite wrong answer and stops at once.
CHECK_DEADLINE=$((SECONDS + 30))
while true; do
  CODE="$(gateway_code '{"email":"switch-check@invalid.example","password":"not-a-password"}' 10)"
  [[ "$CODE" == "401" ]] && break
  if [[ "$CODE" != "000" && "$CODE" != "503" ]]; then
    die "a login with a wrong password through the gateway answered $CODE, expected 401 from identity-service"
  fi
  ((SECONDS < CHECK_DEADLINE)) || die "a login with a wrong password through the gateway still answered $CODE after 30 s, expected 401 from identity-service"
  say "the check login answered $CODE (not ready yet), trying again"
  sleep 1
done
AFTER="$(login_count)"
if awk -v a="$BEFORE" -v b="$AFTER" 'BEGIN { exit !(b > a) }'; then
  say "identity-service served $(awk -v a="$BEFORE" -v b="$AFTER" 'BEGIN { print b - a }') login requests since the gateway was recreated (its own http.server.requests meter, ${BEFORE} -> ${AFTER}); the answer was 401"
else
  die "identity-service's login counter did not rise (${BEFORE} -> ${AFTER}): something else answers /api/auth/login"
fi

# --- 8. the topic -------------------------------------------------------------------------------------------------------

STEP="8 topic"
say "8/8 deleting the identity-imports topic (the password hashes must not wait in Kafka; the services declare it again at their next start)"
for topic in identity-imports identity-imports.DLT; do
  "${DC[@]}" exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --delete --topic "$topic" >/dev/null 2>&1 \
    && say "deleted $topic" || say "$topic was not there (or could not be deleted: its one-hour retention empties it anyway)"
done

say "DONE. Accounts are served by identity-service. The monolith stays frozen for good (rule (a)): never unfreeze it except in a rollback (see --help)."
