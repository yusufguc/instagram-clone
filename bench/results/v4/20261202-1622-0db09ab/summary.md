### v4 (full, 3 runs, commit 0db09ab)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **3** | 3 | 3 | 3 |
| mixed latency p95 (ms) | **11** | 12 | 11 | 11 |
| mixed latency p99 (ms) | **20** | 23 | 20 | 20 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17493** | 17529 | 17493 | 17320 |
| total requests (all scenarios) | **22764** | 22853 | 22764 | 22509 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **673** | 676 | 673 | 672 |
| upload_to_published p95 (ms) | **1078** | 1074 | 1078 | 1078 |
| upload_to_published p99 (ms) | **1149** | 1149 | 1149 | 1187 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **415** | 416 | 415 | 414 |
| like_to_notification p95 (ms) | **639** | 639 | 640 | 635 |
| like_to_notification p99 (ms) | **649** | 651 | 648 | 649 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **3341** | 3345 | 3341 | 3318 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **1901** | 1903 | 1901 | 1879 |
| max CPU, application containers summed (% of one core; budget 400) | **122** | 122 | 120 | 151 |
| max outbox unsent events (monolith) | **47** | 19 | 47 | 98 |
| max outbox unsent events (moderation-service) | **3** | 3 | 3 | 3 |
| max posts pending moderation | **64** | 64 | 76 | 62 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, monolith) | **102** | 100 | 102 | 102 |
| max JVM heap used (MiB, moderation-service) | **80** | 79 | 81 | 80 |
| max JVM heap used (MiB, notification-service) | **64** | 64 | 64 | 64 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.662** | 0.739 | 0.662 | 0.600 |
| max memory (MiB): instaklon-api-gateway | **275.8** | 274.2 | 275.8 | 277.1 |
| max memory (MiB): instaklon-app | **508.6** | 522.6 | 508.6 | 508.2 |
| max memory (MiB): instaklon-garage | **75.1** | 75.1 | 75.1 | 75.0 |
| max memory (MiB): instaklon-grafana | **207.9** | 207.9 | 207.9 | 208 |
| max memory (MiB): instaklon-kafka | **647.6** | 639.4 | 647.6 | 648.1 |
| max memory (MiB): instaklon-media-service | **345** | 345 | 358.2 | 342.7 |
| max memory (MiB): instaklon-moderation-service | **398.1** | 401.1 | 398.1 | 394 |
| max memory (MiB): instaklon-notification-service | **361.9** | 360.6 | 362.6 | 361.9 |
| max memory (MiB): instaklon-nsfw-model | **194** | 194 | 194.1 | 194 |
| max memory (MiB): instaklon-postgres | **162.3** | 165.8 | 162.2 | 162.3 |
| max memory (MiB): instaklon-prometheus | **146.4** | 144.2 | 146.4 | 147.4 |
| max memory (MiB): instaklon-redis | **20.4** | 20.4 | 20.4 | 20.4 |
| max CPU (% of one core): instaklon-api-gateway | **40** | 40 | 32 | 54 |
| max CPU (% of one core): instaklon-app | **103** | 103 | 104 | 101 |
| max CPU (% of one core): instaklon-garage | **11** | 12 | 11 | 11 |
| max CPU (% of one core): instaklon-grafana | **5** | 5 | 8 | 4 |
| max CPU (% of one core): instaklon-kafka | **3** | 5 | 3 | 3 |
| max CPU (% of one core): instaklon-media-service | **50** | 46 | 51 | 50 |
| max CPU (% of one core): instaklon-moderation-service | **16** | 16 | 15 | 16 |
| max CPU (% of one core): instaklon-notification-service | **28** | 38 | 28 | 19 |
| max CPU (% of one core): instaklon-nsfw-model | **201** | 199 | 210 | 201 |
| max CPU (% of one core): instaklon-postgres | **12** | 10 | 12 | 12 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 | 1 | 2 |
| max CPU (% of one core): instaklon-redis | **1** | 1 | 1 | 1 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
