#!/usr/bin/env bash
# Registration -> visible in core-service: N registrations, each followed by GET /api/users/me every 20 ms until 200.
# Also a POST /api/posts right after registration is not needed here (no media); /me is core's view of the user.
set -u; N=${1:-50}; B=http://localhost:8080; OUT=$2
for i in $(seq 1 $N); do
  U="regprobe_${RANDOM}_$i"
  BODY=$(curl -s -H 'Content-Type: application/json' -d "{\"username\":\"$U\",\"email\":\"$U@example.com\",\"password\":\"probe-password-123\"}" $B/api/auth/register)
  T0=$(python3 -c 'import time;print(time.time())')
  TOKEN=$(echo "$BODY" | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
  n=0
  until [ "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $TOKEN" $B/api/users/me)" = 200 ]; do n=$((n+1)); [ $n -gt 500 ] && break; sleep 0.02; done
  T1=$(python3 -c 'import time;print(time.time())')
  python3 -c "print(f'{($T1-$T0)*1000:.0f} $n')" >> "$OUT"
  sleep 0.5
done
python3 - "$OUT" <<'PY'
import sys,statistics
v=sorted(float(l.split()[0]) for l in open(sys.argv[1]))
q=lambda p: v[min(len(v)-1,int(round(p*(len(v)-1))))]
print(f"n={len(v)} p50={q(.5):.0f} ms p95={q(.95):.0f} ms max={v[-1]:.0f} ms first-try-200={sum(1 for l in open(sys.argv[1]) if l.split()[1]=='0')}")
PY
