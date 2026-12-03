#!/usr/bin/env bash
# Golden-master check for ADR-0017 step 4: runs the same auth scenarios against the monolith and against identity-service and
# diffs what comes back, so the switch can be shown not to change what a client sees.
#
#   bench/auth-parity.sh [MONOLITH_URL [IDENTITY_URL]]       defaults: http://localhost:8082 http://localhost:8086
#
# A PRE-SWITCH TOOL (ADR-0017 step 4a): it needs both services to take auth requests, so it works only on a stack that still runs the
# 4a configuration (accounts at the monolith, monolith not frozen), i.e. bench/run.sh <version> --prepare-only --pre-switch. With the
# 4b compose files the monolith is frozen for good and answers 503 on /api/auth/**; do not unfreeze it to run this (rule (a)).
#
# RUN IT AGAINST THE BENCH STACK ONLY (bench/run.sh recreates its databases; it brings identity-service up with the shared
# signing key), and BEFORE the import: it registers users in whatever databases those two URLs use, and an identity-service
# that has users refuses the import of the monolith's accounts (ADR-0017 step 4a). Never against the development stack.
# After a run, let the bench recreate its databases (the next bench/run.sh does) before the real copy.
#
# Each scenario runs with fresh random usernames and e-mail addresses against each target. What is compared: the status code,
# the JSON body (field names, error codes and messages; for a 400 validation answer only the field names, see request(); tokens, ids and the random names replaced by placeholders), and the
# headers that matter (Content-Type, Set-Cookie with its attributes but not the value or the expiry date, Retry-After). The last
# scenarios call the MONOLITH with the access token each target issued: the shared signing key must make both valid there.
#
# Exit status: 0 when the only differences are the allow-listed ones below, 1 on any other difference, 2 when a target is not
# reachable. Needs bash, curl, jq.
set -euo pipefail

MONOLITH="${1:-http://localhost:8082}"
IDENTITY="${2:-http://localhost:8086}"

# --- the known, intended differences ------------------------------------------------------------------------------------
# allowed_statuses STEP prints "<monolith status>:<identity status>" for a step that is allowed to differ, nothing for the rest.
# A listed step may differ only in exactly these statuses, so the allow-list cannot hide a different change.
#   03-register-duplicate-username: the monolith checks only the e-mail and lets the unique constraint on the username
#   surface as an unhandled 500; identity-service answers 409 {"error":"username already taken: ..."} (ADR-0017 step 2),
#   which the sign-up form tells apart from the e-mail case (step 4a).
# (a case statement, not an associative array: macOS still ships bash 3.2)
allowed_statuses() {
  case "$1" in
    03-register-duplicate-username) echo "500:409" ;;
  esac
}

for tool in curl jq diff; do
  command -v "$tool" >/dev/null || { echo "$tool is required" >&2; exit 2; }
done

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

for url in "$MONOLITH" "$IDENTITY"; do
  curl -fs --max-time 5 "$url/.well-known/jwks.json" >/dev/null || { echo "$url is not reachable (is the bench stack up?)" >&2; exit 2; }
done

# --- one request, recorded in normalized form ---------------------------------------------------------------------------

# State of the target being run (set by run_target): its base URL, output directory and the literals to hide.
BASE="" OUT="" STEP=0 LAST_STATUS="" LAST_BODY="" COOKIE_OUT="" SUBST=()

# normalize_body: JSON with the volatile values replaced, keys sorted; anything else as it is (or <empty>).
normalize_body() {
  local raw="$1" text
  if [[ -z "$raw" ]]; then echo "<empty>"; return; fi
  text="$raw"
  local pair
  for pair in "${SUBST[@]}"; do text="${text//${pair%%=*}/${pair#*=}}"; done
  if jq -e . >/dev/null 2>&1 <<<"$text"; then
    jq -S -c 'walk(if type == "object" then with_entries(if .key == "accessToken" then .value = "<jwt>" elif .key == "userId" or .key == "id" then .value = "<id>" elif .key == "createdAt" then .value = "<date>" else . end) else . end)' <<<"$text"
  else
    echo "$text"
  fi
}

