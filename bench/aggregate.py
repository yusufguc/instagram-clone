#!/usr/bin/env python3
"""Aggregates the run folders of one result set into summary.json and summary.md.

usage: bench/aggregate.py bench/results/<version>/<timestamp>-<sha7>

The headline value of every metric is the MEDIAN across runs (robust against one noisy run); the per-run values are
kept next to it so the spread is visible. Standard library only.
"""
import csv
import json
import statistics
import sys
from pathlib import Path

UNITS = {"b": 1, "kb": 1000, "kib": 1024, "mb": 1000**2, "mib": 1024**2, "gb": 1000**3, "gib": 1024**3}


def parse_bytes(text):
    """'123.4MiB' -> bytes."""
    text = text.strip().lower()
    for unit in sorted(UNITS, key=len, reverse=True):
        if text.endswith(unit):
            return float(text[: -len(unit)]) * UNITS[unit]
    return float(text)


def k6_metric(summary, name, field):
    """One number out of k6's --summary-export, or None if that metric or field is not there."""
    metric = summary.get("metrics", {}).get(name)
    if metric is None:
        return None
    # Older k6 nests the numbers under "values", newer ones put them at the top.
    return metric.get("values", metric).get(field)


# The containers that share the application budget (4 CPUs in every version; 2 GiB in total up to v3, 3 GiB from v4); v0 had only the first,
# v1 added moderation-service, v2 the api-gateway, v3 notification-service, v4 media-service, v5 identity-service (ADR-0017).
APP_BUDGET = ("instaklon-core-service", "instaklon-moderation-service", "instaklon-api-gateway",
              "instaklon-notification-service", "instaklon-media-service", "instaklon-identity-service")


# Result folders written before ADR-0017 step 6 call the container `instaklon-app`; it is the same service as today's
# `instaklon-core-service`. Mapping the old name to the new one keeps older results in the same row (and in the application
# budget), so a report can put v4's row next to v5's.
CONTAINER_ALIASES = {"instaklon-app": "instaklon-core-service"}


def canonical_container(name):
    return CONTAINER_ALIASES.get(name, name)


def read_stats(path):
    """Max CPU % and max memory (MiB) per container, the max of the per-sample sum of memory over all containers,
    and the same sums (CPU and memory) over the application-budget containers only."""
    max_cpu, max_mem, per_time = {}, {}, {}
    budget_mem, budget_cpu = {}, {}
    if not path.exists():
        return max_cpu, max_mem, None, None, None
    with path.open() as f:
        for row in csv.DictReader(f):
            try:
                cpu = float(row["cpu_percent"])
                mem = parse_bytes(row["mem_used"]) / 1024**2
            except (ValueError, KeyError):
                continue
            name = canonical_container(row["container"])
            max_cpu[name] = max(max_cpu.get(name, 0.0), cpu)
            max_mem[name] = max(max_mem.get(name, 0.0), mem)
            per_time[row["time"]] = per_time.get(row["time"], 0.0) + mem
            if name in APP_BUDGET:
                budget_mem[row["time"]] = budget_mem.get(row["time"], 0.0) + mem
                budget_cpu[row["time"]] = budget_cpu.get(row["time"], 0.0) + cpu
    pick = lambda d: max(d.values()) if d else None
    return max_cpu, max_mem, pick(per_time), pick(budget_mem), pick(budget_cpu)


