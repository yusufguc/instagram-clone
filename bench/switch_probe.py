#!/usr/bin/env python3
"""The client side of bench/switch-rehearsal.sh: users, live sessions, a probe that runs through the whole switch, and the report.

    switch_probe.py setup  --base URL --users N --state FILE      register N users through the gateway, log each in, keep the cookies
    switch_probe.py probe  --base URL --state FILE --out TSV --stop-file FILE     probe until the stop file exists
    switch_probe.py report --base URL --state FILE --probe TSV --window START END [--switch-seconds S]
                                                            final refresh of every session, then the numbers as JSON on stdout

Standard library only. The state file holds passwords and refresh cookies of throw-away bench users: the caller keeps it
in a temporary directory and removes it, it never goes into a results folder.

The probe makes one tick every 200 ms (or as soon as the previous one ends): one login of a fixed user, one refresh of the next
stored session in turn (the cookie it gets back replaces the stored one, as a browser would), and one authenticated feed read.
A request that gets no answer is logged with status 0. Nothing is retried: a failed refresh leaves the cookie as it was.
"""
import argparse
import http.client
import json
import os
import re
import sys
import time
import urllib.parse

TICK = 0.2
TIMEOUT = 5


def request(base, method, path, body=None, cookie=None, token=None):
    """Returns (status, headers dict with lower-case names, body text); status 0 when nothing answered."""
    url = urllib.parse.urlsplit(base)
    headers = {}
    data = None
    if body is not None:
        data = json.dumps(body)
        headers["Content-Type"] = "application/json"
    if cookie:
        headers["Cookie"] = "refresh_token=" + cookie
    if token:
        headers["Authorization"] = "Bearer " + token
    conn = http.client.HTTPConnection(url.hostname, url.port or 80, timeout=TIMEOUT)
    try:
        conn.request(method, path, body=data, headers=headers)
        response = conn.getresponse()
        text = response.read().decode("utf-8", "replace")
        return response.status, {k.lower(): v for k, v in response.getheaders()}, text
    except (OSError, http.client.HTTPException):
        return 0, {}, ""
    finally:
        conn.close()


def refresh_cookie(headers):
    match = re.search(r"refresh_token=([^;]+)", headers.get("set-cookie", ""))
    return match.group(1) if match else None


def refresh(base, session):
    """One refresh of a stored session; updates its cookie and token when the answer is 200. Returns the status."""
    status, headers, text = request(base, "POST", "/api/auth/refresh", cookie=session["cookie"])
    if status == 200:
        cookie = refresh_cookie(headers)
        if cookie:
            session["cookie"] = cookie
        try:
            session["token"] = json.loads(text)["accessToken"]
        except (ValueError, KeyError):
            pass
    return status


def setup(args):
    stamp = time.strftime("%H%M%S")
    sessions = []
    for i in range(args.users):
        name = f"sw{stamp}u{i}"
        user = {"username": name, "email": f"{name}@example.com", "password": "password123"}
        status, _, text = request(args.base, "POST", "/api/auth/register", user)
        if status != 201:
            sys.exit(f"register of {name} answered {status}: {text[:200]}")
        status, headers, text = request(args.base, "POST", "/api/auth/login", {"email": user["email"], "password": user["password"]})
        if status != 200:
            sys.exit(f"login of {name} answered {status}: {text[:200]}")
        user["cookie"] = refresh_cookie(headers)
        user["token"] = json.loads(text)["accessToken"]
        sessions.append(user)
    with open(args.state, "w") as f:
        json.dump(sessions, f)
    print(f"{len(sessions)} users registered and logged in through {args.base}")


def probe(args):
    with open(args.state) as f:
        sessions = json.load(f)
    fixed = sessions[0]
    turn = 0
    with open(args.out, "w") as out:
        out.write("t\tkind\tsession\tstatus\tms\n")
        while not os.path.exists(args.stop_file):
            started = time.time()

            def log(kind, session, status, since):
                out.write(f"{since:.3f}\t{kind}\t{session}\t{status}\t{(time.time() - since) * 1000:.0f}\n")

            t = time.time()
            status, _, _ = request(args.base, "POST", "/api/auth/login", {"email": fixed["email"], "password": fixed["password"]})
            log("login", 0, status, t)

            index = turn % len(sessions)
            turn += 1
            t = time.time()
            status = refresh(args.base, sessions[index])
            log("refresh", index, status, t)

            t = time.time()
            status, _, _ = request(args.base, "GET", "/api/feed", token=sessions[0]["token"])
            log("feed", 0, status, t)

            out.flush()
            time.sleep(max(0.0, TICK - (time.time() - started)))
    with open(args.state, "w") as f:
        json.dump(sessions, f)