# request STEPNAME METHOD PATH [JSON] [COOKIE]  -> writes $OUT/NN-STEPNAME.txt, sets LAST_STATUS, LAST_BODY, COOKIE_OUT
request() {
  local name="$1" method="$2" path="$3" body="${4:-}" cookie="${5:-}" url="${6:-$BASE}"
  STEP=$((STEP + 1))
  local file; file="$(printf '%s/%02d-%s.txt' "$OUT" "$STEP" "$name")"
  local args=(-s --max-time 20 -X "$method" -D "$WORK/headers" -o "$WORK/body" -w '%{http_code}')
  [[ -z "$body" ]] || args+=(-H 'Content-Type: application/json' --data "$body")
  [[ -z "$cookie" ]] || args+=(-H "Cookie: refresh_token=$cookie")
  [[ -z "$TOKEN_HEADER" ]] || args+=(-H "Authorization: Bearer $TOKEN_HEADER")
  LAST_STATUS="$(curl "${args[@]}" "$url$path")" || { echo "curl failed for $method $url$path" >&2; exit 2; }
  LAST_BODY="$(cat "$WORK/body")"
  # the refresh cookie this response set, if any (empty value when it clears the cookie)
  COOKIE_OUT="$(tr -d '\r' <"$WORK/headers" | sed -n 's/^[Ss]et-[Cc]ookie: refresh_token=\([^;]*\).*/\1/p' | head -n 1)"
  {
    echo "status: $LAST_STATUS"
    tr -d '\r' <"$WORK/headers" | awk -F': ' '
      tolower($1) == "content-type" { sub(/;.*/, "", $2); print "content-type: " tolower($2) }
      tolower($1) == "retry-after" { print "retry-after: " $2 }
      tolower($1) == "set-cookie" { v = $0; sub(/^[^:]*: /, "", v); sub(/refresh_token=[^;]*/, "refresh_token=<value>", v); gsub(/Expires=[^;]*/, "Expires=<date>", v); print "set-cookie: " v }'
    if [[ "$LAST_STATUS" == 400 ]] && jq -e 'type == "object"' >/dev/null 2>&1 <<<"$LAST_BODY"; then
      # A validation answer is compared by its field NAMES only. One bad value can violate several constraints (an empty username
      # breaks both @NotBlank and @Size) and which message lands in the map varies from run to run, on the same service.
      echo "body: validation errors on fields $(jq -S -c 'keys' <<<"$LAST_BODY")"
    else
      echo "body: $(normalize_body "$LAST_BODY")"
    fi
  } >"$file"
}

TOKEN_HEADER=""

# note NAME TEXT: a line the scenario computed itself (a comparison between two responses), recorded as a step of its own
note() {
  STEP=$((STEP + 1))
  printf '%s\n' "$2" >"$(printf '%s/%02d-%s.txt' "$OUT" "$STEP" "$1")"
}

json() { jq -n -c --arg u "$1" --arg e "$2" --arg p "$3" '{username: $u, email: $e, password: $p}'; }

# --- the scenarios ------------------------------------------------------------------------------------------------------