def read_run(run_dir):
    summary = json.loads((run_dir / "summary-k6.json").read_text())
    mixed = "http_req_duration{scenario:mixed}"
    values = {
        "mixed_p50_ms": k6_metric(summary, mixed, "med"),
        "mixed_p95_ms": k6_metric(summary, mixed, "p(95)"),
        "mixed_p99_ms": k6_metric(summary, mixed, "p(99)"),
        # Rate metrics: older k6 exports "rate", newer ones "value".
        "mixed_error_rate": k6_metric(summary, "http_req_failed{scenario:mixed}", "value")
        if k6_metric(summary, "http_req_failed{scenario:mixed}", "value") is not None
        else k6_metric(summary, "http_req_failed{scenario:mixed}", "rate"),
        "mixed_requests": k6_metric(summary, "http_reqs{scenario:mixed}", "count"),
        "total_requests": k6_metric(summary, "http_reqs", "count"),
        # Answers with status 429 in any scenario (setup included): the gateway's rate limit; 0 means it never fired.
        # The sub-metric exists in the summary only because load-test.js has a threshold on it; None if it is missing.
        "responses_429": k6_metric(summary, "http_reqs{status:429}", "count"),
        "upload_to_published_p50_ms": k6_metric(summary, "upload_to_published", "med"),
        "upload_to_published_p95_ms": k6_metric(summary, "upload_to_published", "p(95)"),
        "upload_to_published_p99_ms": k6_metric(summary, "upload_to_published", "p(99)"),
        "upload_timeouts": k6_metric(summary, "upload_timeouts", "count") or 0,
        "like_to_notification_p50_ms": k6_metric(summary, "like_to_notification", "med"),
        "like_to_notification_p95_ms": k6_metric(summary, "like_to_notification", "p(95)"),
        "like_to_notification_p99_ms": k6_metric(summary, "like_to_notification", "p(99)"),
        "notification_timeouts": k6_metric(summary, "notification_timeouts", "count") or 0,
    }
    max_cpu, max_mem, max_total_mem, max_budget_mem, max_budget_cpu = read_stats(run_dir / "stats.csv")
    values["max_memory_total_mib"] = max_total_mem
    # Sum over the application containers, to compare with v0's single container. The CPU sum adds per-container
    # maxima of the same sample, so it is the busiest moment of the whole application.
    values["max_memory_app_budget_mib"] = max_budget_mem
    values["max_cpu_percent_app_budget"] = max_budget_cpu
    for name, v in max_mem.items():
        values[f"max_memory_mib[{name}]"] = v
    for name, v in max_cpu.items():
        values[f"max_cpu_percent[{name}]"] = v
    prom_path = run_dir / "prometheus.json"
    if prom_path.exists():
        prom = json.loads(prom_path.read_text())
        for key in ("max_outbox_unsent_events", "max_moderation_outbox_unsent_events", "max_posts_pending_moderation",
                    "max_hikari_pending_connections"):
            values[key] = prom.get(key)
        heap = prom.get("max_jvm_heap_used_bytes")
        values["max_jvm_heap_used_mib"] = heap / 1024**2 if heap is not None else None
        mod_heap = prom.get("max_moderation_jvm_heap_used_bytes")
        values["max_moderation_jvm_heap_used_mib"] = mod_heap / 1024**2 if mod_heap is not None else None
        notif_heap = prom.get("max_notification_jvm_heap_used_bytes")
        values["max_notification_jvm_heap_used_mib"] = notif_heap / 1024**2 if notif_heap is not None else None
        values["max_notification_process_cpu_usage"] = prom.get("max_notification_process_cpu_usage")
    exit_file = run_dir / "k6-exit-code"
    values["k6_exit_code"] = int(exit_file.read_text()) if exit_file.exists() else None
    return values


def median(values):
    present = [v for v in values if v is not None]
    return statistics.median(present) if present else None


def fmt(value, key):
    if value is None:
        return "n/a"
    if key.endswith("error_rate"):
        return f"{value * 100:.2f}%"
    if key.endswith("_ms"):
        return f"{value:.0f}"
    if key.endswith("cpu_usage"):
        return f"{value:.3f}"
    if key.endswith("_mib"):
        return f"{value:.0f}"
    if key.startswith("max_cpu") or key.startswith("max_cpu_percent_app_budget"):
        return f"{value:.0f}"
    if isinstance(value, float) and value != int(value):
        return f"{value:.1f}"
    return f"{int(value)}"


