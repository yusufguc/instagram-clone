### v4 (stress, 1 runs, commit 0db09ab)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **494** | 494 |
| mixed latency p95 (ms) | **912** | 912 |
| mixed latency p99 (ms) | **1148** | 1148 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **99339** | 99339 |
| total requests (all scenarios) | **104154** | 104154 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **1048** | 1048 |
| upload_to_published p95 (ms) | **3017** | 3017 |
| upload_to_published p99 (ms) | **3442** | 3442 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **539** | 539 |
| like_to_notification p95 (ms) | **1422** | 1422 |
| like_to_notification p99 (ms) | **1813** | 1813 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2933** | 2933 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **2064** | 2064 |
| max CPU, application containers summed (% of one core; budget 400) | **290** | 290 |
| max outbox unsent events (monolith) | **60** | 60 |
| max outbox unsent events (moderation-service) | **2** | 2 |
| max posts pending moderation | **73** | 73 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, monolith) | **130** | 130 |
| max JVM heap used (MiB, moderation-service) | **81** | 81 |
| max JVM heap used (MiB, notification-service) | **63** | 63 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.778** | 0.778 |
| max memory (MiB): instaklon-api-gateway | **360.5** | 360.5 |
| max memory (MiB): instaklon-app | **579.6** | 579.6 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 |
| max memory (MiB): instaklon-grafana | **70.8** | 70.8 |
| max memory (MiB): instaklon-kafka | **419.2** | 419.2 |
| max memory (MiB): instaklon-media-service | **360.1** | 360.1 |
| max memory (MiB): instaklon-moderation-service | **396** | 396 |
| max memory (MiB): instaklon-notification-service | **373.2** | 373.2 |
| max memory (MiB): instaklon-nsfw-model | **104.2** | 104.2 |
| max memory (MiB): instaklon-postgres | **216.2** | 216.2 |
| max memory (MiB): instaklon-prometheus | **51.0** | 51.0 |
| max memory (MiB): instaklon-redis | **10.6** | 10.6 |
| max CPU (% of one core): instaklon-api-gateway | **81** | 81 |
| max CPU (% of one core): instaklon-app | **168** | 168 |
| max CPU (% of one core): instaklon-garage | **11** | 11 |
| max CPU (% of one core): instaklon-grafana | **5** | 5 |
| max CPU (% of one core): instaklon-kafka | **15** | 15 |
| max CPU (% of one core): instaklon-media-service | **50** | 50 |
| max CPU (% of one core): instaklon-moderation-service | **12** | 12 |
| max CPU (% of one core): instaklon-notification-service | **51** | 51 |
| max CPU (% of one core): instaklon-nsfw-model | **200** | 200 |
| max CPU (% of one core): instaklon-postgres | **84** | 84 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 |
| max CPU (% of one core): instaklon-redis | **6** | 6 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
k6 exit code was not 0 (a threshold failed) in run(s): [1]