run_target() {
  local target="$1"
  BASE="$2" OUT="$WORK/$target" STEP=0 TOKEN_HEADER=""
  mkdir -p "$OUT"
  local tag; tag="par$(date +%s)$RANDOM$RANDOM"
  local u1="${tag}a" e1="${tag}a@example.com" u2="${tag}b" e2="${tag}b@example.com" u3="${tag}c" e3="${tag}c@example.com"
  local pw="password123"
  SUBST=("$u1=<U1>" "$e1=<E1>" "$u2=<U2>" "$e2=<E2>" "$u3=<U3>" "$e3=<E3>")

  # registration
  request register-ok POST /api/auth/register "$(json "$u1" "$e1" "$pw")"
  local access1 cookie1
  access1="$(jq -r '.accessToken // empty' <<<"$LAST_BODY")"; cookie1="$COOKIE_OUT"
  request register-duplicate-email POST /api/auth/register "$(json "$u2" "$e1" "$pw")"
  request register-duplicate-username POST /api/auth/register "$(json "$u1" "$e2" "$pw")"
  request register-bad-email POST /api/auth/register "$(json "$u3" "not-an-email" "$pw")"
  request register-short-password POST /api/auth/register "$(json "$u3" "$e3" "short")"
  request register-blank-username POST /api/auth/register "$(json "" "$e3" "$pw")"
  request register-short-username POST /api/auth/register "$(json "ab" "$e3" "$pw")"
  request register-empty-object POST /api/auth/register '{}'

  # sign-in
  request login-ok POST /api/auth/login "$(jq -n -c --arg e "$e1" --arg p "$pw" '{email: $e, password: $p}')"
  local access2; access2="$(jq -r '.accessToken // empty' <<<"$LAST_BODY")"
  request login-wrong-password POST /api/auth/login "$(jq -n -c --arg e "$e1" '{email: $e, password: "wrong-password"}')"
  request login-unknown-user POST /api/auth/login "$(jq -n -c --arg e "$e2" --arg p "$pw" '{email: $e, password: $p}')"
  request login-bad-email POST /api/auth/login '{"email":"nope","password":"x"}'

  # refresh and rotation (the cookie of register-ok is the first link of the chain)
  request refresh-ok POST /api/auth/refresh "" "$cookie1"
  local cookie2="$COOKIE_OUT"
  request refresh-again-with-the-old-cookie-within-the-grace-period POST /api/auth/refresh "" "$cookie1"
  if [[ -n "$cookie2" && "$COOKIE_OUT" == "$cookie2" ]]; then
    note same-successor-within-grace "the old cookie was answered with the same successor: true"
  else
    note same-successor-within-grace "the old cookie was answered with the same successor: false"
  fi
  request refresh-without-cookie POST /api/auth/refresh
  request refresh-with-garbage-cookie POST /api/auth/refresh "" "not-a-real-token"

  # logout ends the chain
  request logout POST /api/auth/logout "" "$cookie2"
  request refresh-after-logout POST /api/auth/refresh "" "$cookie2"
  request refresh-after-logout-with-the-first-cookie POST /api/auth/refresh "" "$cookie1"
  request logout-without-cookie POST /api/auth/logout

  # the tokens this target issued, presented to the MONOLITH's protected endpoint: with the shared key both are valid there.
  # An account made at identity reaches the monolith through user-events, a moment later, so wait for it (up to 20 s).
  local label token status="" i
  for label in register-token:"$access1" login-token:"$access2"; do
    token="${label#*:}"; TOKEN_HEADER="$token"
    for ((i = 0; i < 40; i++)); do
      status="$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $token" "$MONOLITH/api/users/me" || true)"
      [[ "$status" == 200 ]] && break
      sleep 0.5
    done
    request "monolith-users-me-with-the-${label%%:*}" GET /api/users/me "" "" "$MONOLITH"
  done
  TOKEN_HEADER=""
}

echo "Monolith:  $MONOLITH"
echo "Identity:  $IDENTITY"
run_target monolith "$MONOLITH"
run_target identity "$IDENTITY"

# --- compare ------------------------------------------------------------------------------------------------------------

failures=0 compared=0 allowed=0
for file in "$WORK"/monolith/*.txt; do
  step="$(basename "$file" .txt)"
  compared=$((compared + 1))
  if diff -u --label "monolith/$step" --label "identity/$step" "$file" "$WORK/identity/$step.txt" >"$WORK/diff"; then
    echo "same      $step"
    continue
  fi
  expected="$(allowed_statuses "$step")"
  if [[ -n "$expected" ]]; then
    monolith_status="$(sed -n 's/^status: //p' "$file")"
    identity_status="$(sed -n 's/^status: //p' "$WORK/identity/$step.txt")"
    if [[ "$monolith_status:$identity_status" == "$expected" ]]; then
      echo "allowed   $step (monolith $monolith_status, identity $identity_status: a known, intended difference)"
      allowed=$((allowed + 1))
      continue
    fi
  fi
  echo "DIFFERENT $step"
  cat "$WORK/diff"
  failures=$((failures + 1))
done

echo
echo "$compared steps compared: $((compared - failures - allowed)) the same, $allowed allowed, $failures different"
((failures == 0))