LABELS = [
    ("mixed_p50_ms", "mixed latency p50 (ms)"),
    ("mixed_p95_ms", "mixed latency p95 (ms)"),
    ("mixed_p99_ms", "mixed latency p99 (ms)"),
    ("mixed_error_rate", "mixed error rate"),
    ("mixed_requests", "mixed requests"),
    ("total_requests", "total requests (all scenarios)"),
    ("responses_429", "429 responses (rate limit; all scenarios)"),
    ("upload_to_published_p50_ms", "upload_to_published p50 (ms)"),
    ("upload_to_published_p95_ms", "upload_to_published p95 (ms)"),
    ("upload_to_published_p99_ms", "upload_to_published p99 (ms)"),
    ("upload_timeouts", "upload timeouts"),
    ("like_to_notification_p50_ms", "like_to_notification p50 (ms)"),
    ("like_to_notification_p95_ms", "like_to_notification p95 (ms)"),
    ("like_to_notification_p99_ms", "like_to_notification p99 (ms)"),
    ("notification_timeouts", "notification timeouts"),
    ("max_memory_total_mib", "max memory, all containers summed (MiB)"),
    ("max_memory_app_budget_mib", "max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4)"),
    ("max_cpu_percent_app_budget", "max CPU, application containers summed (% of one core; budget 400)"),
    ("max_outbox_unsent_events", "max outbox unsent events (core-service)"),
    ("max_moderation_outbox_unsent_events", "max outbox unsent events (moderation-service)"),
    ("max_posts_pending_moderation", "max posts pending moderation"),
    ("max_hikari_pending_connections", "max Hikari pending connections"),
    ("max_jvm_heap_used_mib", "max JVM heap used (MiB, core-service)"),
    ("max_moderation_jvm_heap_used_mib", "max JVM heap used (MiB, moderation-service)"),
    ("max_notification_jvm_heap_used_mib", "max JVM heap used (MiB, notification-service)"),
    ("max_notification_process_cpu_usage", "max process CPU usage (fraction of all Docker VM CPUs, notification-service)"),
]


def main():
    result_dir = Path(sys.argv[1])
    run_dirs = sorted((d for d in result_dir.glob("run-*") if (d / "summary-k6.json").exists()),
                      key=lambda d: int(d.name.split("-")[1]))
    if not run_dirs:
        sys.exit(f"no run folders with a summary-k6.json in {result_dir}")

    runs = [read_run(d) for d in run_dirs]
    keys = list(dict.fromkeys(k for r in runs for k in r))
    med = {k: median([r.get(k) for r in runs]) for k in keys}
    meta_path = result_dir / "meta.json"
    meta = json.loads(meta_path.read_text()) if meta_path.exists() else {}

    (result_dir / "summary.json").write_text(json.dumps(
        {"meta": meta, "runs": len(runs), "median": med, "per_run": runs}, indent=2))

    header = "| metric | median | " + " | ".join(f"run {i + 1}" for i in range(len(runs))) + " |"
    divider = "|---|---:|" + "---:|" * len(runs)

    def row(key, label):
        cells = [fmt(r.get(key), key) for r in runs]
        return f"| {label} | **{fmt(med[key], key)}** | " + " | ".join(cells) + " |"

    lines = [
        f"### {meta.get('version', result_dir.parent.name)} ({meta.get('mode', '?')}, {len(runs)} runs, "
        f"commit {meta.get('git_sha', '?')[:7]}{', dirty' if meta.get('dirty') else ''})",
        "",
        header, divider,
    ]
    lines += [row(k, label) for k, label in LABELS if k in med]
    for prefix, title in (("max_memory_mib[", "max memory (MiB)"), ("max_cpu_percent[", "max CPU (% of one core)")):
        for k in sorted(k for k in med if k.startswith(prefix)):
            lines.append(row(k, f"{title}: {k[len(prefix):-1]}"))
    nonzero = [i + 1 for i, r in enumerate(runs) if r.get("k6_exit_code") not in (0, None)]
    lines += ["",
              "Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). "
              "Memory is the container-reported use (`docker stats`), sampled about every 5 s.",
              f"k6 exit code was not 0 (a threshold failed) in run(s): {nonzero}" if nonzero else
              "All k6 thresholds passed in every run."]
    (result_dir / "summary.md").write_text("\n".join(lines) + "\n")
    print(f"wrote {result_dir / 'summary.json'} and {result_dir / 'summary.md'}")


if __name__ == "__main__":
    main()
