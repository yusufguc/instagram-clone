### v1 (stress, 1 runs, commit c0971ec)

| metric | median | run 1 |
|---|---:|---:|
| mixed latency p50 (ms) | **364** | 364 |
| mixed latency p95 (ms) | **717** | 717 |
| mixed latency p99 (ms) | **864** | 864 |
| mixed error rate | **0.00%** | 0.00% |
| mixed requests | **119167** | 119167 |
| total requests (all scenarios) | **130884** | 130884 |
| upload_to_published p50 (ms) | **869** | 869 |
| upload_to_published p95 (ms) | **1991** | 1991 |
| upload_to_published p99 (ms) | **2304** | 2304 |
| upload timeouts | **0** | 0 |
| like_to_notification p50 (ms) | **427** | 427 |
| like_to_notification p95 (ms) | **23684** | 23684 |
| like_to_notification p99 (ms) | **28663** | 28663 |
| notification timeouts | **69** | 69 |
| max memory, all containers summed (MiB) | **2127** | 2127 |
| max memory, application containers summed (MiB; budget 2048) | **1302** | 1302 |
| max CPU, application containers summed (% of one core; budget 400) | **330** | 330 |
| max outbox unsent events (monolith) | **164** | 164 |
| max outbox unsent events (moderation-service) | **2** | 2 |
| max posts pending moderation | **107** | 107 |
| max Hikari pending connections | **94** | 94 |
| max JVM heap used (MiB, monolith) | **249** | 249 |
| max JVM heap used (MiB, moderation-service) | **74** | 74 |
| max memory (MiB): instaklon-app | **849** | 849 |
| max memory (MiB): instaklon-garage | **4.6** | 4.6 |
| max memory (MiB): instaklon-grafana | **69.4** | 69.4 |
| max memory (MiB): instaklon-kafka | **420.8** | 420.8 |
| max memory (MiB): instaklon-moderation-service | **454.2** | 454.2 |
| max memory (MiB): instaklon-nsfw-model | **100.7** | 100.7 |
| max memory (MiB): instaklon-postgres | **188.4** | 188.4 |
| max memory (MiB): instaklon-prometheus | **47.1** | 47.1 |
| max memory (MiB): instaklon-redis | **10.4** | 10.4 |
| max CPU (% of one core): instaklon-app | **325** | 325 |
| max CPU (% of one core): instaklon-garage | **2** | 2 |
| max CPU (% of one core): instaklon-grafana | **4** | 4 |
| max CPU (% of one core): instaklon-kafka | **11** | 11 |
| max CPU (% of one core): instaklon-moderation-service | **14** | 14 |
| max CPU (% of one core): instaklon-nsfw-model | **214** | 214 |
| max CPU (% of one core): instaklon-postgres | **111** | 111 |
| max CPU (% of one core): instaklon-prometheus | **1** | 1 |
| max CPU (% of one core): instaklon-redis | **5** | 5 |

Latency numbers are the `mixed` scenario only (the pipelines' polling is excluded). Memory is the container-reported use (`docker stats`), sampled about every 5 s.
k6 exit code was not 0 (a threshold failed) in run(s): [1]
