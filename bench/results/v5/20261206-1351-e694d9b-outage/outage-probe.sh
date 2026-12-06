#!/usr/bin/env bash
# identity-service outage during a normal-load bench run. Usage: outage-probe.sh <k6.log path pattern dir> <out log>
# Waits for k6's measured scenarios to start, registers a probe user, stops identity-service ~20 s later for 60 s,
# probes every 5 s (login, refresh, feed with a token, /api/users/me), restarts it and probes until 60 s after healthy.
set -u
RES_ROOT="$1"; OUT="$2"; B=http://localhost:8080; C=instaklon-identity-service
J=$(mktemp -d); log(){ echo "$(date -u +%H:%M:%S) $*" | tee -a "$OUT"; }
# find the run's k6.log once it exists
until K=$(ls -t "$RES_ROOT"/*/run-1/k6.log 2>/dev/null | head -1) && [ -n "$K" ]; do sleep 2; done
log "k6 log $K"
until grep -qE "mixed +\[ *[1-9]" "$K"; do sleep 1; done
log "measured scenarios started"
U="outage_probe_$RANDOM"; E="$U@example.com"; P='probe-password-123'
curl -s -o /dev/null -w "%{http_code}" -c $J/c -H 'Content-Type: application/json' \
  -d "{\"username\":\"$U\",\"email\":\"$E\",\"password\":\"$P\"}" $B/api/auth/register > $J/r
TOKEN=$(curl -s -c $J/c -H 'Content-Type: application/json' -d "{\"email\":\"$E\",\"password\":\"$P\"}" $B/api/auth/login | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
log "probe user $U register $(cat $J/r), token ${#TOKEN} chars"
probe(){ # label
  local login refresh feed me
  login=$(curl -s -o /dev/null -m 10 -w "%{http_code} %{time_total}s" -H 'Content-Type: application/json' -d "{\"email\":\"$E\",\"password\":\"$P\"}" $B/api/auth/login)
  refresh=$(curl -s -o /dev/null -m 10 -w "%{http_code}" -b $J/c -X POST $B/api/auth/refresh)
  feed=$(curl -s -o /dev/null -m 10 -w "%{http_code}" -H "Authorization: Bearer $TOKEN" $B/api/feed)
  me=$(curl -s -o /dev/null -m 10 -w "%{http_code}" -H "Authorization: Bearer $TOKEN" $B/api/users/me)
  log "  $1 login $login  refresh $refresh  feed $feed  me $me"
}
sleep 20; probe "before"
docker stop -t 10 $C >/dev/null; log "identity-service stopped"
S=$(date +%s); while [ $(( $(date +%s) - S )) -lt 60 ]; do probe "t+$(( $(date +%s) - S ))s"; sleep 5; done
docker start $C >/dev/null; log "identity-service started"
S=$(date +%s); until curl -s -m 2 http://127.0.0.1:8096/actuator/health | grep -q '"UP"' || [ $(( $(date +%s) - S )) -gt 180 ]; do probe "starting"; sleep 5; done
log "identity-service healthy"
S=$(date +%s); while [ $(( $(date +%s) - S )) -lt 60 ]; do probe "after+$(( $(date +%s) - S ))s"; sleep 5; done
log "done"
