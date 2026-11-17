### v1 (full, 1 runs, commit c0971ec)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **3** | 3 |
| mixed latency p95 (ms) | **9** | 9 |
| mixed latency p99 (ms) | **15** | 15 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17438** | 17438 |
| total requests (all scenarios) | **23307** | 23307 |
| upload_to_published p50 (ms) | **665** | 665 |
| upload_to_published p95 (ms) | **1058** | 1058 |
| upload_to_published p99 (ms) | **1086** | 1086 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **411** | 411 |
| like_to_notification p95 (ms) | **631** | 631 |
| like_to_notification p99 (ms) | **640** | 640 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2324** | 2324 |
| max memory, application containers summed (MiB; budget 2048) | **1148** | 1148 |
| max CPU, application containers summed (% of one core; budget 400) | **112** | 112 |
| max outbox unsent events (monolith) | **66** | 66 |
| max outbox unsent events (moderation-service) | **4** | 4 |
| max posts pending moderation | **98** | 98 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **120** | 120 |
| max JVM heap used (MiB, moderation-service) | **75** | 75 |
| max memory (MiB): instaklon-app | **682.7** | 682.7 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 |
| max memory (MiB): instaklon-grafana | **78.2** | 78.2 |
| max memory (MiB): instaklon-jaeger | **437.4** | 437.4 |
| max memory (MiB): instaklon-kafka | **420.5** | 420.5 |
| max memory (MiB): instaklon-moderation-service | **465.1** | 465.1 |
| max memory (MiB): instaklon-nsfw-model | **104.4** | 104.4 |
| max memory (MiB): instaklon-postgres | **88.0** | 88.0 |
| max memory (MiB): instaklon-prometheus | **46.1** | 46.1 |
| max memory (MiB): instaklon-redis | **10.2** | 10.2 |
| max CPU (% of one core): instaklon-app | **111** | 111 |
| max CPU (% of one core): instaklon-garage | **1** | 1 |
| max CPU (% of one core): instaklon-grafana | **0** | 0 |
| max CPU (% of one core): instaklon-jaeger | **1** | 1 |
| max CPU (% of one core): instaklon-kafka | **6** | 6 |
| max CPU (% of one core): instaklon-moderation-service | **12** | 12 |
| max CPU (% of one core): instaklon-nsfw-model | **213** | 213 |
| max CPU (% of one core): instaklon-postgres | **11** | 11 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 |
| max CPU (% of one core): instaklon-redis | **1** | 1 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
