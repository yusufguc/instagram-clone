### v2 (full, 1 runs, commit 2709765)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **3** | 3 |
| mixed latency p95 (ms) | **10** | 10 |
| mixed latency p99 (ms) | **18** | 18 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17462** | 17462 |
| total requests (all scenarios) | **22812** | 22812 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **669** | 669 |
| upload_to_published p95 (ms) | **1062** | 1062 |
| upload_to_published p99 (ms) | **1194** | 1194 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **413** | 413 |
| like_to_notification p95 (ms) | **637** | 637 |
| like_to_notification p99 (ms) | **646** | 646 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2781** | 2781 |
| max memory, application containers summed (MiB; budget 2048) | **1536** | 1536 |
| max CPU, application containers summed (% of one core; budget 400) | **112** | 112 |
| max outbox unsent events (monolith) | **26** | 26 |
| max outbox unsent events (moderation-service) | **4** | 4 |
| max posts pending moderation | **104** | 104 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **118** | 118 |
| max JVM heap used (MiB, moderation-service) | **78** | 78 |
| max memory (MiB): instaklon-api-gateway | **348.9** | 348.9 |
| max memory (MiB): instaklon-app | **676.5** | 676.5 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 |
| max memory (MiB): instaklon-grafana | **66.8** | 66.8 |
| max memory (MiB): instaklon-jaeger | **512** | 512 |
| max memory (MiB): instaklon-kafka | **424.1** | 424.1 |
| max memory (MiB): instaklon-moderation-service | **511.9** | 511.9 |
| max memory (MiB): instaklon-nsfw-model | **103.8** | 103.8 |
| max memory (MiB): instaklon-postgres | **90.2** | 90.2 |
| max memory (MiB): instaklon-prometheus | **56.0** | 56.0 |
| max memory (MiB): instaklon-redis | **10.5** | 10.5 |
| max CPU (% of one core): instaklon-api-gateway | **67** | 67 |
| max CPU (% of one core): instaklon-app | **103** | 103 |
| max CPU (% of one core): instaklon-garage | **2** | 2 |
| max CPU (% of one core): instaklon-grafana | **0** | 0 |
| max CPU (% of one core): instaklon-jaeger | **45** | 45 |
| max CPU (% of one core): instaklon-kafka | **10** | 10 |
| max CPU (% of one core): instaklon-moderation-service | **15** | 15 |
| max CPU (% of one core): instaklon-nsfw-model | **198** | 198 |
| max CPU (% of one core): instaklon-postgres | **13** | 13 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 |
| max CPU (% of one core): instaklon-redis | **2** | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
