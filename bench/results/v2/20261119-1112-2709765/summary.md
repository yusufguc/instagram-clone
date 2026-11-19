### v2 (full, 3 runs, commit 2709765)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **3** | 3 | 3 | 3 |
| mixed latency p95 (ms) | **10** | 10 | 10 | 11 |
| mixed latency p99 (ms) | **18** | 17 | 18 | 19 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17468** | 17441 | 17468 | 17479 |
| total requests (all scenarios) | **22849** | 22814 | 22849 | 22900 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **673** | 673 | 670 | 680 |
| upload_to_published p95 (ms) | **1062** | 1070 | 1062 | 1058 |
| upload_to_published p99 (ms) | **1176** | 1236 | 1176 | 1086 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **412** | 411 | 412 | 412 |
| like_to_notification p95 (ms) | **637** | 637 | 637 | 640 |
| like_to_notification p99 (ms) | **646** | 646 | 647 | 646 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **2272** | 2233 | 2274 | 2272 |
| max memory, application containers summed (MiB; budget 2048) | **1504** | 1502 | 1505 | 1504 |
| max CPU, application containers summed (% of one core; budget 400) | **131** | 124 | 170 | 131 |
| max outbox unsent events (monolith) | **73** | 79 | 18 | 73 |
| max outbox unsent events (moderation-service) | **4** | 4 | 5 | 2 |
| max posts pending moderation | **86** | 79 | 93 | 86 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, monolith) | **109** | 107 | 109 | 109 |
| max JVM heap used (MiB, moderation-service) | **78** | 78 | 78 | 79 |
| max memory (MiB): instaklon-api-gateway | **336.9** | 334.9 | 336.9 | 338.7 |
| max memory (MiB): instaklon-app | **660** | 658.1 | 666 | 660 |
| max memory (MiB): instaklon-garage | **5.1** | 5.0 | 5.1 | 5.2 |
| max memory (MiB): instaklon-grafana | **75.3** | 68.2 | 75.4 | 75.3 |
| max memory (MiB): instaklon-kafka | **436** | 425.5 | 436.9 | 436 |
| max memory (MiB): instaklon-moderation-service | **510.1** | 511.2 | 502.9 | 510.1 |
| max memory (MiB): instaklon-nsfw-model | **103.6** | 103.6 | 103.6 | 103.8 |
| max memory (MiB): instaklon-postgres | **93.2** | 85.8 | 93.2 | 94.4 |
| max memory (MiB): instaklon-prometheus | **45.4** | 48.4 | 45.4 | 45.4 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 | 10.6 | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **46** | 46 | 68 | 39 |
| max CPU (% of one core): instaklon-app | **103** | 98 | 103 | 104 |
| max CPU (% of one core): instaklon-garage | **2** | 2 | 1 | 21 |
| max CPU (% of one core): instaklon-grafana | **1** | 1 | 1 | 1 |
| max CPU (% of one core): instaklon-kafka | **11** | 11 | 13 | 6 |
| max CPU (% of one core): instaklon-moderation-service | **14** | 14 | 14 | 14 |
| max CPU (% of one core): instaklon-nsfw-model | **200** | 208 | 198 | 200 |
| max CPU (% of one core): instaklon-postgres | **12** | 12 | 14 | 10 |
| max CPU (% of one core): instaklon-prometheus | **1** | 0 | 1 | 1 |
| max CPU (% of one core): instaklon-redis | **2** | 1 | 2 | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
