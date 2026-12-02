### v4 (full, 1 runs, commit 0db09ab)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **4** | 4 |
| mixed latency p95 (ms) | **14** | 14 |
| mixed latency p99 (ms) | **42** | 42 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17448** | 17448 |
| total requests (all scenarios) | **22798** | 22798 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **832** | 832 |
| upload_to_published p95 (ms) | **1081** | 1081 |
| upload_to_published p99 (ms) | **1136** | 1136 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **417** | 417 |
| like_to_notification p95 (ms) | **640** | 640 |
| like_to_notification p99 (ms) | **650** | 650 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **3236** | 3236 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **1971** | 1971 |
| max CPU, application containers summed (% of one core; budget 400) | **181** | 181 |
| max outbox unsent events (monolith) | **45** | 45 |
| max outbox unsent events (moderation-service) | **3** | 3 |
| max posts pending moderation | **69** | 69 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **109** | 109 |
| max JVM heap used (MiB, moderation-service) | **80** | 80 |
| max JVM heap used (MiB, notification-service) | **69** | 69 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.800** | 0.800 |
| max memory (MiB): instaklon-api-gateway | **294.4** | 294.4 |
| max memory (MiB): instaklon-app | **541.7** | 541.7 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 |
| max memory (MiB): instaklon-grafana | **82.5** | 82.5 |
| max memory (MiB): instaklon-jaeger | **500.8** | 500.8 |
| max memory (MiB): instaklon-kafka | **426.9** | 426.9 |
| max memory (MiB): instaklon-media-service | **368** | 368 |
| max memory (MiB): instaklon-moderation-service | **399.1** | 399.1 |
| max memory (MiB): instaklon-notification-service | **370.9** | 370.9 |
| max memory (MiB): instaklon-nsfw-model | **103** | 103 |
| max memory (MiB): instaklon-postgres | **138.7** | 138.7 |
| max memory (MiB): instaklon-prometheus | **47.2** | 47.2 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **45** | 45 |
| max CPU (% of one core): instaklon-app | **106** | 106 |
| max CPU (% of one core): instaklon-garage | **11** | 11 |
| max CPU (% of one core): instaklon-grafana | **0** | 0 |
| max CPU (% of one core): instaklon-jaeger | **2** | 2 |
| max CPU (% of one core): instaklon-kafka | **19** | 19 |
| max CPU (% of one core): instaklon-media-service | **51** | 51 |
| max CPU (% of one core): instaklon-moderation-service | **18** | 18 |
| max CPU (% of one core): instaklon-notification-service | **50** | 50 |
| max CPU (% of one core): instaklon-nsfw-model | **204** | 204 |
| max CPU (% of one core): instaklon-postgres | **13** | 13 |
| max CPU (% of one core): instaklon-prometheus | **2** | 2 |
| max CPU (% of one core): instaklon-redis | **2** | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
