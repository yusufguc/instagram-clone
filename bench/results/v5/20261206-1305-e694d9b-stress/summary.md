### v5 (stress, 3 runs, commit e694d9b)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **474** | 490 | 406 | 474 |
| mixed latency p95 (ms) | **899** | 899 | 749 | 929 |
| mixed latency p99 (ms) | **1120** | 1120 | 953 | 1296 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **100196** | 100196 | 111455 | 99527 |
| total requests (all scenarios) | **104950** | 104950 | 116272 | 104223 |
| 429 responses (rate limit; all scenarios) | **0** | 0 | 0 | 0 |
| upload_to_published p50 (ms) | **912** | 1016 | 877 | 912 |
| upload_to_published p95 (ms) | **2915** | 2915 | 2574 | 2960 |
| upload_to_published p99 (ms) | **3131** | 3131 | 3108 | 3498 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **574** | 504 | 574 | 614 |
| like_to_notification p95 (ms) | **1486** | 1510 | 1360 | 1486 |
| like_to_notification p99 (ms) | **1683** | 1672 | 1683 | 1777 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **3345** | 3343 | 3345 | 3367 |
| max memory, application containers summed (MiB; budget 2048 up to v3, 3072 from v4) | **2450** | 2450 | 2436 | 2461 |
| max CPU, application containers summed (% of one core; budget 400) | **302** | 275 | 302 | 323 |
| max outbox unsent events (core-service) | **145** | 145 | 165 | 93 |
| max outbox unsent events (moderation-service) | **3** | 3 | 3 | 3 |
| max posts pending moderation | **64** | 70 | 61 | 64 |
| max Hikari pending connections | **19** | 19 | 22 | 17 |
| max JVM heap used (MiB, core-service) | **137** | 138 | 128 | 137 |
| max JVM heap used (MiB, moderation-service) | **80** | 80 | 80 | 80 |
| max JVM heap used (MiB, notification-service) | **64** | 64 | 64 | 64 |
| max process CPU usage (fraction of all Docker VM CPUs, notification-service) | **0.756** | 0.517 | 0.776 | 0.756 |
| max memory (MiB): instaklon-api-gateway | **363.7** | 368.2 | 360.6 | 363.7 |
| max memory (MiB): instaklon-core-service | **571.2** | 571.2 | 567.9 | 582.3 |
| max memory (MiB): instaklon-garage | **5.2** | 4.6 | 5.3 | 5.2 |
| max memory (MiB): instaklon-grafana | **76.3** | 76.1 | 76.3 | 76.3 |
| max memory (MiB): instaklon-identity-service | **387.6** | 387.6 | 385.6 | 388.5 |
| max memory (MiB): instaklon-kafka | **428.3** | 420.3 | 431.5 | 428.3 |
| max memory (MiB): instaklon-media-service | **359.6** | 360.1 | 357.8 | 359.6 |
| max memory (MiB): instaklon-moderation-service | **399.8** | 399.8 | 399.6 | 401.6 |
| max memory (MiB): instaklon-notification-service | **370.1** | 370 | 371.5 | 370.1 |
| max memory (MiB): instaklon-nsfw-model | **102.3** | 101.7 | 102.3 | 102.6 |
| max memory (MiB): instaklon-postgres | **243.6** | 240.4 | 244.2 | 243.6 |
| max memory (MiB): instaklon-prometheus | **47.3** | 47.6 | 47.2 | 47.3 |
| max memory (MiB): instaklon-redis | **10.7** | 10.6 | 10.7 | 10.7 |
| max CPU (% of one core): instaklon-api-gateway | **80** | 80 | 80 | 88 |
| max CPU (% of one core): instaklon-core-service | **184** | 175 | 184 | 197 |
| max CPU (% of one core): instaklon-garage | **10** | 12 | 10 | 9 |
| max CPU (% of one core): instaklon-grafana | **4** | 5 | 1 | 4 |
| max CPU (% of one core): instaklon-identity-service | **26** | 26 | 25 | 27 |
| max CPU (% of one core): instaklon-kafka | **12** | 12 | 7 | 13 |
| max CPU (% of one core): instaklon-media-service | **51** | 51 | 51 | 51 |
| max CPU (% of one core): instaklon-moderation-service | **17** | 17 | 11 | 22 |
| max CPU (% of one core): instaklon-notification-service | **30** | 29 | 30 | 31 |
| max CPU (% of one core): instaklon-nsfw-model | **205** | 199 | 208 | 205 |
| max CPU (% of one core): instaklon-postgres | **98** | 105 | 98 | 92 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 | 3 | 0 |
| max CPU (% of one core): instaklon-redis | **7** | 7 | 7 | 8 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
k6 exit code was not 0 (a threshold failed) in run(s): [1, 2, 3]
