#!/usr/bin/env bash
# Rehearses and measures the switch of ADR-0017 step 4b on the BENCH stack, and writes the numbers to
# bench/results/<version>/<UTC yyyymmdd-HHMM>-<sha7>-switch/. The prediction (ADR-0017): the auth outage is at most 30 s and nobody
# is signed out. Never the development stack: everything is started and reset by bench/run.sh --prepare-only, which only ever
# drops the *_bench databases and flushes Redis database 1.
#
#   bench/switch-rehearsal.sh <version> [--users N] [--tail SECONDS] [--allow-dirty] [--keep]
#
# What it does:
#   1. bench/run.sh <version> --prepare-only --pre-switch: builds the images of the working tree, resets the bench state and starts
#      the stack in its configuration BEFORE the switch (bench/compose.pre-switch.yml: /api/auth/** to the monolith, monolith not
#      frozen, every service verifying against the monolith's key set), with identity-service idle next to it.
#   2. bench/switch_probe.py setup: N users (default 20) registered and logged in through the gateway; their refresh cookies are kept.
#   3. bench/switch_probe.py probe, in the background for the whole switch, one tick every 200 ms: one login of a fixed user through
#      :8080, one refresh of the next stored session in turn (its cookie rotates as a browser's would), one authenticated feed read.
#   4. After 5 s of baseline: scripts/switch-to-identity.sh with the plain bench compose files (so the services are recreated with the
#      4b values), its output kept as switch.log.
#   5. The probe keeps running for --tail seconds (default 30) after the switch, then stops.
#   6. Report: every stored session refreshes once more through the gateway (identity answers), and summary.md / summary.json have
#      - auth outage: first to last non-2xx login of the probe, the number of 503s, and the seconds from the freeze to the first
#        identity answer that the switch script measured,
#      - refreshes answered 401 (a signed-out user; must be 0), refreshes answered 503 (the outage, session kept),
#      - feed outage, measured and not judged: recreating the single gateway and the monolith interrupts the feed too (failed reads,
#        first to last, split into "no answer" and 503),
#      - how many stored sessions still refresh at the end, and the PASS/FAIL against the prediction.
#
# The images are the ones of the working tree in both phases and the pre-switch overlay changes only environment values, so this
# measures the switch of the configuration (freeze, copy, gateway, restarts), not a change of code. It needs a Docker VM as
# bench/run.sh does (stop everything else on the bench ports first), jq and python3; no k6.
set -euo pipefail
# A decimal comma in a number (macOS with a Turkish locale printed "12,9") breaks the parsing of the switch script's output.
export LC_ALL=C
cd "$(dirname "$0")/.."

usage() { echo "usage: bench/switch-rehearsal.sh <version> [--users N] [--tail SECONDS] [--allow-dirty] [--keep]" >&2; exit 2; }

VERSION=""
USERS=20
TAIL=30
ALLOW_DIRTY=()
KEEP=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --users) USERS="${2:?--users needs a number}"; shift 2 ;;
    --tail) TAIL="${2:?--tail needs seconds}"; shift 2 ;;
    --allow-dirty) ALLOW_DIRTY=(--allow-dirty); shift ;;
    --keep) KEEP=true; shift ;;
    -*) usage ;;
    *) [[ -z "$VERSION" ]] || usage; VERSION="$1"; shift ;;
  esac
done
[[ -n "$VERSION" ]] || usage
[[ "$USERS" =~ ^[1-9][0-9]*$ && "$TAIL" =~ ^[0-9]+$ ]] || usage
for tool in docker curl jq python3; do
  command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 2; }
done

BASE="http://localhost:8080"
SHA7="$(git rev-parse --short=7 HEAD)"
OUT="bench/results/${VERSION}/$(date -u +%Y%m%d-%H%M)-${SHA7}-switch"
WORK="$(mktemp -d)"    # sessions (passwords, refresh cookies of throw-away users) live here and are removed at the end
PROBE_PID=""
cleanup() {
  [[ -z "$PROBE_PID" ]] || { touch "$WORK/stop"; wait "$PROBE_PID" 2>/dev/null || true; }
  rm -rf "$WORK"
}
trap cleanup EXIT
now() { python3 -c 'import time; print("%.3f" % time.time())'; }

BENCH_FILES=(docker-compose.yml bench/compose.bench.yml)
DC=(docker compose -f docker-compose.yml -f bench/compose.bench.yml --profile app --profile bench)
export BENCH_TRACING_SAMPLING=0   # as in run.sh: the compose overlay reads it, and the recreated services must keep the same value

mkdir -p "$OUT"
echo "Results: $OUT (users=$USERS, tail=${TAIL}s, sha=$SHA7)"

echo "=== 1. the stack as it was before the switch ==="
# ${ALLOW_DIRTY[@]+...}: an empty array is an unbound variable for bash 3.2 (macOS) under set -u.
bench/run.sh "$VERSION" --prepare-only --pre-switch ${ALLOW_DIRTY[@]+"${ALLOW_DIRTY[@]}"}

FROZEN="$(curl -fsS http://localhost:8083/actuator/authfreeze | jq -r .frozen)"
RUNS="$(curl -fsS http://localhost:8096/actuator/identityimport | jq '.runs | length')"
[[ "$FROZEN" == "false" && "$RUNS" == "0" ]] || { echo "not a pre-switch stack (frozen=$FROZEN, import runs=$RUNS)" >&2; exit 1; }
echo "pre-switch confirmed: monolith not frozen, identity-service has no import run"

