### v3 (stress, 1 runs, commit 983b2fb)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **561** | 561 |
| mixed latency p95 (ms) | **1229** | 1229 |
| mixed latency p99 (ms) | **1737** | 1737 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **85683** | 85683 |
| total requests (all scenarios) | **90752** | 90752 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **1049** | 1049 |
| upload_to_published p95 (ms) | **2781** | 2781 |
| upload_to_published p99 (ms) | **3358** | 3358 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **627** | 627 |
| like_to_notification p95 (ms) | **1610** | 1610 |
| like_to_notification p99 (ms) | **2325** | 2325 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2842** | 2842 |
| max memory, application containers summed (MiB; budget 2048) | **1993** | 1993 |
| max CPU, application containers summed (% of one core; budget 400) | **351** | 351 |
| max outbox unsent events (monolith) | **163** | 163 |
| max outbox unsent events (moderation-service) | **4** | 4 |
| max posts pending moderation | **97** | 97 |
| max Hikari pending connections | **159** | 159 |
| max JVM heap used (MiB, monolith) | **220** | 220 |
| max JVM heap used (MiB, moderation-service) | **81** | 81 |
| max JVM heap used (MiB, notification-service) | **64** | 64 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.528** | 0.528 |
| max memory (MiB): instaklon-api-gateway | **383.3** | 383.3 |
| max memory (MiB): instaklon-app | **854.9** | 854.9 |
| max memory (MiB): instaklon-garage | **5.1** | 5.1 |
| max memory (MiB): instaklon-grafana | **69.2** | 69.2 |
| max memory (MiB): instaklon-kafka | **420.7** | 420.7 |
| max memory (MiB): instaklon-moderation-service | **511.9** | 511.9 |
| max memory (MiB): instaklon-notification-service | **256** | 256 |
| max memory (MiB): instaklon-nsfw-model | **104.1** | 104.1 |
| max memory (MiB): instaklon-postgres | **198.3** | 198.3 |
| max memory (MiB): instaklon-prometheus | **59.8** | 59.8 |
| max memory (MiB): instaklon-redis | **10.7** | 10.7 |
| max CPU (% of one core): instaklon-api-gateway | **88** | 88 |
| max CPU (% of one core): instaklon-app | **246** | 246 |
| max CPU (% of one core): instaklon-garage | **2** | 2 |
| max CPU (% of one core): instaklon-grafana | **4** | 4 |
| max CPU (% of one core): instaklon-kafka | **28** | 28 |
| max CPU (% of one core): instaklon-moderation-service | **17** | 17 |
| max CPU (% of one core): instaklon-notification-service | **49** | 49 |
| max CPU (% of one core): instaklon-nsfw-model | **214** | 214 |
| max CPU (% of one core): instaklon-postgres | **90** | 90 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 |
| max CPU (% of one core): instaklon-redis | **7** | 7 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
k6 exit code was not 0 (a threshold failed) in run(s): [1]
