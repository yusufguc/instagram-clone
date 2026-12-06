### v5 (full, 3 runs, commit e694d9b)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **4** | 3 | 4 | 4 |
| mixed latency p95 (ms) | **14** | 12 | 15 | 14 |
| mixed latency p99 (ms) | **45** | 24 | 54 | 45 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17413** | 17455 | 17337 | 17413 |
| total requests (all scenarios) | **22794** | 22806 | 22699 | 22794 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **832** | 675 | 832 | 836 |
| upload_to_published p95 (ms) | **1093** | 1081 | 1238 | 1093 |
| upload_to_published p99 (ms) | **1249** | 1205 | 2136 | 1249 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **415** | 415 | 417 | 415 |
| like_to_notification p95 (ms) | **643** | 639 | 647 | 643 |
| like_to_notification p99 (ms) | **665** | 650 | 767 | 665 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **3261** | 3666 | 3236 | 3261 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **2389** | 2367 | 2389 | 2410 |
| max CPU, application containers summed (% of one core; budget 400) | **207** | 222 | 207 | 194 |
| max outbox unsent events (core-service) | **65** | 65 | 60 | 102 |
| max outbox unsent events (moderation-service) | **2** | 2 | 4 | 2 |
| max posts pending moderation | **74** | 65 | 74 | 74 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, core-service) | **125** | 103 | 125 | 129 |
| max JVM heap used (MiB, moderation-service) | **81** | 80 | 81 | 81 |
| max JVM heap used (MiB, notification-service) | **77** | 70 | 77 | 80 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.714** | 0.697 | 0.853 | 0.714 |
| max memory (MiB): instaklon-api-gateway | **300.5** | 293.6 | 307.7 | 300.5 |
| max memory (MiB): instaklon-core-service | **545.4** | 528.5 | 545.4 | 562.3 |
| max memory (MiB): instaklon-garage | **5.0** | 4.8 | 5.1 | 5.0 |
| max memory (MiB): instaklon-grafana | **73.3** | 73.3 | 73.3 | 73.3 |
| max memory (MiB): instaklon-identity-service | **391.8** | 391.8 | 390.7 | 396.1 |
| max memory (MiB): instaklon-jaeger | **505.4** | 505.4 | n/a | n/a |
| max memory (MiB): instaklon-kafka | **436.4** | 416.1 | 440.8 | 436.4 |
| max memory (MiB): instaklon-media-service | **369.6** | 378.9 | 366.9 | 369.6 |
| max memory (MiB): instaklon-moderation-service | **403.5** | 403.9 | 398.9 | 403.5 |
| max memory (MiB): instaklon-notification-service | **381.2** | 376 | 381.2 | 382.8 |
| max memory (MiB): instaklon-nsfw-model | **104.4** | 104.4 | 104.4 | 104.4 |
| max memory (MiB): instaklon-postgres | **168.1** | 163.5 | 168.1 | 168.1 |
| max memory (MiB): instaklon-prometheus | **64.8** | 72.0 | 63.7 | 64.8 |
| max memory (MiB): instaklon-redis | **10.5** | 10.5 | 10.6 | 10.4 |
| max CPU (% of one core): instaklon-api-gateway | **61** | 68 | 61 | 61 |
| max CPU (% of one core): instaklon-core-service | **100** | 100 | 109 | 89 |
| max CPU (% of one core): instaklon-garage | **10** | 9 | 10 | 11 |
| max CPU (% of one core): instaklon-grafana | **3** | 3 | 5 | 0 |
| max CPU (% of one core): instaklon-identity-service | **26** | 27 | 26 | 26 |
| max CPU (% of one core): instaklon-jaeger | **16** | 16 | n/a | n/a |
| max CPU (% of one core): instaklon-kafka | **9** | 9 | 22 | 7 |
| max CPU (% of one core): instaklon-media-service | **49** | 47 | 49 | 50 |
| max CPU (% of one core): instaklon-moderation-service | **15** | 15 | 19 | 13 |
| max CPU (% of one core): instaklon-notification-service | **42** | 49 | 34 | 42 |
| max CPU (% of one core): instaklon-nsfw-model | **210** | 204 | 212 | 210 |
| max CPU (% of one core): instaklon-postgres | **14** | 15 | 14 | 14 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 | 2 | 0 |
| max CPU (% of one core): instaklon-redis | **2** | 2 | 5 | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
