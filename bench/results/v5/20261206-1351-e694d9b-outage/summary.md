### v5-outage (full, 1 runs, commit e694d9b)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **4** | 4 |
| mixed latency p95 (ms) | **12** | 12 |
| mixed latency p99 (ms) | **22** | 22 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **17424** | 17424 |
| total requests (all scenarios) | **22747** | 22747 |
| 429 responses (rate limit; all scenarios) | **0** | 0 |
| upload_to_published p50 (ms) | **671** | 671 |
| upload_to_published p95 (ms) | **1087** | 1087 |
| upload_to_published p99 (ms) | **1247** | 1247 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **414** | 414 |
| like_to_notification p95 (ms) | **636** | 636 |
| like_to_notification p99 (ms) | **659** | 659 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **3097** | 3097 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **2260** | 2260 |
| max CPU, application containers summed (% of one core; budget 400) | **122** | 122 |
| max outbox unsent events (core-service) | **23** | 23 |
| max outbox unsent events (moderation-service) | **2** | 2 |
| max posts pending moderation | **65** | 65 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB, core-service) | **99** | 99 |
| max JVM heap used (MiB, moderation-service) | **80** | 80 |
| max JVM heap used (MiB, notification-service) | **63** | 63 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.749** | 0.749 |
| max memory (MiB): instaklon-api-gateway | **274.2** | 274.2 |
| max memory (MiB): instaklon-core-service | **506.7** | 506.7 |
| max memory (MiB): instaklon-garage | **4.6** | 4.6 |
| max memory (MiB): instaklon-grafana | **68.0** | 68.0 |
| max memory (MiB): instaklon-identity-service | **375.7** | 375.7 |
| max memory (MiB): instaklon-kafka | **433.9** | 433.9 |
| max memory (MiB): instaklon-media-service | **347.6** | 347.6 |
| max memory (MiB): instaklon-moderation-service | **399.4** | 399.4 |
| max memory (MiB): instaklon-notification-service | **364.4** | 364.4 |
| max memory (MiB): instaklon-nsfw-model | **101.9** | 101.9 |
| max memory (MiB): instaklon-postgres | **159.1** | 159.1 |
| max memory (MiB): instaklon-prometheus | **76.0** | 76.0 |
| max memory (MiB): instaklon-redis | **10.7** | 10.7 |
| max CPU (% of one core): instaklon-api-gateway | **33** | 33 |
| max CPU (% of one core): instaklon-core-service | **55** | 55 |
| max CPU (% of one core): instaklon-garage | **12** | 12 |
| max CPU (% of one core): instaklon-grafana | **3** | 3 |
| max CPU (% of one core): instaklon-identity-service | **27** | 27 |
| max CPU (% of one core): instaklon-kafka | **25** | 25 |
| max CPU (% of one core): instaklon-media-service | **48** | 48 |
| max CPU (% of one core): instaklon-moderation-service | **14** | 14 |
| max CPU (% of one core): instaklon-notification-service | **39** | 39 |
| max CPU (% of one core): instaklon-nsfw-model | **205** | 205 |
| max CPU (% of one core): instaklon-postgres | **13** | 13 |
| max CPU (% of one core): instaklon-prometheus | **2** | 2 |
| max CPU (% of one core): instaklon-redis | **2** | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
