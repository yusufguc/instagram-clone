### v0 (full, 3 runs, commit 9e94787)

| metric | median | run 1 | run 2 | run 3 |
|---|---:|---:|---:|---:|
| mixed latency p50 (ms) | **3** | 3 | 3 | 3 |
| mixed latency p95 (ms) | **10** | 10 | 10 | 11 |
| mixed latency p99 (ms) | **15** | 15 | 15 | 19 |
| mixed error rate | **0.00%** | 0.00% | 0.00% | 0.00% |
| mixed requests | **17440** | 17440 | 17453 | 17419 |
| total requests (all scenarios) | **22798** | 22790 | 22918 | 22798 |
| upload_to_published p50 (ms) | **440** | 429 | 440 | 448 |
| upload_to_published p95 (ms) | **662** | 654 | 662 | 662 |
| upload_to_published p99 (ms) | **675** | 666 | 838 | 675 |
| upload timeouts | **0** | 0 | 0 | 0 |
| like_to_notification p50 (ms) | **412** | 410 | 412 | 413 |
| like_to_notification p95 (ms) | **630** | 630 | 631 | 629 |
| like_to_notification p99 (ms) | **639** | 639 | 644 | 639 |
| notification timeouts | **0** | 0 | 0 | 0 |
| max memory, all containers summed (MiB) | **1806** | 1989 | 1806 | 1803 |
| max outbox unsent events | **27** | 27 | 25 | 251 |
| max posts pending moderation | **94** | 85 | 105 | 94 |
| max Hikari pending connections | **0** | 0 | 0 | 0 |
| max JVM heap used (MiB) | **453** | 566 | 453 | 432 |
| max memory (MiB): instaklon-app | **1115.1** | 1324.0 | 1115.1 | 1100.8 |
| max memory (MiB): instaklon-garage | **4.7** | 4.7 | 4.7 | 5.1 |
| max memory (MiB): instaklon-grafana | **74.3** | 70.1 | 74.3 | 74.3 |
| max memory (MiB): instaklon-kafka | **424.7** | 404 | 424.7 | 430.5 |
| max memory (MiB): instaklon-nsfw-model | **101.7** | 102 | 101.7 | 101.7 |
| max memory (MiB): instaklon-postgres | **58.5** | 58.0 | 58.5 | 65.2 |
| max memory (MiB): instaklon-prometheus | **36.6** | 36.6 | 36.6 | 36.6 |
| max memory (MiB): instaklon-redis | **10.3** | 10.2 | 10.3 | 10.3 |
| max CPU (% of one core): instaklon-app | **108** | 174 | 102 | 108 |
| max CPU (% of one core): instaklon-garage | **2** | 2 | 1 | 3 |
| max CPU (% of one core): instaklon-grafana | **2** | 3 | 2 | 0 |
| max CPU (% of one core): instaklon-kafka | **15** | 15 | 15 | 10 |
| max CPU (% of one core): instaklon-nsfw-model | **199** | 201 | 199 | 199 |
| max CPU (% of one core): instaklon-postgres | **16** | 23 | 12 | 16 |
| max CPU (% of one core): instaklon-prometheus | **2** | 2 | 1 | 2 |
| max CPU (% of one core): instaklon-redis | **2** | 2 | 2 | 2 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
