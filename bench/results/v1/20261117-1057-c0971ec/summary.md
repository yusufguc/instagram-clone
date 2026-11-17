### v1 (full, 3 runs, commit c0971ec)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **3** | 3 | 3 | 3 |
| mixed latency p95 (ms) | **9** | 9 | 9 | 9 |
| mixed latency p99 (ms) | **14** | 14 | 14 | 14 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17426** | 17403 | 17553 | 17426 |
| total requests (all scenarios) | **23192** | 23256 | 23192 | 23120 |
| upload_to_published p50 (ms) | **665** | 669 | 663 | 665 |
| upload_to_published p95 (ms) | **1060** | 1060 | 1067 | 1054 |
| upload_to_published p99 (ms) | **1080** | 1080 | 1088 | 1077 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **411** | 410 | 411 | 411 |
| like_to_notification p95 (ms) | **630** | 630 | 629 | 631 |
| like_to_notification p99 (ms) | **641** | 641 | 638 | 643 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **1821** | 1809 | 1821 | 1846 |
| max memory, application containers summed (MiB; budget 2048) | **1085** | 1085 | 1077 | 1107 |
| max CPU, application containers summed (% of one core; budget 400) | **110** | 108 | 142 | 110 |
| max outbox unsent events (monolith) | **43** | 43 | 48 | 19 |
| max outbox unsent events (moderation-service) | **3** | 3 | 4 | 3 |
| max posts pending moderation | **95** | 95 | 102 | 89 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB, monolith) | **115** | 115 | 114 | 120 |
| max JVM heap used (MiB, moderation-service) | **72** | 72 | 72 | 72 |
| max memory (MiB): instaklon-app | **630.5** | 630.5 | 625 | 656.4 |
| max memory (MiB): instaklon-garage | **5.2** | 6.7 | 4.6 | 5.2 |
| max memory (MiB): instaklon-grafana | **69.0** | 61.7 | 69.0 | 69 |
| max memory (MiB): instaklon-kafka | **436.4** | 425 | 436.4 | 437.7 |
| max memory (MiB): instaklon-moderation-service | **452.2** | 454.3 | 452.2 | 451.8 |
| max memory (MiB): instaklon-nsfw-model | **103.7** | 103.7 | 103.7 | 103.7 |
| max memory (MiB): instaklon-postgres | **88.5** | 86.1 | 88.5 | 89.8 |
| max memory (MiB): instaklon-prometheus | **37.4** | 40.8 | 37.3 | 37.4 |
| max memory (MiB): instaklon-redis | **10.3** | 10.2 | 10.3 | 10.3 |
| max CPU (% of one core): instaklon-app | **109** | 107 | 141 | 109 |
| max CPU (% of one core): instaklon-garage | **1** | 1 | 1 | 1 |
| max CPU (% of one core): instaklon-grafana | **0** | 0 | 1 | 0 |
| max CPU (% of one core): instaklon-kafka | **12** | 10 | 12 | 17 |
| max CPU (% of one core): instaklon-moderation-service | **14** | 13 | 16 | 14 |
| max CPU (% of one core): instaklon-nsfw-model | **200** | 202 | 200 | 198 |
| max CPU (% of one core): instaklon-postgres | **23** | 12 | 23 | 25 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 | 0 | 0 |
| max CPU (% of one core): instaklon-redis | **1** | 1 | 1 | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
