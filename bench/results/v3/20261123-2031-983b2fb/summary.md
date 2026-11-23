### v3 (full, 3 runs, commit 983b2fb)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **3** | 3 | 3 | 3 |
| mixed latency p95 (ms) | **12** | 12 | 12 | 12 |
| mixed latency p99 (ms) | **26** | 26 | 23 | 29 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17498** | 17445 | 17502 | 17498 |
| total requests (all scenarios) | **22942** | 22878 | 22963 | 22942 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **665** | 662 | 823 | 665 |
| upload_to_published p95 (ms) | **1061** | 1043 | 1071 | 1061 |
| upload_to_published p99 (ms) | **1242** | 1099 | 1242 | 1258 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **415** | 416 | 414 | 415 |
| like_to_notification p95 (ms) | **644** | 644 | 643 | 646 |
| like_to_notification p99 (ms) | **698** | 883 | 698 | 690 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **2547** | 2547 | 2529 | 2573 |
| max memory, application containers summed (MiB; budget 2048) | **1766** | 1766 | 1748 | 1768 |
| max CPU, application containers summed (% of one core; budget 400) | **167** | 197 | 167 | 124 |
| max outbox unsent events (monolith) | **91** | 25 | 105 | 91 |
| max outbox unsent events (moderation-service) | **3** | 3 | 2 | 3 |
| max posts pending moderation | **100** | 94 | 103 | 100 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, monolith) | **109** | 110 | 107 | 109 |
| max JVM heap used (MiB, moderation-service) | **83** | 83 | 84 | 83 |
| max JVM heap used (MiB, notification-service) | **68** | 71 | 64 | 68 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.678** | 0.678 | 0.744 | 0.608 |
| max memory (MiB): instaklon-api-gateway | **333.2** | 333.2 | 330.8 | 339.6 |
| max memory (MiB): instaklon-app | **662.7** | 667.3 | 651.6 | 662.7 |
| max memory (MiB): instaklon-garage | **5.2** | 5.2 | 5.1 | 5.4 |
| max memory (MiB): instaklon-grafana | **72.8** | 68.9 | 72.8 | 72.9 |
| max memory (MiB): instaklon-kafka | **426.8** | 426.8 | 425.6 | 434.1 |
| max memory (MiB): instaklon-moderation-service | **511.9** | 511.9 | 511.9 | 511.9 |
| max memory (MiB): instaklon-notification-service | **256** | 256 | 256 | 256 |
| max memory (MiB): instaklon-nsfw-model | **104.3** | 104.2 | 104.3 | 104.7 |
| max memory (MiB): instaklon-postgres | **126.9** | 126.9 | 120 | 133.9 |
| max memory (MiB): instaklon-prometheus | **46.5** | 51.3 | 46.4 | 46.5 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 | 10.6 | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **57** | 68 | 57 | 42 |
| max CPU (% of one core): instaklon-app | **107** | 107 | 101 | 108 |
| max CPU (% of one core): instaklon-garage | **1** | 10 | 1 | 1 |
| max CPU (% of one core): instaklon-grafana | **0** | 0 | 1 | 0 |
| max CPU (% of one core): instaklon-kafka | **6** | 12 | 6 | 6 |
| max CPU (% of one core): instaklon-moderation-service | **17** | 21 | 16 | 17 |
| max CPU (% of one core): instaklon-notification-service | **41** | 50 | 41 | 33 |
| max CPU (% of one core): instaklon-nsfw-model | **201** | 216 | 201 | 199 |
| max CPU (% of one core): instaklon-postgres | **18** | 18 | 16 | 21 |
| max CPU (% of one core): instaklon-prometheus | **0** | 6 | 0 | 0 |
| max CPU (% of one core): instaklon-redis | **3** | 2 | 3 | 3 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