def report(args):
    with open(args.state) as f:
        sessions = json.load(f)
    rows = []
    with open(args.probe) as f:
        next(f)
        for line in f:
            t, kind, session, status, ms = line.rstrip("\n").split("\t")
            rows.append((float(t), kind, int(session), int(status), int(ms)))

    def counts(kind):
        result = {}
        for _, k, _, status, _ in rows:
            if k == kind:
                result[str(status)] = result.get(str(status), 0) + 1
        return result

    login_bad = [r for r in rows if r[1] == "login" and not 200 <= r[3] < 300]
    refresh_rows = [r for r in rows if r[1] == "refresh"]
    feed_bad = [r for r in rows if r[1] == "feed" and not 200 <= r[3] < 300]

    # Every stored session once more, through the gateway, after the probe has stopped: does each still sign in?
    still_ok = 0
    failed = {}
    for i, session in enumerate(sessions):
        status = refresh(args.base, session)
        if status == 200:
            still_ok += 1
        else:
            failed[str(i)] = status

    first_bad = min((r[0] for r in login_bad), default=None)
    last_bad = max((r[0] for r in login_bad), default=None)
    outage = round(last_bad - first_bad + TICK, 1) if login_bad else 0.0
    result = {
        "window_seconds": round(args.window[1] - args.window[0], 1),
        "probe_requests": len(rows),
        "login": {"statuses": counts("login"), "non_2xx": len(login_bad),
                  "answered_503": sum(1 for r in login_bad if r[3] == 503),
                  "no_answer_status_0": sum(1 for r in login_bad if r[3] == 0),
                  "first_non_2xx_after_start_s": round(first_bad - args.window[0], 1) if login_bad else None,
                  "last_non_2xx_after_start_s": round(last_bad - args.window[0], 1) if login_bad else None,
                  "outage_seconds_first_to_last": outage,
                  "outage_seconds_from_freeze_to_identity_answer": args.switch_seconds},
        "refresh": {"statuses": counts("refresh"),
                    "answered_401_signed_out": sum(1 for r in refresh_rows if r[3] == 401),
                    "answered_503": sum(1 for r in refresh_rows if r[3] == 503),
                    "other_non_2xx": sum(1 for r in refresh_rows if not 200 <= r[3] < 300 and r[3] not in (401, 503))},
        "feed": {"statuses": counts("feed"), "non_2xx": len(feed_bad),
                 "no_answer_status_0": sum(1 for r in feed_bad if r[3] == 0),
                 "answered_503": sum(1 for r in feed_bad if r[3] == 503),
                 "other_non_2xx": sum(1 for r in feed_bad if r[3] not in (0, 503)),
                 "first_non_2xx_after_start_s": round(min(r[0] for r in feed_bad) - args.window[0], 1) if feed_bad else None,
                 "last_non_2xx_after_start_s": round(max(r[0] for r in feed_bad) - args.window[0], 1) if feed_bad else None,
                 "outage_seconds_first_to_last": round(max(r[0] for r in feed_bad) - min(r[0] for r in feed_bad) + TICK, 1) if feed_bad else 0.0},
        "sessions_total": len(sessions),
        "sessions_still_refreshing_at_end": still_ok,
        "sessions_failed_at_end": failed,
    }
    json.dump(result, sys.stdout, indent=2)
    print()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    for name in ("setup", "probe", "report"):
        p = sub.add_parser(name)
        p.add_argument("--base", default="http://localhost:8080")
        p.add_argument("--state", required=True)
        if name == "setup":
            p.add_argument("--users", type=int, default=20)
        if name == "probe":
            p.add_argument("--out", required=True)
            p.add_argument("--stop-file", required=True)
        if name == "report":
            p.add_argument("--probe", required=True)
            p.add_argument("--window", nargs=2, type=float, required=True, metavar=("START", "END"))
            p.add_argument("--switch-seconds", type=float, default=None)
    args = parser.parse_args()
    {"setup": setup, "probe": probe, "report": report}[args.command](args)


if __name__ == "__main__":
    main()
