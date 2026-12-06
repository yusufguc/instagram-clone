### v5 (full, 3 runs, commit e694d9b)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **4** | 4 | 4 | 4 |
| mixed latency p95 (ms) | **16** | 17 | 16 | 13 |
| mixed latency p99 (ms) | **81** | 104 | 81 | 29 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17443** | 17391 | 17480 | 17443 |
| total requests (all scenarios) | **22781** | 22734 | 22817 | 22781 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **835** | 836 | 784 | 835 |
| upload_to_published p95 (ms) | **1092** | 1097 | 1092 | 1080 |
| upload_to_published p99 (ms) | **1281** | 1249 | 1296 | 1281 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **417** | 416 | 417 | 418 |
| like_to_notification p95 (ms) | **640** | 641 | 640 | 640 |
| like_to_notification p99 (ms) | **660** | 731 | 658 | 660 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **3586** | 3616 | 3582 | 3586 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **2292** | 2350 | 2292 | 2282 |
| max CPU, application containers summed (% of one core; budget 400) | **190** | 190 | 187 | 196 |
| max outbox unsent events (core-service) | **59** | 59 | 109 | 22 |
| max outbox unsent events (moderation-service) | **3** | 3 | 4 | 2 |
| max posts pending moderation | **68** | 68 | 67 | 76 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, core-service) | **98** | 100 | 98 | 97 |
| max JVM heap used (MiB, moderation-service) | **79** | 79 | 80 | 79 |
| max JVM heap used (MiB, notification-service) | **64** | 64 | 64 | 64 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.792** | 0.928 | 0.726 | 0.792 |
| max memory (MiB): instaklon-api-gateway | **281.4** | 281.8 | 281.4 | 276.6 |
| max memory (MiB): instaklon-core-service | **516** | 516 | 516.6 | 510.4 |
| max memory (MiB): instaklon-garage | **20.5** | 19.7 | 20.6 | 20.5 |
| max memory (MiB): instaklon-grafana | **201.1** | 199.1 | 201.1 | 201.4 |
| max memory (MiB): instaklon-identity-service | **384.7** | 409.3 | 384.5 | 384.7 |
| max memory (MiB): instaklon-kafka | **552.2** | 517.7 | 552.2 | 554.2 |
| max memory (MiB): instaklon-media-service | **352.8** | 362.2 | 349.1 | 352.8 |
| max memory (MiB): instaklon-moderation-service | **398** | 402.2 | 398 | 396.5 |
| max memory (MiB): instaklon-notification-service | **363.9** | 396.8 | 362.7 | 363.9 |
| max memory (MiB): instaklon-nsfw-model | **181.8** | 181.8 | 182.1 | 181.8 |
| max memory (MiB): instaklon-postgres | **203.3** | 206.1 | 203.3 | 201.5 |
| max memory (MiB): instaklon-prometheus | **131** | 139.8 | 130.7 | 131 |
| max memory (MiB): instaklon-redis | **20.6** | 20.4 | 20.6 | 20.6 |
| max CPU (% of one core): instaklon-api-gateway | **54** | 60 | 49 | 54 |
| max CPU (% of one core): instaklon-core-service | **85** | 79 | 85 | 98 |
| max CPU (% of one core): instaklon-garage | **10** | 12 | 9 | 10 |
| max CPU (% of one core): instaklon-grafana | **6** | 0 | 13 | 6 |
| max CPU (% of one core): instaklon-identity-service | **26** | 27 | 25 | 26 |
| max CPU (% of one core): instaklon-kafka | **11** | 11 | 24 | 7 |
| max CPU (% of one core): instaklon-media-service | **50** | 50 | 49 | 50 |
| max CPU (% of one core): instaklon-moderation-service | **15** | 15 | 17 | 13 |
| max CPU (% of one core): instaklon-notification-service | **41** | 43 | 40 | 41 |
| max CPU (% of one core): instaklon-nsfw-model | **210** | 210 | 202 | 213 |
| max CPU (% of one core): instaklon-postgres | **15** | 15 | 20 | 14 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 | 3 | 0 |
| max CPU (% of one core): instaklon-redis | **3** | 2 | 3 | 4 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
