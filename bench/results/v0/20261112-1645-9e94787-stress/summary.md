### v0-stress (stress, 1 runs, commit 9e94787)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **2** | 2 |
| mixed latency p95 (ms) | **19** | 19 |
| mixed latency p99 (ms) | **38** | 38 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **157223** | 157223 |
| total requests (all scenarios) | **162807** | 162807 |
| upload_to_published p50 (ms) | **450** | 450 |
| upload_to_published p95 (ms) | **673** | 673 |
| upload_to_published p99 (ms) | **856** | 856 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **420** | 420 |
| like_to_notification p95 (ms) | **638** | 638 |
| like_to_notification p99 (ms) | **658** | 658 |
| notification timeouts | **0** | 0 |
| max memory, all containers summed (MiB) | **2315** | 2315 |
| max outbox unsent events | **201** | 201 |
| max posts pending moderation | **84** | 84 |
| max Hikari pending connections | **0** | 0 |
| max JVM heap used (MiB) | **358** | 358 |
| max memory (MiB): instaklon-app | **1080.3** | 1080.3 |
| max memory (MiB): instaklon-garage | **19.9** | 19.9 |
| max memory (MiB): instaklon-grafana | **202.1** | 202.1 |
| max memory (MiB): instaklon-kafka | **513.5** | 513.5 |
| max memory (MiB): instaklon-nsfw-model | **184** | 184 |
| max memory (MiB): instaklon-postgres | **208.7** | 208.7 |
| max memory (MiB): instaklon-prometheus | **112** | 112 |
| max memory (MiB): instaklon-redis | **19.8** | 19.8 |
| max CPU (% of one core): instaklon-app | **288** | 288 |
| max CPU (% of one core): instaklon-garage | **2** | 2 |
| max CPU (% of one core): instaklon-grafana | **3** | 3 |
| max CPU (% of one core): instaklon-kafka | **18** | 18 |
| max CPU (% of one core): instaklon-nsfw-model | **203** | 203 |
| max CPU (% of one core): instaklon-postgres | **109** | 109 |
| max CPU (% of one core): instaklon-prometheus | **0** | 0 |
| max CPU (% of one core): instaklon-redis | **8** | 8 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
All k6 thresholds passed in every run.
