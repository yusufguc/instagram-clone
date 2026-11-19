### v2 (stress, 1 runs, commit 2709765)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **465** | 465 |
| mixed latency p95 (ms) | **878** | 878 |
| mixed latency p99 (ms) | **1091** | 1091 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **101879** | 101879 |
| total requests (all scenarios) | **106759** | 106759 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **876** | 876 |
| upload_to_published p95 (ms) | **1987** | 1987 |
| upload_to_published p99 (ms) | **2263** | 2263 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **578** | 578 |
| like_to_notification p95 (ms) | **1676** | 1676 |
| like_to_notification p99 (ms) | **2202** | 2202 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2529** | 2529 |
| max memory, application containers summed (MiB; budget 2048) | **1704** | 1704 |
| max CPU, application containers summed (% of one core; budget 400) | **364** | 364 |
| max outbox unsent events (monolith) | **166** | 166 |
| max outbox unsent events (moderation-service) | **2** | 2 |
| max posts pending moderation | **87** | 87 |
| max Hikari pending connections | **77** | 77 |
| max JVM heap used (MiB, monolith) | **207** | 207 |
| max JVM heap used (MiB, moderation-service) | **77** | 77 |
| max memory (MiB): instaklon-api-gateway | **375.5** | 375.5 |
| max memory (MiB): instaklon-app | **824.8** | 824.8 |
| max memory (MiB): instaklon-garage | **6.5** | 6.5 |
| max memory (MiB): instaklon-grafana | **67.1** | 67.1 |
| max memory (MiB): instaklon-kafka | **421.2** | 421.2 |
| max memory (MiB): instaklon-moderation-service | **506.7** | 506.7 |
| max memory (MiB): instaklon-nsfw-model | **102.1** | 102.1 |
| max memory (MiB): instaklon-postgres | **180.4** | 180.4 |
| max memory (MiB): instaklon-prometheus | **51.8** | 51.8 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **80** | 80 |
| max CPU (% of one core): instaklon-app | **278** | 278 |
| max CPU (% of one core): instaklon-garage | **2** | 2 |
| max CPU (% of one core): instaklon-grafana | **3** | 3 |
| max CPU (% of one core): instaklon-kafka | **9** | 9 |
| max CPU (% of one core): instaklon-moderation-service | **16** | 16 |
| max CPU (% of one core): instaklon-nsfw-model | **206** | 206 |
| max CPU (% of one core): instaklon-postgres | **98** | 98 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 |
| max CPU (% of one core): instaklon-redis | **6** | 6 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
k6 exit code was not 0 (a threshold failed) in run(s): [1]