echo "=== 2. users and live sessions ==="
python3 bench/switch_probe.py setup --base "$BASE" --users "$USERS" --state "$WORK/sessions.json"
# The login of the fixed probe user goes to the monolith now; the accounts exist only there.

echo "=== 3. probe ==="
T_PROBE="$(now)"
python3 bench/switch_probe.py probe --base "$BASE" --state "$WORK/sessions.json" --out "$OUT/probe.tsv" --stop-file "$WORK/stop" &
PROBE_PID=$!
sleep 5

echo "=== 4. the switch ==="
T_SWITCH_START="$(now)"
set +e
COMPOSE_FILES="${BENCH_FILES[*]}" IDENTITY_DB=identity_bench scripts/switch-to-identity.sh --no-build 2>&1 | tee "$OUT/switch.log"
SWITCH_EXIT="${PIPESTATUS[0]}"
set -e
T_SWITCH_END="$(now)"
echo "switch script exit code: $SWITCH_EXIT"

echo "=== 5. ${TAIL} s of probing after the switch ==="
sleep "$TAIL"
touch "$WORK/stop"
wait "$PROBE_PID" || true
PROBE_PID=""
T_PROBE_END="$(now)"

echo "=== 6. report ==="
SWITCH_SECONDS="$(sed -nE 's/.*answers \/api\/auth\/login from identity-service: ([0-9.]+) s after the freeze.*/\1/p' "$OUT/switch.log" | head -n 1)"
python3 bench/switch_probe.py report --base "$BASE" --state "$WORK/sessions.json" --probe "$OUT/probe.tsv" \
  --window "$T_PROBE" "$T_PROBE_END" ${SWITCH_SECONDS:+--switch-seconds "$SWITCH_SECONDS"} > "$OUT/summary.json"
docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}' | grep '^instaklon-' > "$OUT/docker-stats-after.csv" || true

SWITCH_SECONDS="$SWITCH_SECONDS" SWITCH_EXIT="$SWITCH_EXIT" OUT="$OUT" USERS="$USERS" TAIL="$TAIL" SHA7="$SHA7" \
T_SWITCH_START="$T_SWITCH_START" T_SWITCH_END="$T_SWITCH_END" T_PROBE="$T_PROBE" python3 - <<'EOF'
import json, os
e = os.environ
r = json.load(open(os.path.join(e["OUT"], "summary.json")))
login, refresh, feed = r["login"], r["refresh"], r["feed"]
outage = login["outage_seconds_first_to_last"]
from_freeze = login["outage_seconds_from_freeze_to_identity_answer"]
checks = [
    ("the switch script finished", e["SWITCH_EXIT"] == "0"),
    ("auth outage <= 30 s (probe, first to last non-2xx login)", outage <= 30),
    ("nobody signed out (refreshes answered 401 = 0)", refresh["answered_401_signed_out"] == 0),
    ("every stored session still refreshes at the end", r["sessions_still_refreshing_at_end"] == r["sessions_total"]),
]
lines = [
    f"# Switch rehearsal, commit {e['SHA7']}", "",
    f"{e['USERS']} users with live sessions, probe tick 200 ms (one login, one refresh, one feed read), {e['TAIL']} s after the switch.", "",
    "| measure | value |", "|---|---|",
    f"| auth outage, first to last non-2xx login of the probe | {outage} s |",
    f"| seconds from the freeze to the gateway answering from identity-service (switch script) | {from_freeze} |",
    f"| switch script, start to end | {float(e['T_SWITCH_END']) - float(e['T_SWITCH_START']):.1f} s (exit {e['SWITCH_EXIT']}) |",
    f"| login statuses | {login['statuses']} |",
    f"| logins answered 503 (frozen) | {login['answered_503']} |",
    f"| logins with no answer (status 0, the gateway restarting) | {login['no_answer_status_0']} |",
    f"| refresh statuses | {refresh['statuses']} |",
    f"| refreshes answered 401 (a signed-out user, must be 0) | {refresh['answered_401_signed_out']} |",
    f"| refreshes answered 503 (outage, session kept) | {refresh['answered_503']} |",
    f"| feed statuses | {feed['statuses']} |",
    f"| feed reads that failed | {feed['non_2xx']} (first to last: {feed['outage_seconds_first_to_last']} s) |",
    f"| of them: no answer (the single gateway being recreated) | {feed['no_answer_status_0']} |",
    f"| of them: 503 (the monolith being recreated) | {feed['answered_503']} |",
    f"| of them: another status | {feed['other_non_2xx']} |",
    f"| sessions still refreshing at the end (through identity) | {r['sessions_still_refreshing_at_end']} of {r['sessions_total']} |",
    "", "## Against the prediction", "",
]
lines += [f"- {'PASS' if ok else 'FAIL'}: {name}" for name, ok in checks]
lines += ["", "The feed lines are measured, not checked: the feed needs no auth service, but it does not survive the restart of the gateway or the monolith.",
          "", "Raw data: probe.tsv (one row per probe request), switch.log (the switch script's output), summary.json, docker-stats-after.csv."]
open(os.path.join(e["OUT"], "summary.md"), "w").write("\n".join(lines) + "\n")
print("\n".join(lines))
EOF

if [[ "$KEEP" == true ]]; then
  echo "Leaving the stack running (--keep)."
else
  # stop, never down -v: the volumes hold the developer's data too.
  "${DC[@]}" stop
fi
echo "Done: $OUT/summary.md"
